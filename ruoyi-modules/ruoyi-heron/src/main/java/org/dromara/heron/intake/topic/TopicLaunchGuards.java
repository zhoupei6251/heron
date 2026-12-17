package org.dromara.heron.intake.topic;

import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronTopicDecision;

/**
 * 启动链路共用的冻结决策校验：产品线、路由键/来源类型、请求字段与冻结值一致性。
 *
 * <p>快照与决策是唯一生产路由权威；请求里带的旧标题、URL、sourceId 只能做一致性校验，
 * 不一致必须拒绝，不能覆盖冻结证据。
 *
 * <p>两条线的选题发起服务（{@code article.workbench}、{@code video.pipeline}）共用，因此公开。
 */
public final class TopicLaunchGuards {

    private TopicLaunchGuards() {
    }

    /** 决策产品线必须与启动入口一致：ARTICLE 决策不能走 Vibe，VIDEO 决策不能走图文。 */
    public static void requireLine(HeronTopicDecision decision, String expectedLine) {
        if (!expectedLine.equalsIgnoreCase(decision.getLine())) {
            throw new HeronBusinessException(409, "topic_launch_line_mismatch",
                "该决策不是 " + expectedLine + " 产品线，不能通过本入口启动");
        }
    }

    /** 决策冻结的 routeKey/sourceType 必须与产品线自洽，不能凭请求改走另一条生产路径。 */
    public static void requireRouteConsistent(HeronTopicDecision decision) {
        String routeKey = decision.getRouteKey();
        if ("ARTICLE".equals(decision.getLine())) {
            if (routeKey != null && !"article_line:article".equals(routeKey)) {
                throw new HeronBusinessException(409, "topic_launch_route_mismatch", "决策路由键与图文产品线不一致");
            }
            return;
        }
        if ("VIDEO".equals(decision.getLine())) {
            if (routeKey != null && !routeKey.startsWith("vibe_video:")) {
                throw new HeronBusinessException(409, "topic_launch_route_mismatch", "决策路由键与视频产品线不一致");
            }
            String expected = TopicFeatureScorer.routeKey("VIDEO", decision.getSourceType());
            if (routeKey != null && expected != null && !expected.equals(routeKey)) {
                throw new HeronBusinessException(409, "topic_launch_route_mismatch", "来源类型与决策路由键不一致");
            }
        }
    }

    /** 请求字段与冻结值不一致时拒绝；请求留空则采用冻结值。 */
    public static void requireConsistent(String field, String requested, String frozen) {
        if (requested == null || requested.isBlank()) {
            return;
        }
        if (frozen == null || !requested.strip().equals(frozen.strip())) {
            throw new HeronBusinessException(409, "topic_launch_request_conflict",
                "请求 " + field + " 与冻结快照不一致，不能覆盖冻结证据");
        }
    }
}
