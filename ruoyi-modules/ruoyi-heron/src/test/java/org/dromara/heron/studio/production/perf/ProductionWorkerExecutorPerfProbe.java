package org.dromara.heron.studio.production.perf;

import org.dromara.heron.config.properties.HeronProductionWorkerProperties;
import org.dromara.heron.config.properties.HeronProductionWorkerProperties.ThreadMode;
import org.dromara.heron.studio.production.ProductionWorkerExecutor;
import org.dromara.heron.studio.production.ProductionWorkerExecutor.WorkerRole;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.Collectors;

import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordedFrame;
import jdk.jfr.consumer.RecordingFile;

/**
 * PR11 {@link ProductionWorkerExecutor} 线程模式性能与虚拟线程 pinning 实测探针。
 *
 * <p><b>标签纪律</b>：本类打 {@code @Tag("exclude")}，默认 surefire 套件
 * （{@code excludedGroups=exclude,mysql,render}）不会执行；仅在显式覆盖排除组时手动触发。
 * 本类不修改任何业务代码，只做测量与原始数据落盘。
 *
 * <p>测量内容：
 * <ol>
 *   <li>同一任务体（50ms 模拟 I/O 阻塞 + 一小段固定计算）在 PLATFORM / VIRTUAL 两种模式下，
 *       并发档位 8/32/64/128 的吞吐、P50/P95/P99、峰值在飞任务数、拒绝/错误数；</li>
 *   <li>限流正确性：许可上限 32、提交并发 128 时，峰值在飞数不得越过许可上限；</li>
 *   <li>pinning 取证：程序内 JFR {@code jdk.VirtualThreadPinned} 事件，分三个变体
 *       （纯 sleep / synchronized 内 sleep / ThreadLocal 访问）分别录制并解析事件数与堆栈；
 *       峰值时刻抓一次全平台线程转储。</li>
 * </ol>
 *
 * <p>原始产物写到系统属性 {@code heron.perf.report.dir}（默认 {@code target/perf-reports}）：
 * CSV 结果、JFR 录制文件、pinning 汇总、线程转储、环境信息。
 */
@Tag("exclude")
@DisplayName("PR11 执行器线程模式性能与虚拟线程 pinning 实测探针（exclude，默认套件不执行）")
class ProductionWorkerExecutorPerfProbe {

    /** 模拟 I/O 阻塞时长（毫秒），所有档位/模式固定。 */
    private static final long IO_BLOCK_MS = 50L;
    /** 正式采样任务数（≥2000，满足实测口径）。 */
    private static final int SAMPLE_SIZE = 2000;
    /** 每档预热任务数，预热结果不进统计。 */
    private static final int WARMUP_SIZE = 300;
    /** 对比压测的提交并发档位。 */
    private static final int[] TIERS = {8, 32, 64, 128};
    /** 对比压测许可上限：取最大档位，使许可不是对比瓶颈。 */
    private static final int BENCHMARK_PERMITS = 128;
    /** 限流正确性检查：许可 32、提交并发 128。 */
    private static final int LIMIT_CHECK_PERMITS = 32;
    private static final int LIMIT_CHECK_TIER = 128;
    private static final int LIMIT_CHECK_SAMPLE = 500;
    /** pinning 突发负载并发与任务数。 */
    private static final int PINNING_TIER = 32;
    private static final int PINNING_SAMPLE = 200;

    private static final ThreadLocal<double[]> PERF_THREAD_LOCAL =
            ThreadLocal.withInitial(() -> new double[16]);

    /** pinning 变体。 */
    private enum Variant {
        /** 基线：仅 sleep + 计算，不持锁。 */
        PLAIN_SLEEP("plain-sleep"),
        /** 在 synchronized 块内 sleep：JDK 21 下预期钉住 carrier。 */
        SYNCHRONIZED_SLEEP("synchronized-sleep"),
        /** 访问 ThreadLocal 后 sleep：ThreadLocal 读写本身不应导致 pinning。 */
        THREAD_LOCAL("threadlocal");

        private final String fileName;

