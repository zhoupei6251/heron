package org.dromara.heron.kernel.support;

import org.dromara.heron.config.properties.HeronProductionProperties;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.bo.ProductionProcessBo;
import org.dromara.heron.domain.vo.ProductionProcessVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.kernel.artifact.ProductionArtifactService;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 固定工具的受控执行；真实隔离依赖 Linux 监护脚本，其他平台只能做可移植校验。
 */
@Slf4j
@Service
public class ProductionProcessService {

    private static final Set<String> TOOLS = Set.of("node", "ffmpeg", "ffprobe", "python");
    private static final int MAX_OUTPUT_BYTES = 1024 * 1024;
    // ffmpeg 音效床按“每条提示一个 -i”组装参数，正常 20+ 镜头就会超过 64；
    // 上限用于挡住异常调用，不是业务约束，256 仍远低于各平台命令行长度上限。
    private static final int MAX_ARGUMENTS = 256;
    // FFmpeg 9 不再支持 -filter_complex_script，音效床滤镜图只能内联；
    // 单参数上限放宽到 16 KiB，仍低于 Windows 32 KiB 命令行总长。
    private static final int MAX_ARGUMENT_LENGTH = 16 * 1024;
    private static final int MAX_TIMEOUT_SECONDS = 600;
    private static final int STOP_GRACE_SECONDS = 10;
    private static final int MAX_ENV_VALUE_LENGTH = 4096;
    private static final Pattern ENV_NAME = Pattern.compile("[A-Z][A-Z0-9_]{0,63}");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final HeronProductionProperties properties;
    private final ProductionArtifactService artifacts;
    private final ProductionRuntimeIdentityService identities;

