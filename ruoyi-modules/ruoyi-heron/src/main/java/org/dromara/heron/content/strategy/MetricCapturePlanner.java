package org.dromara.heron.content.strategy;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

/**
 * 24h / 72h / 7d 采集计划与幂等键口径。
 *
 * <p>纯确定性计算：不碰库、不调模型、不联网。采集时点 = 发布时间 + 固定偏移；
 * 幂等键 = 指标类型 + 对象 id + 窗口 + 采集时点桶 + 来源，重复采集同窗口同来源命中同一键。
 */
public final class MetricCapturePlanner {

    public static final String WINDOW_24H = "24h";
    public static final String WINDOW_72H = "72h";
    public static final String WINDOW_7D = "7d";

    public static final List<String> WINDOWS = List.of(WINDOW_24H, WINDOW_72H, WINDOW_7D);

    private static final Map<String, Duration> OFFSETS = Map.of(
        WINDOW_24H, Duration.ofHours(24),
        WINDOW_72H, Duration.ofHours(72),
        WINDOW_7D, Duration.ofDays(7));

    /** 时点桶精确到秒；同一计划时点的重复采集落在同一桶内。 */
    private static final DateTimeFormatter BUCKET = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private MetricCapturePlanner() {
    }

    /** 一条采集窗口计划：窗口键、偏移量、计划采集时点。 */
    public record CaptureWindow(String windowKey, Duration offset, LocalDateTime scheduledAt) {
    }

    /** 按发布时间算出三个采集时点；发布时间为空时拒绝计算。 */
    public static List<CaptureWindow> plan(LocalDateTime publishedAt) {
        if (publishedAt == null) {
            throw new IllegalArgumentException("publishedAt 不能为空");
        }
        return WINDOWS.stream()
            .map(window -> new CaptureWindow(window, OFFSETS.get(window), publishedAt.plus(OFFSETS.get(window))))
            .toList();
    }

    /** 窗口是否在 24h / 72h / 7d 白名单内。 */
    public static boolean isValidWindow(String windowKey) {
        return windowKey != null && WINDOWS.contains(windowKey.strip());
    }

    /**
     * 采集时点桶：有发布时间且窗口在偏移表内按计划时点（发布 + 偏移），否则按采样时间兜底。
     * 兜底只用于发布事实缺失或旧窗口的历史行，不反推发布时间。
     */
    public static LocalDateTime bucket(LocalDateTime publishedAt, String windowKey, LocalDateTime sampledAt) {
        Duration offset = windowKey == null ? null : OFFSETS.get(windowKey.strip());
        if (publishedAt != null && offset != null) {
            return publishedAt.plus(offset);
        }
        return sampledAt == null ? LocalDateTime.now(ZoneOffset.UTC) : sampledAt;
    }

    /**
     * 幂等键：{@code line:objectId:window:bucket:source}。
     *
     * @param line        指标类型：article / news
     * @param objectId    图文发布 id 或视频版本 id
     * @param windowKey   采集窗口
     * @param publishedAt 发布时间，可空（空则用采样时间兜底）
     * @param sampledAt   本次采样时间，发布时间为空时作为桶依据
     * @param sourceType  来源 API / EXPORT / MANUAL
     */
    public static String idempotencyKey(String line, long objectId, String windowKey,
                                        LocalDateTime publishedAt, LocalDateTime sampledAt, String sourceType) {
        String window = windowKey == null || windowKey.isBlank() ? "" : windowKey.strip();
        String source = sourceType == null || sourceType.isBlank() ? "MANUAL" : sourceType.strip().toUpperCase();
        LocalDateTime target = bucket(publishedAt, window, sampledAt);
        return line + ":" + objectId + ":" + window + ":" + BUCKET.format(target) + ":" + source;
    }
}
