package org.dromara.heron.studio.production;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.config.properties.HeronProductionWorkerProperties;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 两条生产 Worker（legacy {@link ProductionRunner} 与 DAG {@link DagRunWorker}）共享的工作执行器。
 *
 * <p>调度线程（{@code HeronScheduleRegistry} 背后的 scheduledExecutorService）只负责按拍触发
 * {@code tick/poll}，长任务一律进本执行器，不与短调度混在同一个无界池里。
 *
 * <p>两种线程模式：
 * <ul>
 *   <li>{@code PLATFORM}：每条 Worker 保留改造前的固定大小平台线程池（2 线程、队列 2、AbortPolicy），
 *       历史线程名 {@code heron-production-worker} / {@code heron-dag-worker} 不变；</li>
 *   <li>{@code VIRTUAL}：共用 {@link Executors#newVirtualThreadPerTaskExecutor()}，每个任务一条虚拟线程；
 *       虚拟线程本身不提供并发上限，在飞任务数仍由显式许可信号量 {@code max-concurrent-tasks} 兜底，
 *       不能因为线程便宜就无限提交。</li>
 * </ul>
 *
 * <p>有界并发分两层：Worker 各自的业务槽位信号量保留「按产线领取、领取失败即释放」语义；
 * 本执行器的共享许可限制跨两条 Worker 的在飞任务总量。心跳中断、租约 fencing、取消收尾都在
 * 任务体内完成，与底层是平台线程还是虚拟线程无关。
 */
@Slf4j
public class ProductionWorkerExecutor {

    /** 接入共享执行器的生产 Worker 角色；PLATFORM 模式下据此选择保留历史线程名的池。 */
    public enum WorkerRole {
        /** legacy 流水线 Worker。 */
        LEGACY_PRODUCTION("heron-production-worker"),
        /** DAG Run Worker。 */
        DAG_RUN("heron-dag-worker");

        private final String threadName;

        WorkerRole(String threadName) {
            this.threadName = threadName;
        }

        public String threadName() {
            return threadName;
        }
    }

    private final HeronProductionWorkerProperties.ThreadMode mode;
    private final int maxConcurrentTasks;
    /** 共享在飞许可：公平获取，避免两条产线互相饿死。 */
    private final Semaphore permits;
    private final ExecutorService virtualDelegate;
    private final ThreadPoolExecutor legacyPool;
    private final ThreadPoolExecutor dagPool;
    private final AtomicBoolean shuttingDown = new AtomicBoolean(false);

    public ProductionWorkerExecutor(HeronProductionWorkerProperties properties) {
        this.mode = properties.getThreadMode();
        this.maxConcurrentTasks = properties.getMaxConcurrentTasks();
        this.permits = new Semaphore(maxConcurrentTasks, true);
        if (mode == HeronProductionWorkerProperties.ThreadMode.VIRTUAL) {
            this.legacyPool = null;
            this.dagPool = null;
            this.virtualDelegate = Executors.newVirtualThreadPerTaskExecutor();
        } else {
            this.legacyPool = fixedPool(WorkerRole.LEGACY_PRODUCTION.threadName());
            this.dagPool = fixedPool(WorkerRole.DAG_RUN.threadName());
            this.virtualDelegate = null;
        }
        log.info("生产共享工作执行器初始化: mode={}, maxConcurrentTasks={}", mode, maxConcurrentTasks);
    }

    /** 仅供不经过 Spring 装配的既有测试 / 兼容构造器使用：默认 PLATFORM、默认上限。 */
    public static ProductionWorkerExecutor defaultPlatform() {
        return new ProductionWorkerExecutor(new HeronProductionWorkerProperties());
    }

    private static ThreadPoolExecutor fixedPool(String threadName) {
        ThreadFactory factory = runnable -> {
            Thread thread = new Thread(runnable, threadName);
            thread.setDaemon(true);
            return thread;
        };
        return new ThreadPoolExecutor(2, 2, 0L, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(2), factory, new ThreadPoolExecutor.AbortPolicy());
    }

    /** 当前线程模式。 */
    public HeronProductionWorkerProperties.ThreadMode mode() {
        return mode;
    }

    /** 共享在飞任务许可上限。 */
    public int maxConcurrentTasks() {
        return maxConcurrentTasks;
    }

    /** 当前剩余可获许可数，供观测与测试断言。 */
    public int availablePermits() {
        return permits.availablePermits();
    }

    /**
     * 提交一个工作任务到指定 Worker 角色对应的执行槽。
     *
     * <p>先取共享许可，取不到直接拒绝（不排队等待许可）；委托执行器拒绝或执行器已关闭时，
     * 已取许可会立即归还。任务体结束（正常 / 异常 / 中断）后在 finally 里归还许可。
     *
     * @param role  接入的 Worker 角色
     * @param task  工作任务
     * @throws RejectedExecutionException 无可用许可、执行器已关闭或底层池拒绝时抛出
     */
    public void execute(WorkerRole role, Runnable task) {
        submit(role, Executors.callable(task, null));
    }

    /**
     * 提交有返回值的工作任务，语义与 {@link #execute(WorkerRole, Runnable)} 一致。
     *
     * @param role  接入的 Worker 角色
     * @param task  有返回值的工作任务
     * @param <T>   结果类型
     * @return 任务句柄
     */
    public <T> Future<T> submit(WorkerRole role, Callable<T> task) {
        if (shuttingDown.get()) {
            throw new RejectedExecutionException("生产共享工作执行器已关闭，不再接受新任务");
        }
        if (!permits.tryAcquire()) {
            throw new RejectedExecutionException(
                "生产共享工作执行器并发上限 " + maxConcurrentTasks + " 已满，等待租约恢复");
        }
        try {
            return delegate(role).submit(() -> {
                try {
                    return task.call();
                } finally {
                    permits.release();
                }
            });
        } catch (RejectedExecutionException e) {
            permits.release();
            throw e;
        }
    }

    private ExecutorService delegate(WorkerRole role) {
        if (mode == HeronProductionWorkerProperties.ThreadMode.VIRTUAL) {
            return virtualDelegate;
        }
        return role == WorkerRole.DAG_RUN ? dagPool : legacyPool;
    }

    /** 关闭：先停新任务提交，再等待在飞任务结束；由本组件统一收尾，两个 Worker 不各自关池。 */
    @PreDestroy
    public void shutdown() {
        if (!shuttingDown.compareAndSet(false, true)) {
            return;
        }
        delegates().forEach(ExecutorService::shutdown);
        try {
            for (ExecutorService delegate : delegates()) {
                if (!delegate.awaitTermination(5, TimeUnit.SECONDS)) {
                    delegate.shutdownNow();
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            delegates().forEach(ExecutorService::shutdownNow);
        }
        log.info("生产共享工作执行器已关闭");
    }

    /** 强制停止：取消在飞任务并返回未启动任务列表。 */
    public List<Runnable> shutdownNow() {
        shuttingDown.set(true);
        List<Runnable> remaining = new ArrayList<>();
        delegates().forEach(delegate -> remaining.addAll(delegate.shutdownNow()));
        return remaining;
    }

    /** 等待在飞任务结束，供测试与受控关停使用。 */
    public boolean awaitTermination(long timeout, TimeUnit unit) throws InterruptedException {
        boolean terminated = true;
        for (ExecutorService delegate : delegates()) {
            terminated = delegate.awaitTermination(timeout, unit) && terminated;
        }
        return terminated;
    }

    private List<ExecutorService> delegates() {
        List<ExecutorService> list = new ArrayList<>();
        if (virtualDelegate != null) {
            list.add(virtualDelegate);
        }
        if (legacyPool != null) {
            list.add(legacyPool);
        }
        if (dagPool != null) {
            list.add(dagPool);
        }
        return list;
    }
}
