package org.dromara.heron.studio.production;

import org.dromara.heron.config.properties.HeronProductionWorkerProperties;
import org.dromara.heron.studio.production.ProductionWorkerExecutor.WorkerRole;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 共享工作执行器行为契约。纯 JUnit 5，不起 Spring 上下文、不连库、不联网。
 *
 * <ul>
 *   <li>PLATFORM：任务跑在命名平台线程上；VIRTUAL：任务跑在虚拟线程上（在任务线程内取样回传）；</li>
 *   <li>两种模式在飞任务数都不超过许可上限，满员直接拒绝而不是无界排队；</li>
 *   <li>关闭后不再接受新任务，在飞任务能正常结束；失败任务也要归还许可。</li>
 * </ul>
 *
 * <p>并发相关断言全部基于 CountDownLatch 屏障同步：任务进入临界区后阻塞在放行 latch 上，
 * 主线程等到齐员屏障解除后再断言在飞数与拒绝行为，不依赖 sleep 或调度快慢，慢机器上同样稳定。
 */
@DisplayName("共享生产工作执行器")
class ProductionWorkerExecutorTest {

    private static final long AWAIT_SECONDS = 10L;

    private static ProductionWorkerExecutor executor(HeronProductionWorkerProperties.ThreadMode mode, int max) {
        var properties = new HeronProductionWorkerProperties();
        properties.setThreadMode(mode.name());
        properties.setMaxConcurrentTasks(max);
        return new ProductionWorkerExecutor(properties);
    }

