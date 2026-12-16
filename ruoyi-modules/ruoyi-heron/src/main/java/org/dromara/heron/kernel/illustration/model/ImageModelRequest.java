package org.dromara.heron.kernel.illustration.model;

/**
 * 一次图片生成请求。
 *
 * @param modelId      注册表里的模型 id，用于日志与溯源
 * @param model        厂商内模型名
 * @param prompt       提示词
 * @param steps        生成步数；null 表示交给厂商默认值
 * @param outputFormat 输出格式；null 表示使用模型默认输出
 * @param seed         随机种子；null 表示不指定
 */
public record ImageModelRequest(String modelId, String model, String prompt, Integer steps,
                                String outputFormat, Long seed) { }
