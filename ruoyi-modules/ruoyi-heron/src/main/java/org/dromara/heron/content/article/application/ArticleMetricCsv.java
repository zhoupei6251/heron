package org.dromara.heron.content.article.application;

import org.dromara.heron.domain.HeronBusinessException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 平台导出 CSV 的导入解析：只认表头映射，不猜列序。
 *
 * <p>支持头条后台导出的常见中文列名和英文列名；百分比去掉 % 后按数值保存，
 * 不在导入层换算口径，避免把 12% 写成 0.12 或反过来。
 *
 * <p>shortcut: 不解析带引号的逗号单元格，平台导出不产生该格式；出现引号列时升级为 CSV 解析库。
 */
public final class ArticleMetricCsv {

    public record Row(long publicationId, String windowKey, ObjectNode metrics) { }

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int MAX_ROWS = 5000;
    private static final Map<String, String> COLUMNS = columns();

    private ArticleMetricCsv() { }

    public static List<Row> parse(InputStream input) {
        if (input == null) throw invalid("CSV 文件为空");
        List<String> lines = readLines(input);
        if (lines.size() < 2) throw invalid("CSV 需要表头和至少一行数据");
        List<String> header = split(lines.getFirst());
        int publicationColumn = index(header, "publicationid", "作品id", "文章id", "publication_id");
        int windowColumn = index(header, "windowkey", "窗口", "采集窗口", "window");
        if (publicationColumn < 0 || windowColumn < 0) {
            throw invalid("CSV 表头必须包含 publicationId 和 windowKey（或 作品ID/窗口）");
        }
        List<Row> rows = new ArrayList<>();
        for (int i = 1; i < lines.size(); i++) {
            String line = lines.get(i).strip();
            if (line.isEmpty()) continue;
            if (rows.size() >= MAX_ROWS) throw invalid("CSV 超过 " + MAX_ROWS + " 行上限");
            List<String> values = split(line);
            long publicationId = number(values, publicationColumn, "publicationId");
            String window = value(values, windowColumn);
            ObjectNode metrics = JSON.createObjectNode();
            for (int column = 0; column < header.size(); column++) {
                String metric = COLUMNS.get(header.get(column).strip().toLowerCase(Locale.ROOT));
                if (metric == null || column == publicationColumn || column == windowColumn) continue;
                String raw = value(values, column);
                if (raw.isEmpty() || "-".equals(raw)) continue;
                metrics.put(metric, metricNumber(raw, metric));
            }
            if (metrics.isEmpty()) throw invalid("第 " + (i + 1) + " 行没有任何指标");
            rows.add(new Row(publicationId, window, metrics));
        }
        if (rows.isEmpty()) throw invalid("CSV 没有可导入的数据行");
        return List.copyOf(rows);
    }

    private static List<String> readLines(InputStream input) {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
            List<String> lines = new ArrayList<>();
            String line;
            while ((line = reader.readLine()) != null) {
                // 平台导出的 UTF-8 BOM 不能进入表头，否则第一列永远匹配不上。
                if (lines.isEmpty()) line = line.replaceFirst("^\\uFEFF", "");
                lines.add(line);
            }
            return lines;
        } catch (IOException e) {
            throw invalid("CSV 读取失败");
        }
    }

    private static List<String> split(String line) {
        List<String> values = new ArrayList<>();
        for (String value : line.split(",", -1)) values.add(value.strip());
        return values;
    }

    private static int index(List<String> header, String... names) {
        Set<String> wanted = Set.of(names);
        for (int i = 0; i < header.size(); i++) {
            String name = header.get(i).strip().toLowerCase(Locale.ROOT);
            if (wanted.contains(name)) return i;
        }
        return -1;
    }

    private static String value(List<String> values, int column) {
        return column < values.size() ? values.get(column) : "";
    }

    private static long number(List<String> values, int column, String field) {
        String raw = value(values, column);
        try {
            long id = Long.parseLong(raw);
            if (id <= 0) throw new NumberFormatException();
            return id;
        } catch (NumberFormatException e) {
            throw invalid("CSV " + field + " 不合法：" + raw);
        }
    }

    private static double metricNumber(String raw, String field) {
        String value = raw.replace("%", "").replace(",", "").strip();
        try {
            double number = Double.parseDouble(value);
            if (number < 0) throw new NumberFormatException();
            return number;
        } catch (NumberFormatException e) {
            throw invalid("CSV 指标 " + field + " 不合法：" + raw);
        }
    }

    private static Map<String, String> columns() {
        Map<String, String> map = new HashMap<>();
        put(map, "views", "views", "阅读量", "阅读数", "展现阅读");
        put(map, "impressions", "impressions", "展现量", "曝光量", "推荐量");
        put(map, "clicks", "clicks", "点击量", "点击");
        put(map, "ctr", "ctr", "点击率");
        put(map, "avgread", "avgRead", "平均阅读时长", "阅读时长");
        put(map, "completionrate", "completionRate", "完读率", "完成率");
        put(map, "likes", "likes", "点赞", "点赞量");
        put(map, "comments", "comments", "评论", "评论量");
        put(map, "shares", "shares", "分享", "分享量", "转发");
        put(map, "follows", "follows", "关注", "涨粉", "新增粉丝");
        return Map.copyOf(map);
    }

    private static void put(Map<String, String> map, String key, String field, String... aliases) {
        map.put(key.toLowerCase(Locale.ROOT), field);
        for (String alias : aliases) map.put(alias.toLowerCase(Locale.ROOT), field);
    }

    private static HeronBusinessException invalid(String message) {
        return new HeronBusinessException(400, "article_metric_csv", message);
    }
}
