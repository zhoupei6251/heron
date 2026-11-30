package org.dromara.heron.domain.bo;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * 受控子进程请求；路径与工具名都需服务端校验。
 *
 * @param tool          可执行工具，仅允许 node / ffmpeg / ffprobe / python
 * @param arguments     参数列表，最多 64 个，每个不超过 2048 字符且不能含 NUL 或换行
 * @param workDirectory 工作目录；非空时必须等于本次尝试的工作目录
 * @param timeout       超时；null 取上限 600 秒，实际取值须在 1-600 秒内
 * @param environment   额外环境变量，null 归一为空 Map，构造时复制
 */
public record ProductionProcessBo(String tool, List<String> arguments,
                                  Path workDirectory, Duration timeout,
                                  Map<String, String> environment) {

    /** 环境变量归一为不可变 Map，调用方后续修改不会影响本次请求。 */
    public ProductionProcessBo {
        environment = environment == null ? Map.of() : Map.copyOf(environment);
    }

    /** 不带额外环境变量的便捷构造。 */
    public ProductionProcessBo(String tool, List<String> arguments, Path workDirectory, Duration timeout) {
        this(tool, arguments, workDirectory, timeout, Map.of());
    }
}
