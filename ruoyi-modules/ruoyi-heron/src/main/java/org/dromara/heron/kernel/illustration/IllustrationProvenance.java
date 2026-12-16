package org.dromara.heron.kernel.illustration;

/**
 * 生成插画的溯源信息，随发布包写入。
 *
 * @param modelId          模型 id（模型注册表中的键）
 * @param vendor           厂商适配器键
 * @param styleCard        风格卡 id
 * @param styleCardVersion 风格卡版本
 * @param prompt           实际使用的提示词
 * @param seed             随机种子，可空
 * @param generatedAt      生成时间，ISO-8601 UTC 字符串
 */
public record IllustrationProvenance(String modelId, String vendor, String styleCard,
                                     String styleCardVersion, String prompt, Long seed,
                                     String generatedAt) { }
