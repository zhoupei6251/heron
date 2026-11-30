package org.dromara.heron.domain.vo;

/**
 * 受控子进程结果；stdout/stderr 仅保留受限长度。
 *
 * @param exitCode 子进程退出码
 * @param timedOut 是否等待超时
 * @param stopped  是否因超时或线程中断被终止
 * @param stdout   截断后的标准输出
 * @param stderr   截断后的标准错误
 */
public record ProductionProcessVo(int exitCode, boolean timedOut, boolean stopped,
                                  String stdout, String stderr) {
}
