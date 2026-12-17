package org.dromara.heron.kernel.illustration.model;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 模型注册表条目，对应 {@code resources/model/<id>.json}。
 *
 * <p>支持 {@code image} 与 {@code text} 两种模态；插画链只引用 image，文本/JEV 供配置对齐与准入登记。
 * 借鉴「配置即契约」做法把文档出处、默认推理参数、退避重试与熔断阈值都声明在模型 JSON 里，但拒绝
 * SpEL/JSONPath 脚本模板，请求与响应契约仍在强类型适配器内保持编译期可查。
 *
 * @param id           链或配置引用的键，必须等于文件名去掉 {@code .json}
 * @param modality     {@code image} 或 {@code text}
 * @param vendor       厂商键；image 对应 {@link ImageModelAdapter}，text 目前为 {@code commandcode}
 * @param model        厂商内模型名（Command Code 为带斜杠的 id，如 {@code deepseek/deepseek-v4.1-flash}）
 * @param role         用途标签：{@code author}、{@code reviewer}、{@code jev}；image 可省略
 * @param baseUrl      OpenAI / 厂商网关根地址；image 启用模型与 text 模型都应声明
 * @param docs         厂商官方文档与定价出处（可选），用于核价与字段溯源
 * @param capabilities 能力声明（image 与 text 字段按模态选用）
 * @param defaults     模型默认生成参数（可选），如 size/aspectRatio/quality/steps
 * @param retry        上游瞬态错误重试策略（可选），含最大重试、退避与可重试错误码
 * @param circuit      模型级连续失败熔断参数（可选），缺省走网关默认阈值
 * @param cost         预算闸估算成本（text 可为 0，表示按厂商账单）
 * @param quality      模型质量评分与评价（可选）：插画链按 score 从高到低排序，未声明排最后；
 *                     默认链准入时缺失评分视为不过线（见 {@code ModelRegistry#admittedChain}）
 * @param enabled      是否登记为可用
 * @param reasoning    文本模型思考强度声明（可选）：{@code options} 为可选档位，{@code effort} 为默认档位
 */
public record IllustrationModelSpec(String id, String modality, String vendor, String model, String role,
                                    String baseUrl, Docs docs, Capabilities capabilities, Defaults defaults,
                                    Retry retry, Circuit circuit, Cost cost, Quality quality, boolean enabled,
                                    Reasoning reasoning) {

    public IllustrationModelSpec {
        if (capabilities == null) {
            throw new IllegalArgumentException("capabilities 不能为 null");
        }
    }

    /** 兼容旧构造：省略 docs / defaults / retry / circuit / reasoning。 */
    public IllustrationModelSpec(String id, String modality, String vendor, String model, String role,
                                 String baseUrl, Capabilities capabilities, Cost cost, boolean enabled) {
        this(id, modality, vendor, model, role, baseUrl, null, capabilities, null, null, null, cost, null, enabled,
            null);
    }

    /** 兼容插画旧构造：省略 role / baseUrl 及扩展配置段。 */
    public IllustrationModelSpec(String id, String modality, String vendor, String model,
                                 Capabilities capabilities, Cost cost, boolean enabled) {
        this(id, modality, vendor, model, null, null, null, capabilities, null, null, null, cost, null, enabled,
            null);
    }

    /** 厂商官方文档与价格核对记录，供后续变更溯源。 */
    public record Docs(String api, String pricing, String verifiedAt, String note) { }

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

    /**
     * 模型默认参数：由模型 JSON 声明，适配器按自身支持的白名单字段消费，不让各厂商参数散落进代码常量。
     *
     * @param size         像素尺寸或分辨率档（如 {@code 1024x1024}）
     * @param aspectRatio  宽高比（如 {@code 16:9}），适配器不支持时忽略
     * @param quality      质量档（如 {@code auto} / {@code high}）
     * @param steps        生图步数；null 交给厂商默认
     * @param extra        扩展键值（只承载已核实的标量配置，不放脚本表达式）
     */
    public record Defaults(String size, String aspectRatio, String quality, Integer steps, Map<String, String> extra) { }

    /**
     * 文本模型思考强度声明。
     *
     * @param options 模型目录声明的可选档位（如 {@code off}/{@code low}/{@code high}/{@code max}）
     * @param effort  默认思考强度，必须落在 {@code options} 内
     */
    public record Reasoning(List<String> options, String effort) { }

    /**
     * 瞬态错误指数退避重试策略（只针对显式声明的可重试错误码，如限流/上游 5xx，不重试鉴权与参数错误）。
     *
     * @param maxRetries        重试次数上限（不含首次），0 表示不重试
     * @param initialDelayMs    首次重试前等待毫秒数
     * @param backoffMultiplier 退避倍数（须 > 0）
     * @param maxDelayMs        单次等待封顶毫秒数
     * @param retryableCodes    允许重试的归一化错误码（如 {@code illustration_model_rate_limit}）
     */
    public record Retry(Integer maxRetries, Long initialDelayMs, Double backoffMultiplier, Long maxDelayMs,
                        List<String> retryableCodes) { }

    /**
     * 模型级连续失败熔断参数，避免单模型持续不可用时每段都白等超时才切替补。
     *
     * @param failureThreshold 连续失败多少次打开熔断（默认 3，≤0 关闭熔断）
     * @param openSeconds      熔断打开后冷却多少秒再放行一次探测（默认 60）
     */
    public record Circuit(Integer failureThreshold, Integer openSeconds) { }

    public record Cost(String unit, double amount, String currency) { }

    /**
     * 模型质量评分：用于插画链排序与日志，不代表厂商宣传口径。
     *
     * @param score      0–100，越高越好；缺失或越界视为不可用评分
     * @param note       评价摘要（画风适配、水印、延迟等），只做人工维护的记录
     * @param measuredAt 评分最近核对的日期，ISO 日期字符串
     */
    public record Quality(Integer score, String note, String measuredAt) {

        /** 排序用分值；未声明返回 {@link Integer#MIN_VALUE}，让它在降序里排最后。 */
        public int sortScore() {
            return score == null ? Integer.MIN_VALUE : score;
        }
    }
}
