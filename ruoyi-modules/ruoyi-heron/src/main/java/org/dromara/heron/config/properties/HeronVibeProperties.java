package org.dromara.heron.config.properties;

import lombok.Data;
import org.dromara.heron.video.pipeline.ReviewMode;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * Vibe 视频线配置：生产管线、自动产出/发布节奏、知识源准入。
 *
 * <p>按产线分文件后，这里是 Vibe 的唯一入口；新闻采集/来源在
 * {@link HeronNewsProperties}（{@code heron.news.collection}），
 * 头条图文线在 {@code heron.news.auto}，发布出口在 {@code heron.publish}。
 */
@Data
@ConfigurationProperties(prefix = "heron.vibe")
public class HeronVibeProperties {

    /** Vibe 生产管线总开关；关闭时新闻流水线 bean 不装配。 */
    private boolean pipelineEnabled;

    /**
     * 视频审片模式：AI_VISION 调视觉模型；HUMAN_REVIEW 只跑确定性技术检查并停在待人工审片。
     * 旧配置缺省为 AI_VISION。
     */
    private ReviewMode reviewMode = ReviewMode.AI_VISION;

    /** 自动产出与发布。 */
    private Auto auto = new Auto();

    /** 知识包来源：目录 data/knowledge/&lt;source-key&gt;；auto 是逐源自动准入。 */
    private List<KnowledgeSource> knowledgeSources = new ArrayList<>();

    @Data
    public static class Auto {
        /** 自动产出总开关；关闭时槽位触发只留痕，不认领不生产。 */
        private boolean enabled;

        /** 生产槽 cron 列表：每条触发一次「最多产出一条」，条数即每日产出上限。 */
        private List<String> slots = new ArrayList<>();

        /** 发布槽 cron 列表：publish-after-produce=false 时生效，每条触发一次库存择优发布。 */
        private List<String> publishSlots = new ArrayList<>();

        /**
         * 产出成功后立即尝试一次库存择优发布；开启后不再配置 publish-slots。
         *
         * <p>发布时机跟随产出完成；与 publish-slots 同时配置时后者被忽略。
         */
        private boolean publishAfterProduce;

        /** 自动槽位固定使用的模板；为空才交给模板选择器。 */
        private String template;

        /** 自动产出的成片是否自动确认发布；关闭则停在待确认，等人处理。 */
        private boolean confirmEnabled = true;

        /** 自动模式写库时代表系统的操作人；默认 admin（userId=1）。 */
        private Long actorId = 1L;
    }

    @Data
    public static class KnowledgeSource {
        private String sourceKey;
        private boolean auto;
    }
}