    @Test
    @DisplayName("PLATFORM 任务跑在保留历史名的平台线程上")
    void platformTaskRunsOnNamedPlatformThread() throws Exception {
        var executor = executor(HeronProductionWorkerProperties.ThreadMode.PLATFORM, 2);
        try {
            AtomicReference<Boolean> virtual = new AtomicReference<>();
            AtomicReference<String> legacyName = new AtomicReference<>();
            AtomicReference<String> dagName = new AtomicReference<>();
            CountDownLatch legacyDone = new CountDownLatch(1);
            CountDownLatch dagDone = new CountDownLatch(1);

            executor.execute(WorkerRole.LEGACY_PRODUCTION, () -> {
                virtual.set(Thread.currentThread().isVirtual());
                legacyName.set(Thread.currentThread().getName());
                legacyDone.countDown();
            });
            executor.execute(WorkerRole.DAG_RUN, () -> {
                dagName.set(Thread.currentThread().getName());
                dagDone.countDown();
            });

            assertTrue(legacyDone.await(AWAIT_SECONDS, TimeUnit.SECONDS));
            assertTrue(dagDone.await(AWAIT_SECONDS, TimeUnit.SECONDS));
            assertFalse(virtual.get());
            assertEquals("heron-production-worker", legacyName.get());
            assertEquals("heron-dag-worker", dagName.get());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    @DisplayName("VIRTUAL 任务跑在虚拟线程上")
    void virtualTaskRunsOnVirtualThread() throws Exception {
        var executor = executor(HeronProductionWorkerProperties.ThreadMode.VIRTUAL, 2);
        try {
            AtomicReference<Boolean> virtual = new AtomicReference<>();
            CountDownLatch done = new CountDownLatch(1);
            executor.execute(WorkerRole.DAG_RUN, () -> {
                virtual.set(Thread.currentThread().isVirtual());
                done.countDown();
            });
            assertTrue(done.await(AWAIT_SECONDS, TimeUnit.SECONDS));
            assertTrue(virtual.get());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    @DisplayName("两种模式在飞任务数都不超过许可上限，满员拒绝而非无界排队")
    void concurrencyNeverExceedsPermitLimitInBothModes() throws Exception {
        for (HeronProductionWorkerProperties.ThreadMode mode : HeronProductionWorkerProperties.ThreadMode.values()) {
            var executor = executor(mode, 2);
            try {
                AtomicInteger active = new AtomicInteger();
                AtomicInteger peak = new AtomicInteger();
                CountDownLatch entered = new CountDownLatch(2);
                CountDownLatch release = new CountDownLatch(1);
                CountDownLatch completed = new CountDownLatch(2);
                // 每个任务在自己的工作线程内取样线程类型，回传给主线程断言。
                List<AtomicReference<Boolean>> virtualFlags = List.of(
                    new AtomicReference<>(), new AtomicReference<>());

                for (int i = 0; i < 2; i++) {
                    final int index = i;
                    executor.execute(WorkerRole.LEGACY_PRODUCTION, () -> {
                        int now = active.incrementAndGet();
                        peak.accumulateAndGet(now, Math::max);
                        virtualFlags.get(index).set(Thread.currentThread().isVirtual());
                        entered.countDown();
                        try {
                            release.await(AWAIT_SECONDS, TimeUnit.SECONDS);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                        active.decrementAndGet();
                        completed.countDown();
                    });
                }

                // 屏障齐员：两个任务都已进入临界区并在此阻塞，主线程才继续断言。
                assertTrue(entered.await(AWAIT_SECONDS, TimeUnit.SECONDS), "两个任务都应进入临界区");
                // 确定性断言：齐员瞬间在飞数等于许可上限；峰值不可能越过上限。
                assertEquals(2, active.get());
                assertTrue(peak.get() <= 2, "峰值并发不应超过许可上限");

                // 许可已满：额外提交必须被执行器拒绝，不能在底层池里无界堆积。
                for (int i = 0; i < 2; i++) {
                    assertThrows(RejectedExecutionException.class,
                        () -> executor.execute(WorkerRole.LEGACY_PRODUCTION, () -> { }));
                }

                release.countDown();
                assertTrue(completed.await(AWAIT_SECONDS, TimeUnit.SECONDS));
                assertEquals(0, active.get());
                assertEquals(2, executor.availablePermits());

                // 线程类型在任务线程内取样：VIRTUAL 全为虚拟线程，PLATFORM 全为平台线程。
                for (AtomicReference<Boolean> flag : virtualFlags) {
                    if (mode == HeronProductionWorkerProperties.ThreadMode.VIRTUAL) {
                        assertTrue(flag.get());
                    } else {
                        assertFalse(flag.get());
                    }
                }
            } finally {
                executor.shutdownNow();
            }
        }
    }

    @Test
    @DisplayName("关闭后不再接受新任务，在飞任务仍能结束")
    void shutdownRejectsNewTasksButWaitsInFlight() throws Exception {
        var executor = executor(HeronProductionWorkerProperties.ThreadMode.PLATFORM, 2);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(1);

        executor.execute(WorkerRole.LEGACY_PRODUCTION, () -> {
            entered.countDown();
            try {
                release.await(AWAIT_SECONDS, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            done.countDown();
        });
        assertTrue(entered.await(AWAIT_SECONDS, TimeUnit.SECONDS));

        executor.shutdown();
        assertThrows(RejectedExecutionException.class,
            () -> executor.execute(WorkerRole.LEGACY_PRODUCTION, () -> { }));

        release.countDown();
        assertTrue(done.await(AWAIT_SECONDS, TimeUnit.SECONDS));
        assertTrue(executor.awaitTermination(AWAIT_SECONDS, TimeUnit.SECONDS));
    }

    @Test
    @DisplayName("任务抛异常后许可仍被归还，不泄漏并发槽位")
    void failingTaskReleasesPermit() throws Exception {
        var executor = executor(HeronProductionWorkerProperties.ThreadMode.PLATFORM, 1);
        try {
            for (int i = 0; i < 5; i++) {
                var future = executor.submit(WorkerRole.LEGACY_PRODUCTION, () -> {
                    throw new IllegalStateException("boom");
                });
                assertThrows(ExecutionException.class, future::get);
            }
            assertEquals(1, executor.availablePermits());
        } finally {
            executor.shutdownNow();
        }
    }
}