        Variant(String fileName) {
            this.fileName = fileName;
        }

        String fileName() {
            return fileName;
        }
    }

    /** 单档测量结果。 */
    private record RunResult(ThreadMode mode, int tier, int permits, String phase,
                             long completed, long rejected, long errors,
                             double throughputTasksPerSecond,
                             long p50Nanos, long p95Nanos, long p99Nanos,
                             int peakInFlight, long wallMillis, List<Long> latencies) {
    }

    @Test
    @DisplayName("PLATFORM/VIRTUAL 吞吐与限流实测")
    void measureBenchmarkAndLimit() throws Exception {
        Path reportDir = prepareReportDir();
        writeEnvironment(reportDir);

        long bodyBaselineNanos = measureTaskBodyBaseline();
        System.out.printf("[baseline] 单线程任务体平均耗时 %.2f ms%n", bodyBaselineNanos / 1_000_000.0);

        List<RunResult> benchmarkResults = new ArrayList<>();
        List<RunResult> limitResults = new ArrayList<>();

        for (ThreadMode mode : ThreadMode.values()) {
            for (int tier : TIERS) {
                // 预热：结果丢弃
                runBenchmark(mode, tier, BENCHMARK_PERMITS, WARMUP_SIZE, true);
                RunResult result = runBenchmark(mode, tier, BENCHMARK_PERMITS, SAMPLE_SIZE, false);
                benchmarkResults.add(result);
                printRow("benchmark", result);
            }
            RunResult limit = runBenchmark(mode, LIMIT_CHECK_TIER, LIMIT_CHECK_PERMITS,
                    LIMIT_CHECK_SAMPLE, false);
            limitResults.add(limit);
            printRow("limit-check", limit);
            if (limit.peakInFlight() > LIMIT_CHECK_PERMITS) {
                throw new AssertionError("限流失效: mode=" + mode + " 峰值在飞="
                        + limit.peakInFlight() + " > 许可上限=" + LIMIT_CHECK_PERMITS);
            }
        }

        writeBenchmarkCsv(reportDir, benchmarkResults, limitResults, bodyBaselineNanos);
        System.out.println("[done] 吞吐/限流产物目录: " + reportDir.toAbsolutePath());
    }

    @Test
    @DisplayName("虚拟线程 pinning JFR 取证（synchronized / ThreadLocal / 基线）")
    void measurePinningProbe() throws Exception {
        Path reportDir = prepareReportDir();
        runPinningProbe(reportDir);
        System.out.println("[done] pinning 产物目录: " + reportDir.toAbsolutePath());
    }

    // ------------------------------------------------------------------
    // 吞吐 / 限流测量
    // ------------------------------------------------------------------

