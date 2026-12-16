package org.dromara.heron.kernel.illustration.model;

import java.util.Set;

/**
 * 模型注册表条目，对应 {@code resources/model/<id>.json}。
 *
 * <p>支持 {@code image} 与 {@code text} 两种模态；插画链只引用 image，文本/JEV 供配置对齐与准入登记。
 *
 * @param id           链或配置引用的键，必须等于文件名去掉 {@code .json}
 * @param modality     {@code image} 或 {@code text}
 * @param vendor       厂商键；image 对应 {@link ImageModelAdapter}，text 目前为 {@code commandcode}
 * @param model        厂商内模型名（Command Code 为带斜杠的 id，如 {@code deepseek/deepseek-v4.1-flash}）
 * @param role         用途标签：{@code author}、{@code reviewer}、{@code jev}；image 可省略
 * @param baseUrl      OpenAI 兼容根地址；text 省略时默认 Command Code
 * @param capabilities 能力声明（image 与 text 字段按模态选用）
 * @param cost         预算闸估算成本（text 可为 0，表示按厂商账单）
 * @param enabled      是否登记为可用
 */
public record IllustrationModelSpec(String id, String modality, String vendor, String model, String role,
                                    String baseUrl, Capabilities capabilities, Cost cost, boolean enabled) {

    public IllustrationModelSpec {
        if (capabilities == null) {
            throw new IllegalArgumentException("capabilities 不能为 null");
        }
    }

    /** 兼容插画旧构造：省略 role / baseUrl。 */
    public IllustrationModelSpec(String id, String modality, String vendor, String model,
                                 Capabilities capabilities, Cost cost, boolean enabled) {
        this(id, modality, vendor, model, null, null, capabilities, cost, enabled);
    }

    /**
     * 模型能力：image 模态用文生图字段；text 模态用对话端点与上下文长度。
     */
    public record Capabilities(
        Boolean textToImage,
        Boolean referenceImage,
        Integer maxSteps,
        Set<String> outputFormats,
        Boolean builtInWatermark,
        Boolean chatCompletions,
        Boolean messages,
        Boolean responses,
        Long contextLength) {

        /** 兼容插画旧构造：文本字段置空。 */
        public Capabilities(Boolean textToImage, Boolean referenceImage, Integer maxSteps,
                            Set<String> outputFormats, Boolean builtInWatermark) {
            this(textToImage, referenceImage, maxSteps, outputFormats, builtInWatermark, null, null, null, null);
        }
    }

    public record Cost(String unit, double amount, String currency) { }
}
