package org.dromara.heron.kernel.illustration.model;

/**
 * 一次图片生成请求。
 *
 * @param modelId      注册表里的模型 id，用于日志与溯源
 * @param model        厂商内模型名
 * @param baseUrl      模型定义里的网关根地址
 * @param prompt       提示词
 * @param size         期望像素尺寸（如 {@code 1024x1024}），来自模型默认或调用方，可空
 * @param quality      质量档（如 {@code auto} / {@code high}），可空
 * @param steps        生成步数；null 表示交给厂商默认值
 * @param outputFormat 输出格式；null 表示使用模型默认输出
 * @param seed         随机种子；null 表示不指定
 */
public record ImageModelRequest(String modelId, String model, String baseUrl, String prompt,
                                String size, String quality, Integer steps,
                                String outputFormat, Long seed) {

    /** 兼容不含 size/quality 的构造：两项置空，按适配器默认。 */
    public ImageModelRequest(String modelId, String model, String baseUrl, String prompt, Integer steps,
                             String outputFormat, Long seed) {
        this(modelId, model, baseUrl, prompt, null, null, steps, outputFormat, seed);
    }

    /** 兼容旧构造：baseUrl/size/quality 置空，由适配器配置或调用方补充。 */
    public ImageModelRequest(String modelId, String model, String prompt, Integer steps,
                             String outputFormat, Long seed) {
        this(modelId, model, null, prompt, null, null, steps, outputFormat, seed);
    }
}