    public ProductionProcessService(HeronProductionProperties properties, ProductionArtifactService artifacts) {
        this(properties, artifacts, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public ProductionProcessService(HeronProductionProperties properties, ProductionArtifactService artifacts,
                                    ProductionRuntimeIdentityService identities) {
        this.properties = properties;
        this.artifacts = artifacts;
        this.identities = identities;
    }

    /**
     * 在本次尝试目录内执行一个白名单工具，带超时与可选监护脚本。
     *
     * <p>监护模式由 process_guard.py 记录进程组身份，超时或中断会终止监护进程并触发子进程组收尾；
     * 参数/环境变量不合规、工作目录不属于本次尝试、输出超过 1 MiB 都会直接拒绝。
     *
     * @param run     本次尝试上下文，决定工作目录、运行令牌与身份登记
     * @param command 工具名（node/ffmpeg/ffprobe/python）、参数、超时与环境变量
     * @return 退出码、是否超时/被停止与实际捕获的标准输出与错误
     * @throws HeronBusinessException 参数不合法（400）、输出超限/执行被中断（409）或监护不可用（503）
     */
    public ProductionProcessVo run(ProductionRunVo run, ProductionProcessBo command) {
        int timeoutSeconds = validate(run, command);
        boolean guarded = properties.isGuardEnabled();
        Path work = artifacts.prepareWorkDirectory(run);
        Path identity = work.resolve("guard-identity.json");
        List<String> argv = new ArrayList<>();
        if (guarded) {
            argv.addAll(List.of(
                properties.getPython(),
                guardScript().toString(),
                "--timeout", Integer.toString(timeoutSeconds),
                "--identity", identity.toString(),
                "--",
                toolPath(command.tool())));
        } else {
            // shortcut: 绕过监护脚本只用于 Windows 开发机，失去内存/CPU/文件 rlimit 与进程组终止，也失去终止确认能力。
            argv.add(toolPath(command.tool()));
        }
        argv.addAll(command.arguments() == null ? List.of() : command.arguments());

        log.debug("启动受控进程 taskId={} tool={} args={} timeout={}s guarded={}",
            run.taskId(), command.tool(), command.arguments() == null ? 0 : command.arguments().size(),
            timeoutSeconds, guarded);
        Process process;
        long started = System.nanoTime();
        try {
            ProcessBuilder builder = new ProcessBuilder(argv).directory(work.toFile());
            builder.environment().putAll(command.environment());
            process = builder.start();
        } catch (IOException e) {
            log.error("受控进程启动失败 taskId={} tool={}", run.taskId(), command.tool(), e);
            throw new HeronBusinessException(503, "production_guard_unavailable", "受控执行不可用");
        }
        if (guarded && !persistIdentity(run, identity)) {
            log.warn("受控进程身份写入失败，终止本次执行 taskId={} tool={}", run.taskId(), command.tool());
            terminate(process);
            throw new HeronBusinessException(503, "production_identity_unavailable", "执行身份不可用");
        }
        BoundedOutput stdout = new BoundedOutput();
        BoundedOutput stderr = new BoundedOutput();
        Thread outReader = drain(process.getInputStream(), stdout);
        Thread errReader = drain(process.getErrorStream(), stderr);

        boolean interrupted = false;
        boolean timedOut = false;
        boolean stopped = false;
        try (OutputStream stdin = process.getOutputStream()) {
            if (!process.waitFor(timeoutSeconds + STOP_GRACE_SECONDS, TimeUnit.SECONDS)) {
                timedOut = true;
                stopped = true;
            }
        } catch (InterruptedException e) {
            interrupted = true;
            stopped = true;
            Thread.currentThread().interrupt();
        } catch (IOException ignored) {
            // 关闭 stdin 即触发监护脚本终止子组，无需额外处理
        } finally {
            if (stopped) {
                terminate(process);
            }
            join(outReader);
            join(errReader);
        }
        if (stdout.overflow || stderr.overflow) {
            throw new HeronBusinessException(409, "production_output_limit", "子进程输出超过 1MiB");
        }
        if (interrupted) {
            throw new HeronBusinessException(409, "production_process_interrupted", "执行被中断");
        }

        int exitCode = process.exitValue();
        long costMs = (System.nanoTime() - started) / 1_000_000;
        Map<String, Object> result = guarded ? identityResult(identity) : null;
        if (result != null) {
            exitCode = number(result.get("exitCode"), exitCode);
            timedOut = timedOut || Boolean.TRUE.equals(result.get("timedOut"));
            stopped = stopped || Boolean.TRUE.equals(result.get("stopped"));
        }
        if (timedOut) {
            log.warn("受控进程超时被终止 taskId={} tool={} timeout={}s costMs={}",
                run.taskId(), command.tool(), timeoutSeconds, costMs);
        } else if (exitCode != 0) {
            log.warn("受控进程非零退出 taskId={} tool={} exit={} costMs={} stderr={}",
                run.taskId(), command.tool(), exitCode, costMs, tail(stderr.text()));
        } else {
            log.debug("受控进程完成 taskId={} tool={} costMs={}", run.taskId(), command.tool(), costMs);
        }
        return new ProductionProcessVo(exitCode, timedOut, stopped,
            stdout.text(), stderr.text());
    }

    /**
     * 只按步骤里持久化的启动身份终止；新恢复令牌不参与旧目录推导。
     */
    public boolean stopAndConfirm(ProductionRunVo run) {
        String identityJson = run == null || identities == null
            ? null : identities.latest(run.taskId(), run.attemptNo());
        if (identityJson == null) {
            log.debug("没有可终止的执行身份 taskId={}", run == null ? null : run.taskId());
            return false;
        }
        Map<String, Object> data;
        try {
            data = JSON.readValue(identityJson, Map.class);
        } catch (RuntimeException e) {
            log.warn("执行身份不可解析，放弃终止 taskId={}", run.taskId());
            return false;
        }
        long guardPid = number(data.get("guardPid"), -1);
        long pgid = number(data.get("pgid"), -1);
        long guardStartTicks = number(data.get("guardStartTicks"), -1);
        long childStartTicks = number(data.get("childStartTicks"),
            number(data.get("startTicks"), -1));
        String bootId = data.get("bootId") instanceof String value ? value : null;
        if (guardPid <= 0 || pgid <= 0 || childStartTicks < 0) {
            log.warn("执行身份缺少有效 pid/pgid，放弃终止 taskId={} guardPid={} pgid={}", run.taskId(), guardPid, pgid);
            return false;
        }
        if (bootId != null && !bootId.isBlank()) {
            String current = currentBootId();
            if (current == null) {
                log.warn("读取 bootId 失败，无法确认旧身份是否仍有效 taskId={}", run.taskId());
                return false;
            }
            if (!bootId.equals(current)) {
                log.info("机器已重启，旧执行身份自然失效 taskId={}", run.taskId());
                return true;
            }
        }
        if (File.separatorChar != '/') {
            return false;
        }
        boolean guardAlive = identityMatches(guardPid, guardStartTicks);
        boolean childGroupAlive = identityMatches(pgid, childStartTicks);
        if (!guardAlive && !childGroupAlive) {
            return groupGone(pgid);
        }
        log.info("终止受控进程 taskId={} guardPid={} pgid={}", run.taskId(), guardPid, pgid);
        if (guardAlive) {
            ProcessHandle.of(guardPid).ifPresent(ProcessHandle::destroy);
        }
        if (childGroupAlive) {
            signalGroup(pgid, "TERM");
        }
        if (awaitGone(guardPid, guardStartTicks, pgid, childStartTicks)) {
            return true;
        }
        if (identityMatches(guardPid, guardStartTicks)) {
            ProcessHandle.of(guardPid).ifPresent(ProcessHandle::destroyForcibly);
        }
        if (identityMatches(pgid, childStartTicks)) {
            signalGroup(pgid, "KILL");
        }
        boolean gone = awaitGone(guardPid, guardStartTicks, pgid, childStartTicks);
        if (!gone) {
            log.warn("未能确认受控进程退出 taskId={} guardPid={} pgid={}", run.taskId(), guardPid, pgid);
        }
        return gone;
    }

    private static boolean awaitGone(long guardPid, long guardStartTicks, long pgid,
                                     long childStartTicks) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(STOP_GRACE_SECONDS);
        while (System.nanoTime() < deadline) {
            if (!identityMatches(guardPid, guardStartTicks) && groupGone(pgid)) {
                return true;
            }
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return !identityMatches(guardPid, guardStartTicks) && groupGone(pgid);
    }

    private static void signalGroup(long pgid, String signal) {
        Path kill = Files.isExecutable(Path.of("/bin/kill"))
            ? Path.of("/bin/kill") : Path.of("/usr/bin/kill");
        try {
            Process process = new ProcessBuilder(kill.toString(), "-" + signal, "--", "-" + pgid)
                .redirectErrorStream(true).start();
            process.waitFor(2, TimeUnit.SECONDS);
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            log.warn("发送进程组信号失败 pgid={} signal={} reason={}", pgid, signal, e.toString());
        }
    }

    private boolean persistIdentity(ProductionRunVo run, Path identity) {
        if (identities == null) {
            return true;
        }
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (System.nanoTime() < deadline) {
            if (Files.isRegularFile(identity)) {
                try {
                    return identities.record(run, Files.readString(identity));
                } catch (IOException e) {
                    // 监护脚本尚未写完，下一轮再读
                } catch (RuntimeException e) {
                    log.warn("运行身份写入失败: taskId={}", run.taskId());
                    return false;
                }
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return false;
    }

    private int validate(ProductionRunVo run, ProductionProcessBo command) {
        if (run == null || command == null || command.tool() == null || !TOOLS.contains(command.tool())) {
            throw new HeronBusinessException(400, "production_invalid_tool", "工具不在允许清单内");
        }
        List<String> arguments = command.arguments() == null ? List.of() : command.arguments();
        if (arguments.size() > MAX_ARGUMENTS) {
            throw new HeronBusinessException(400, "production_invalid_arguments", "参数数量超限");
        }
        for (String argument : arguments) {
            if (argument == null || argument.length() > MAX_ARGUMENT_LENGTH
                || argument.indexOf('\0') >= 0 || argument.indexOf('\n') >= 0 || argument.indexOf('\r') >= 0) {
                throw new HeronBusinessException(400, "production_invalid_arguments", "参数内容不合法");
            }
        }
        int timeout = command.timeout() == null ? MAX_TIMEOUT_SECONDS : (int) command.timeout().toSeconds();
        if (timeout < 1 || timeout > MAX_TIMEOUT_SECONDS) {
            throw new HeronBusinessException(400, "production_invalid_timeout", "超时不在允许范围");
        }
        for (Map.Entry<String, String> variable : command.environment().entrySet()) {
            String value = variable.getValue();
            if (variable.getKey() == null || !ENV_NAME.matcher(variable.getKey()).matches()
                || value == null || value.length() > MAX_ENV_VALUE_LENGTH
                || value.indexOf('\0') >= 0 || value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0) {
                throw new HeronBusinessException(400, "production_invalid_environment", "环境变量不合法");
            }
        }
        if (command.workDirectory() != null) {
            Path expected = artifacts.prepareWorkDirectory(run).toAbsolutePath().normalize();
            if (!expected.equals(command.workDirectory().toAbsolutePath().normalize())) {
                throw new HeronBusinessException(400, "production_invalid_workdir", "工作目录必须来自本次尝试");
            }
        }
        return timeout;
    }

    private String toolPath(String tool) {
        return switch (tool) {
            case "node" -> properties.getNode();
            case "ffmpeg" -> properties.getFfmpeg();
            case "ffprobe" -> properties.getFfprobe();
            default -> properties.getPython();
        };
    }

    private Path guardScript() {
        Path directory = properties.getDataRoot().toAbsolutePath().normalize().resolve("runtime");
        Path script = directory.resolve("process_guard.py");
        try (InputStream resource = getClass().getResourceAsStream("/runtime/process_guard.py")) {
            if (resource == null) {
                throw new IllegalStateException("缺少 process_guard.py");
            }
            Files.createDirectories(directory);
            Path temporary = directory.resolve("process_guard.py." + java.util.UUID.randomUUID() + ".tmp");
            Files.copy(resource, temporary, StandardCopyOption.REPLACE_EXISTING);
            Files.move(temporary, script, StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE);
            return script;
        } catch (IOException e) {
            throw new HeronBusinessException(503, "production_guard_unavailable", "监护脚本不可用");
        }
    }

    private static Thread drain(InputStream input, BoundedOutput output) {
        Thread thread = new Thread(() -> output.consume(input), "heron-process-" + output.hashCode());
        thread.setDaemon(true);
        thread.start();
        return thread;
    }

    private static void join(Thread thread) {
        try {
            thread.join(TimeUnit.SECONDS.toMillis(5));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void terminate(Process process) {
        process.destroy();
        try {
            if (!process.waitFor(5, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                process.waitFor(5, TimeUnit.SECONDS);
            }
        } catch (InterruptedException e) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
        }
    }

    /** 用 /proc/&lt;pid&gt;/stat 的 starttime 校验 PID 未被复用；僵尸进程视为已退出。 */
    private static boolean identityMatches(long pid, long startTicks) {
        if (startTicks < 0) {
            return false;
        }
        try {
            String data = Files.readString(Path.of("/proc", Long.toString(pid), "stat"));
            String[] fields = data.substring(data.lastIndexOf(')') + 2).split(" ");
            return !"Z".equals(fields[0]) && Long.parseLong(fields[19]) == startTicks;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    /** 遍历 /proc 确认没有进程仍属于该进程组；/proc 不可读时返回 false，宁可当作未停止。 */
    private static boolean groupGone(long pgid) {
        Path proc = Path.of("/proc");
        if (!Files.isDirectory(proc)) {
            return false;
        }
        try (Stream<Path> entries = Files.list(proc)) {
            return entries
                .filter(Files::isDirectory)
                .filter(path -> path.getFileName().toString().chars().allMatch(Character::isDigit))
                .noneMatch(path -> groupOf(path) == pgid);
        } catch (IOException e) {
            return false;
        }
    }

    private static long groupOf(Path processDirectory) {
        try {
            String data = Files.readString(processDirectory.resolve("stat"));
            String[] fields = data.substring(data.lastIndexOf(')') + 2).split(" ");
            if ("Z".equals(fields[0])) {
                return -1;
            }
            return Long.parseLong(fields[2]);
        } catch (IOException | RuntimeException e) {
            return -1;
        }
    }

    /** 机器重启后 boot_id 会变，旧身份自然失效，不必再猜进程是否还在。 */
    private static String currentBootId() {
        try {
            return Files.readString(Path.of("/proc/sys/kernel/random/boot_id")).strip();
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static Map<String, Object> identityResult(Path identity) {
        try {
            Map<String, Object> data = JSON.readValue(Files.readString(identity), Map.class);
            Object result = data.get("result");
            return result instanceof Map<?, ?> ? castMap(result) : null;
        } catch (IOException | RuntimeException e) {
            log.debug("执行身份结果不可读，按原始退出码处理: {}", e.toString());
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Object value) {
        return (Map<String, Object>) value;
    }

    private static int number(Object value, int fallback) {
        return value instanceof Number number ? number.intValue() : fallback;
    }

    /** 日志只保留 stderr 尾部，避免整段构建输出淹没上下文。 */
    private static String tail(String text) {
        if (text == null) {
            return "";
        }
        String flat = text.strip().replace('\n', ' ');
        return flat.length() > 300 ? flat.substring(flat.length() - 300) : flat;
    }

    private static long number(Object value, long fallback) {
        return value instanceof Number number ? number.longValue() : fallback;
    }

    private static final class BoundedOutput {
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        private volatile boolean overflow;

        private void consume(InputStream input) {
            byte[] chunk = new byte[8192];
            try (input) {
                int read;
                while ((read = input.read(chunk)) >= 0) {
                    int remaining = MAX_OUTPUT_BYTES - buffer.size();
                    if (read > remaining) {
                        if (remaining > 0) {
                            buffer.write(chunk, 0, remaining);
                        }
                        overflow = true;
                        return;
                    }
                    buffer.write(chunk, 0, read);
                }
            } catch (IOException ignored) {
                // 子进程被终止时读取端关闭
            }
        }

        private String text() {
            return buffer.toString(StandardCharsets.UTF_8);
        }
    }
}