    private RunResult runBenchmark(ThreadMode mode, int tier, int permits,
                                   int sampleSize, boolean warmup) throws InterruptedException {
        ProductionWorkerExecutor executor = executor(mode, permits);
        AtomicInteger active = new AtomicInteger();
        AtomicInteger peak = new AtomicInteger();
        AtomicLong rejected = new AtomicLong();
        AtomicLong errors = new AtomicLong();
        AtomicInteger completed = new AtomicInteger();
        List<Long> latencies = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch start = new CountDownLatch(1);

        ExecutorService submitters = Executors.newFixedThreadPool(tier, runnable -> {
            Thread t = new Thread(runnable, "perf-submitter");
            t.setDaemon(true);
            return t;
        });

        try {
            for (int i = 0; i < tier; i++) {
                final int submitterIndex = i;
                submitters.submit(() -> {
                    try {
                        start.await();
                        while (completed.get() < sampleSize) {
                            WorkerRole role = (submitterIndex & 1) == 0
                                    ? WorkerRole.LEGACY_PRODUCTION : WorkerRole.DAG_RUN;
                            long t0 = System.nanoTime();
                            Future<?> future;
                            try {
                                future = executor.submit(role, task(active, peak));
                            } catch (RejectedExecutionException e) {
                                rejected.incrementAndGet();
                                // 拒绝后短暂让出，避免热自旋干扰同机测量
                                LockSupport.parkNanos(500_000L);
                                continue;
                            }
                            try {
                                future.get();
                                latencies.add(System.nanoTime() - t0);
                                completed.incrementAndGet();
                            } catch (ExecutionException e) {
                                errors.incrementAndGet();
                            } catch (InterruptedException ie) {
                                Thread.currentThread().interrupt();
                                break;
                            }
                        }
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                    }
                });
            }

            long wallStart = System.nanoTime();
            start.countDown();
            submitters.shutdown();
            if (!submitters.awaitTermination(120, TimeUnit.SECONDS)) {
                submitters.shutdownNow();
                throw new IllegalStateException("压测提交线程未在 120s 内结束: mode=" + mode + " tier=" + tier);
            }
            long wallMillis = (System.nanoTime() - wallStart) / 1_000_000;

            List<Long> sorted = new ArrayList<>(latencies);
            Collections.sort(sorted);
            double throughput = completed.get() * 1000.0 / Math.max(1, wallMillis);

            return new RunResult(mode, tier, permits, warmup ? "warmup" : "sample",
                    completed.get(), rejected.get(), errors.get(), throughput,
                    percentile(sorted, 0.50), percentile(sorted, 0.95), percentile(sorted, 0.99),
                    peak.get(), wallMillis, sorted);
        } finally {
            executor.shutdownNow();
        }
    }

    /** 固定任务体：50ms 模拟 I/O 阻塞 + 一小段可复现计算。 */
    private static Callable<Double> task(AtomicInteger active, AtomicInteger peak) {
        return () -> {
            int now = active.incrementAndGet();
            peak.accumulateAndGet(now, Math::max);
            try {
                Thread.sleep(IO_BLOCK_MS);
                return simulatedWork();
            } finally {
                active.decrementAndGet();
            }
        };
    }

    /** 一小段固定计算，结果返回以避免被 JIT 消除。 */
    private static double simulatedWork() {
        double sum = 0;
        for (int i = 1; i <= 20_000; i++) {
            sum += Math.sin(i) * 1e-9;
        }
        return sum;
    }

