package org.dromara.heron.content.research;

import org.dromara.heron.domain.HeronBusinessException;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * 研究适配器共用的小工具：错误码、数值解析、时间转换。
 *
 * <p>{@link TopicSourceAdapter} 是跨线扩展点，视频证据适配器在 {@code video.evidence.*} 实现，
 * 因此错误码与时间/空串转换公开；数值解析仍只供本包使用。
 */
public final class ResearchSupport {

    private ResearchSupport() {
    }

    /** 未落地/无能力的来源：稳定错误码带来源类型，调用方据此排除路由，不降级成新闻。 */
    public static HeronBusinessException unsupported(String sourceType, String message) {
        return new HeronBusinessException(409, "research_source_unsupported:" + sourceType, message);
    }

    public static HeronBusinessException unsupported(String sourceType, String message, Throwable cause) {
        return new HeronBusinessException(409, "research_source_unsupported:" + sourceType, message, cause);
    }

    static Double optionalDouble(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) return null;
        if (node.isNumber()) return node.asDouble();
        String text = node.asString("");
        if (text.isBlank()) return null;
        try {
            return Double.parseDouble(text);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static Integer optionalInt(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) return null;
        if (node.isNumber()) return node.asInt();
        String text = node.asString("");
        if (text.isBlank()) return null;
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** ISO-8601 时刻转 UTC 本地时间；解析失败回退当前时刻，不伪造原始数据时间。 */
    public static LocalDateTime isoToLocal(String raw) {
        if (raw == null || raw.isBlank()) return LocalDateTime.now(ZoneOffset.UTC);
        try {
            return Instant.parse(raw).atZone(ZoneOffset.UTC).toLocalDateTime();
        } catch (RuntimeException e) {
            return LocalDateTime.now(ZoneOffset.UTC);
        }
    }

    public static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
