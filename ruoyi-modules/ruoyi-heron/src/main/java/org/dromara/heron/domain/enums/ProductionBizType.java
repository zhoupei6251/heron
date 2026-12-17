package org.dromara.heron.domain.enums;

import java.util.List;

/**
 * 固定生产业务类型，不接受任意业务标识。
 *
 * <p>每条产线有独立执行入口；冻结快照里的 {@code kind} 仍决定产物清单与闸门。
 */
public enum ProductionBizType {
    /** 新闻文稿证据（{@code kind=article}）；枚举名 legacy，非产品线。 */
    news_explainer,
    /** 数据证据（{@code kind=data_board}）。 */
    data_board,
    /** 趋势证据（{@code kind=trend}）。 */
    trend_insight,
    /** 知识包证据（{@code kind=knowledge_explainer}）。 */
    knowledge_explainer,
    /** Vibe 创意引擎默认执行队列；证据来源在冻结快照 kind/sourceType。 */
    vibe_video,
    /**
     * 图文共享执行队列：与视频共用 Run/Task/Attempt/Event，但项目、权限和阶段执行器属于图文域。
     *
     * <p>它不参与 {@link #videoLanes()}，也不会被 {@link #admissionLane(boolean)} 重映射为
     * {@code vibe_video}。
     */
    article_line,
    /**
     * 音乐视频线：当前只有枚举值与容量锁行，没有 domain / pipeline bean。
     *
     * <p>shortcut: 没有菜单种子行，{@code heron:musicVideo:*} 两个权限拿不到，
     * 接真实流水线时必须同时补 sys_menu 与角色授权，否则提交会卡在 404 上。
     */
    music_video;

    /**
     * 共用新闻/Vibe 流水线的证据来源与执行队列枚举（legacy 名保留）。
     *
     * @return 不含 {@link #music_video}
     */
    public static List<ProductionBizType> videoLanes() {
        return List.of(news_explainer, data_board, trend_insight, knowledge_explainer, vibe_video);
    }

    /** 新任务按创作引擎开关调度，历史任务仍使用数据库里保存的业务类型。 */
    public ProductionBizType admissionLane(boolean creativeEnabled) {
        if (this == article_line) {
            return this;
        }
        return creativeEnabled && this != music_video ? vibe_video : this;
    }

    /** 可被统一视频产线消费的具体证据来源；图文队列有独立来源。 */
    public String sourceType() {
        return switch (this) {
            case news_explainer -> "news";
            case data_board -> "dataset";
            case trend_insight -> "trend";
            case knowledge_explainer -> "knowledge_pack";
            case article_line -> "article";
            case vibe_video, music_video -> throw new IllegalArgumentException("缺少具体视频来源：" + this);
        };
    }

    /**
     * 冻结快照 {@code kind} → 证据来源枚举。唯一映射点，别处不许再写 if。
     *
     * <p>缺省按新闻文稿证据：唯一不依赖数据集，猜错也比按数据证据取空数据强。
     */
    public static ProductionBizType fromKind(String kind) {
        return switch (kind == null ? "" : kind) {
            case "data_board" -> data_board;
            case "trend" -> trend_insight;
            case "knowledge_explainer" -> knowledge_explainer;
            case "article_line" -> article_line;
            default -> news_explainer;
        };
    }

    /**
     * 业务线 → 冻结快照 kind。没有 selection 的手工路径靠它定 kind，
     * 免得重出一条数据看板作品时被默认成解说线。
     */
    public String kind() {
        return switch (this) {
            case data_board -> "data_board";
            case trend_insight -> "trend";
            case knowledge_explainer -> "knowledge_explainer";
            case news_explainer, music_video, article_line -> "article";
            case vibe_video -> throw new IllegalStateException("统一队列类型没有固定内容来源");
        };
    }

    /** 流水线 bean 名；还没接流水线的线返回 null，worker 见到 null 就不轮询。 */
    public String pipelineBean() {
        return switch (this) {
            case news_explainer -> "newsExplainerPipeline";
            case data_board -> "dataBoardPipeline";
            case trend_insight -> "trendInsightPipeline";
            case knowledge_explainer -> "knowledgeExplainerPipeline";
            case vibe_video -> "vibeVideoPipeline";
            case article_line -> "articlePipeline";
            case music_video -> null;
        };
    }

    /** 业务域 bean 名；没有实现就返回 null，提交时按「能力缺失」拒绝。 */
    public String domainBean() {
        if (this == music_video) {
            return null;
        }
        if (this == article_line) {
            return "articleProductionDomain";
        }
        return "videoProductionDomain";
    }

    /**
     * 提交/生成该业务线作品所需的权限串。
     *
     * @return Sa-Token 权限标识
     */
    public String generatePermission() {
        return switch (this) {
            case music_video -> "heron:musicVideo:generate";
            case article_line -> "heron:articleProject:generate";
            default -> "heron:newsWork:generate";
        };
    }

    /**
     * 管理该业务线全部作品所需的权限串。
     *
     * @return Sa-Token 权限标识
     */
    public String allPermission() {
        return switch (this) {
            case music_video -> "heron:musicVideo:all";
            case article_line -> "heron:articleProject:query";
            default -> "heron:newsWork:all";
        };
    }
}
