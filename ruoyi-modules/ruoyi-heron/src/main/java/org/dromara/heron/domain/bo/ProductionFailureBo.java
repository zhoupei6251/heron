package org.dromara.heron.domain.bo;

/**
 * 可定位失败信息；外部结果不明必须显式标记。
 *
 * @param code                  失败码；externalOutcomeUnknown 为 true 时最终落库固定为 external_outcome_unknown
 * @param stage                 失败阶段；非空时同步把该步骤置为失败
 * @param inputLocator          定位失败输入的引用，超长由服务端截断
 * @param reason                可读原因；externalOutcomeUnknown 为 true 时被替换为固定文案
 * @param externalOutcomeUnknown 外部结果是否未知；未知按失败处理，错误码固定为 external_outcome_unknown
 */
public record ProductionFailureBo(String code, String stage, String inputLocator,
                                  String reason, boolean externalOutcomeUnknown) {
}