    /** 单线程串行基线：量出任务体自身耗时（不含排队/调度）。 */
    private long measureTaskBodyBaseline() throws InterruptedException {
        List<Long> samples = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            long t0 = System.nanoTime();
            try {
                Thread.sleep(IO_BLOCK_MS);
                simulatedWork();
            } finally {
                samples.add(System.nanoTime() - t0);
            }
        }
        return (long) samples.stream().mapToLong(Long::longValue).average().orElse(0);
    }

    // ------------------------------------------------------------------
    // pinning JFR 取证
    // ------------------------------------------------------------------

    private void runPinningProbe(Path reportDir) throws Exception {
        Map<Variant, BurstOutcome> outcomes = new LinkedHashMap<>();
        for (Variant variant : Variant.values()) {
            ProductionWorkerExecutor executor = executor(ThreadMode.VIRTUAL, 64);
            Recording recording = new Recording();
            recording.enable("jdk.VirtualThreadPinned")
                    .withThreshold(Duration.ZERO)
                    .withStackTrace();
            recording.enable("jdk.VirtualThreadStart").withThreshold(Duration.ZERO);
            recording.start();

            BurstOutcome outcome = runPinningBurst(executor, variant, reportDir);

            Path jfr = reportDir.resolve("pinning-" + variant.fileName() + ".jfr");
            recording.dump(jfr);
            recording.stop();
            recording.close();
            executor.shutdownNow();
            outcomes.put(variant, outcome);
            System.out.printf("[pinning] %s: completed=%d rejected=%d jfr=%s%n",
                    variant, outcome.completed, outcome.rejected, jfr.getFileName());
        }
        parsePinnedEvents(reportDir, outcomes.keySet());
    }

    private BurstOutcome runPinningBurst(ProductionWorkerExecutor executor, Variant variant,
                                         Path reportDir) throws Exception {
        AtomicInteger completed = new AtomicInteger();
        AtomicLong rejected = new AtomicLong();
        AtomicInteger active = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService submitters = Executors.newFixedThreadPool(PINNING_TIER, runnable -> {
            Thread t = new Thread(runnable, "pinning-submitter");
            t.setDaemon(true);
            return t;
        });

        for (int i = 0; i < PINNING_TIER; i++) {
            submitters.submit(() -> {
                try {
                    start.await();
                    while (completed.get() < PINNING_SAMPLE) {
                        try {
                            Future<?> future = executor.submit(WorkerRole.DAG_RUN,
                                    pinnedTask(variant, active));
                            future.get();
                            completed.incrementAndGet();
                        } catch (RejectedExecutionException e) {
                            rejected.incrementAndGet();
                            LockSupport.parkNanos(500_000L);
                        } catch (ExecutionException | InterruptedException e) {
                            if (e instanceof InterruptedException) {
                                Thread.currentThread().interrupt();
                                break;
                            }
                        }
                    }
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                }
            });
        }

        long wallStart = System.nanoTime();
        start.countDown();

        // synchronized 变体在峰值时刻抓一次平台线程转储
        if (variant == Variant.SYNCHRONIZED_SLEEP) {
            Thread.sleep(150L);
            dumpPlatformThreads(reportDir.resolve("thread-dump-peak-synchronized.txt"), active.get());
        }

        submitters.shutdown();
        if (!submitters.awaitTermination(60, TimeUnit.SECONDS)) {
            submitters.shutdownNow();
        }
        long wallMillis = (System.nanoTime() - wallStart) / 1_000_000;
        return new BurstOutcome(completed.get(), rejected.get(), active.get(), wallMillis);
    }

    /** 按变体构造任务体；active 仅用于峰值观测。 */
    private static Callable<Double> pinnedTask(Variant variant, AtomicInteger active) {
        return () -> {
            active.incrementAndGet();
            try {
                return switch (variant) {
                    case PLAIN_SLEEP -> {
                        Thread.sleep(IO_BLOCK_MS);
                        yield simulatedWork();
                    }
                    case SYNCHRONIZED_SLEEP -> {
                        Object lock = new Object();
                        synchronized (lock) {
                            Thread.sleep(IO_BLOCK_MS);
                        }
                        yield simulatedWork();
                    }
                    case THREAD_LOCAL -> {
                        double[] slot = PERF_THREAD_LOCAL.get();
                        slot[0] += simulatedWork();
                        PERF_THREAD_LOCAL.set(slot);
                        Thread.sleep(IO_BLOCK_MS);
                        yield PERF_THREAD_LOCAL.get()[0];
                    }
                };
            } finally {
                active.decrementAndGet();
            }
        };
    }

    /** 解析各变体 JFR：统计 VirtualThreadPinned 事件数与命中堆栈。 */
    private void parsePinnedEvents(Path reportDir, Iterable<Variant> variants) throws IOException {
        StringBuilder summary = new StringBuilder();
        for (Variant variant : variants) {
            Path jfr = reportDir.resolve("pinning-" + variant.fileName() + ".jfr");
            long pinnedCount = 0;
            long virtualStarts = 0;
            Map<String, Long> stackTops = new LinkedHashMap<>();
            List<Long> pinnedNanos = new ArrayList<>();
            java.util.Set<Long> pinnedThreadIds = new java.util.HashSet<>();

            try (RecordingFile recordingFile = new RecordingFile(jfr)) {
                while (recordingFile.hasMoreEvents()) {
                    var event = recordingFile.readEvent();
                    String name = event.getEventType().getName();
                    if ("jdk.VirtualThreadPinned".equals(name)) {
                        pinnedCount++;
                        Object duration = event.getValue("duration");
                        if (duration instanceof Duration d) {
                            pinnedNanos.add(d.toNanos());
                        } else if (duration instanceof Number n) {
                            // JFR consumer 时长字段以 100ns 为单位返回 Long，换算成纳秒
                            pinnedNanos.add(n.longValue() * 100L);
                        }
                        Object thread = event.getValue("eventThread");
                        if (thread instanceof jdk.jfr.consumer.RecordedThread rt) {
                            pinnedThreadIds.add(rt.getJavaThreadId());
                        }
                        var stack = event.getStackTrace();
                        if (stack != null) {
                            String top = stack.getFrames().stream()
                                    .limit(6)
                                    .map(ProductionWorkerExecutorPerfProbe::frameToString)
                                    .collect(Collectors.joining(" <- "));
                            stackTops.merge(top, 1L, Long::sum);
                        }
                    } else if ("jdk.VirtualThreadStart".equals(name)) {
                        virtualStarts++;
                    }
                }
            }

            summary.append("Variant: ").append(variant).append('\n');
            summary.append("  virtual-thread-start events: ").append(virtualStarts).append('\n');
            summary.append("  jdk.VirtualThreadPinned events: ").append(pinnedCount).append('\n');
            summary.append("  distinct virtual threads pinned: ").append(pinnedThreadIds.size()).append('\n');
            if (!pinnedNanos.isEmpty()) {
                double avgMs = pinnedNanos.stream().mapToLong(Long::longValue).average().orElse(0) / 1_000_000.0;
                double maxMs = pinnedNanos.stream().mapToLong(Long::longValue).max().orElse(0) / 1_000_000.0;
                summary.append(String.format("  pinned duration avg: %.2f ms, max: %.2f ms%n", avgMs, maxMs));
            }
            stackTops.forEach((stack, count) ->
                    summary.append("  x").append(count).append(" ").append(stack).append('\n'));
            summary.append('\n');
        }
        Files.writeString(reportDir.resolve("pinning-summary.txt"), summary.toString(),
                StandardCharsets.UTF_8);
        System.out.println(summary);
    }

    private static String frameToString(RecordedFrame frame) {
        var method = frame.getMethod();
        String className = method.getType().getName();
        return className + "#" + method.getName()
                + (frame.getLineNumber() >= 0 ? ":" + frame.getLineNumber() : "");
    }

    /** 抓当前平台线程转储（虚拟线程不在平台线程注册表内，carrier 栈可见）。 */
    private void dumpPlatformThreads(Path file, int activeTasks) throws IOException {
        Map<Thread, StackTraceElement[]> all = Thread.getAllStackTraces();
        long carriers = all.keySet().stream()
                .filter(t -> t.getName().startsWith("ForkJoinPool-1-worker"))
                .count();
        StringBuilder sb = new StringBuilder();
        sb.append("active tasks at dump: ").append(activeTasks).append('\n');
        sb.append("carrier (ForkJoinPool-1-worker) count: ").append(carriers).append('\n');
        sb.append("total platform threads: ").append(all.size()).append('\n');
        sb.append("==================================================\n");
        for (Map.Entry<Thread, StackTraceElement[]> entry : all.entrySet()) {
            Thread t = entry.getKey();
            sb.append(t.isVirtual() ? "virtual" : "platform")
                    .append(" name=").append(t.getName())
                    .append(" state=").append(t.getState()).append('\n');
            for (StackTraceElement element : entry.getValue()) {
                sb.append("    at ").append(element).append('\n');
            }
            sb.append('\n');
        }
        Files.writeString(file, sb.toString(), StandardCharsets.UTF_8);
    }

    // ------------------------------------------------------------------
    // 产物落盘与辅助
    // ------------------------------------------------------------------

    private Path prepareReportDir() throws IOException {
        String dir = System.getProperty("heron.perf.report.dir");
        Path reportDir = (dir == null || dir.isBlank())
                ? Path.of("target", "perf-reports") : Path.of(dir);
        Files.createDirectories(reportDir);
        return reportDir;
    }

    private void writeEnvironment(Path reportDir) throws IOException {
        Properties props = System.getProperties();
        Runtime runtime = Runtime.getRuntime();
        List<String> gcs = ManagementFactory.getGarbageCollectorMXBeans().stream()
                .map(GarbageCollectorMXBean::getName).collect(Collectors.toList());
        StringBuilder sb = new StringBuilder();
        sb.append("java.version=").append(props.getProperty("java.version")).append('\n');
        sb.append("java.vm.name=").append(props.getProperty("java.vm.name")).append('\n');
        sb.append("java.vm.version=").append(props.getProperty("java.vm.version")).append('\n');
        sb.append("java.home=").append(props.getProperty("java.home")).append('\n');
        sb.append("os.name=").append(props.getProperty("os.name")).append('\n');
        sb.append("os.arch=").append(props.getProperty("os.arch")).append('\n');
        sb.append("availableProcessors=").append(runtime.availableProcessors()).append('\n');
        sb.append("runtime.maxMemory(MB)=").append(runtime.maxMemory() / 1024 / 1024).append('\n');
        sb.append("runtime.freeMemory(MB)=").append(runtime.freeMemory() / 1024 / 1024).append('\n');
        sb.append("garbageCollectors=").append(String.join(",", gcs)).append('\n');
        Files.writeString(reportDir.resolve("env.txt"), sb.toString(), StandardCharsets.UTF_8);
    }

    private void writeBenchmarkCsv(Path reportDir, List<RunResult> benchmarks,
                                   List<RunResult> limits, long bodyBaselineNanos) throws IOException {
        StringBuilder csv = new StringBuilder();
        csv.append("phase,mode,tier,permits,completed,rejected,errors,throughput_tasks_per_s,")
                .append("p50_ms,p95_ms,p99_ms,peak_in_flight,wall_ms\n");
        appendCsvRows(csv, benchmarks);
        appendCsvRows(csv, limits);
        csv.append("# task-body baseline avg nanos=").append(bodyBaselineNanos).append('\n');
        Files.writeString(reportDir.resolve("benchmark-results.csv"), csv.toString(),
                StandardCharsets.UTF_8);
    }

    private void appendCsvRows(StringBuilder csv, List<RunResult> rows) {
        for (RunResult r : rows) {
            csv.append(r.phase()).append(',')
                    .append(r.mode()).append(',')
                    .append(r.tier()).append(',')
                    .append(r.permits()).append(',')
                    .append(r.completed()).append(',')
                    .append(r.rejected()).append(',')
                    .append(r.errors()).append(',')
                    .append(String.format("%.2f", r.throughputTasksPerSecond())).append(',')
                    .append(String.format("%.3f", r.p50Nanos() / 1_000_000.0)).append(',')
                    .append(String.format("%.3f", r.p95Nanos() / 1_000_000.0)).append(',')
                    .append(String.format("%.3f", r.p99Nanos() / 1_000_000.0)).append(',')
                    .append(r.peakInFlight()).append(',')
                    .append(r.wallMillis()).append('\n');
        }
    }

    private void printRow(String phase, RunResult r) {
        System.out.printf("[%s] mode=%s tier=%d permits=%d completed=%d rejected=%d errors=%d "
                        + "throughput=%.2f tasks/s p50=%.2fms p95=%.2fms p99=%.2fms peak=%d wall=%dms%n",
                phase, r.mode(), r.tier(), r.permits(), r.completed(), r.rejected(), r.errors(),
                r.throughputTasksPerSecond(), r.p50Nanos() / 1_000_000.0,
                r.p95Nanos() / 1_000_000.0, r.p99Nanos() / 1_000_000.0,
                r.peakInFlight(), r.wallMillis());
    }

    private static long percentile(List<Long> sorted, double quantile) {
        if (sorted.isEmpty()) {
            return 0L;
        }
        int index = (int) Math.round((sorted.size() - 1) * quantile);
        return sorted.get(index);
    }

    private static ProductionWorkerExecutor executor(ThreadMode mode, int permits) {
        HeronProductionWorkerProperties properties = new HeronProductionWorkerProperties();
        properties.setThreadMode(mode.name());
        properties.setMaxConcurrentTasks(permits);
        return new ProductionWorkerExecutor(properties);
    }

    /** 突发负载结果。 */
    private record BurstOutcome(long completed, long rejected, int activePeek, long wallMillis) {
    }
}
