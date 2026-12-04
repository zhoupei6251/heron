package org.dromara.heron.domain;

import java.util.Objects;

/**
 * 内容意图的一等模型：先描述“从哪来、做成什么、怎么产、风险多高”，
 * 再由 legacy adapter 映射到现有 {@code ProductionBizType}。
 *
 * <p>新入口只认 ContentBrief；{@code ProductionBizType} 保留为历史任务与
 * 执行队列适配层，不再新增枚举值。
 */
public record ContentBrief(Source source, Format format, Mode mode, RiskTier riskTier) {

    public ContentBrief {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(format, "format");
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(riskTier, "riskTier");
        if (source == Source.knowledge_pack && format == Format.article) {
            throw new IllegalArgumentException("知识包当前只支持视频");
        }
    }

    /** 内容来源。 */
    public enum Source {
        news, dataset, trend, knowledge_pack
    }

    /** 产物形态。 */
    public enum Format {
        video, article
    }

    /** 生产方式：模板化或创意生成。 */
    public enum Mode {
        template, creative
    }

    /** 风险等级：高风险内容需要更严的人工闸。 */
    public enum RiskTier {
        low, medium, high
    }
}
