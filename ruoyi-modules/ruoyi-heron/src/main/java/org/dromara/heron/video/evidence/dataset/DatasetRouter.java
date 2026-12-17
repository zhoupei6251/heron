package org.dromara.heron.video.evidence.dataset;

import org.dromara.heron.intake.topic.Column;
import lombok.RequiredArgsConstructor;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronDataSource;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.persistence.mapper.HeronDataSourceMapper;
import org.dromara.heron.persistence.mapper.HeronDatasetUsageMapper;
import org.dromara.heron.kernel.support.ModelJson;
import org.dromara.heron.kernel.support.OpenAiModelClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 热点题材 → 注册表闭集选源。模型只做选择题，不发现新源。
 * 7 天内用过的源不参与选择；选不中降级为数据速览，全部用尽则空槽告警。
 */
@Service
@RequiredArgsConstructor
public class DatasetRouter {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String SYSTEM = resource("/prompt/video/data-board/routing.md");
    private static final int DEDUP_DAYS = 7;

    private final OpenAiModelClient model;
    private final HeronDataSourceMapper dataSourceMapper;
    private final HeronDatasetUsageMapper usageMapper;

    /**
     * digest=true 表示没有热点匹配，按最新更新的源出「数据速览」。
     *
     * @param reason 为什么是这个源：热点命中带模型给的理由，降级速览说清是模型判 none 还是命中源已用过。
     *               只进决策留痕（{@code heron_auto_slot.pool_json}），不进冻结快照——
     *               快照只冻结「选了什么」，理由是人事后复盘用，生产不需要它。
     */
    public record Route(String sourceKey, boolean digest, String reason) {

        /** 冻结快照只有 source_key 与 digest 两个事实，没有理由；补 null，不编一个出来。 */
        public Route(String sourceKey, boolean digest) {
            this(sourceKey, digest, null);
        }
    }

    /**
     * 发现：哪些源此刻有资格参与选择。只查库、不调模型。
     * 建池时调一次，之后线内编辑只从这份快照里挑，不再重查——
     * 重查会让 7 天去重和探测状态在两次选择之间悄悄变掉。
     */
    public List<HeronDataSource> eligible(LocalDateTime now) {
        List<HeronDataSource> enabled = dataSourceMapper.enabledSources().stream()
            .filter(source -> "ok".equals(source.getProbeStatus())).toList();
        if (enabled.isEmpty()) throw slotEmpty("没有探测为 ok 的启用源");
        Set<String> recent = usageMapper.recentSourceKeys(now.minusDays(DEDUP_DAYS));
        List<HeronDataSource> eligible = enabled.stream()
            .filter(source -> !recent.contains(source.getSourceKey())).toList();
        if (eligible.isEmpty()) throw slotEmpty("7 天内可用的数据源已用尽");
        return eligible;
    }

    /** 选择：从给定候选里让模型挑一条。不查库，候选集合由调用方冻结。 */
    public Route pick(ProductionRunVo run, JsonNode input, List<HeronDataSource> eligible) {
        String reply = model.chat(run, "dataset-route", SYSTEM, prompt(input, eligible));
        return plan(reply, eligible, eligible.stream().map(HeronDataSource::getSourceKey).collect(Collectors.toSet()));
    }

    /**
     * 老入口：发现 + 选择一步到位。
     * 只留给 {@code VideoProductionPipeline.frozenSelection} 缺 selection 的历史快照回退，
     * 新链路应当分别调 {@link #eligible} 与 {@link #pick}。
     */
    public Route route(ProductionRunVo run, JsonNode input) {
        return pick(run, input, eligible(LocalDateTime.now()));
    }

    /** 纯决策：热点命中出热点片；none 或命中近 7 天已用源时降级速览。 */
    public static Route plan(String reply, List<HeronDataSource> eligible, Set<String> enabledKeys) {
        String key;
        String why;
        try {
            JsonNode node = reply == null ? null : JSON.readTree(ModelJson.unwrap(reply));
            key = node == null ? "" : node.path("source_key").asString("");
            // 理由是可选字段：模型偶尔只给 source_key，缺了就不留痕，不因此判整次失败
            why = node == null ? "" : node.path("reason").asString("");
        } catch (RuntimeException e) {
            throw new HeronBusinessException(409, "dataset_route_invalid", "选源输出不是 JSON");
        }
        if (key.isBlank()) {
            throw new HeronBusinessException(409, "dataset_route_invalid", "选源输出缺少 source_key");
        }
        if ("none".equals(key)) return digest(eligible, "模型判 none" + (why.isBlank() ? "" : "：" + why));
        if (!enabledKeys.contains(key)) {
            throw new HeronBusinessException(409, "dataset_route_invalid", "模型选了未启用的源：" + key);
        }
        if (eligible.stream().noneMatch(source -> source.getSourceKey().equals(key))) {
            return digest(eligible, "命中的源近 7 天已用过：" + key);
        }
        return new Route(key, false, why.isBlank() ? "模型选中：" + key : why);
    }

    /** 速览按栏目权重轮换（20 期），栏内再按更新频率与最近更新选。 */
    public static Route digest(List<HeronDataSource> eligible) {
        return digest(eligible, null);
    }

    public static Route digest(List<HeronDataSource> eligible, String why) {
        int start = Math.floorMod(LocalDate.now().getDayOfYear(), CYCLE.size());
        for (int offset = 0; offset < CYCLE.size(); offset++) {
            Column column = CYCLE.get((start + offset) % CYCLE.size());
            HeronDataSource pick = bestIn(eligible, column);
            if (pick != null) {
                return new Route(pick.getSourceKey(), true, digestReason(pick, column, why));
            }
        }
        HeronDataSource any = bestIn(eligible, null);
        if (any == null) throw slotEmpty("没有可用的数据源");
        return new Route(any.getSourceKey(), true, digestReason(any, null, why));
    }

    /** 降级的理由要能回答「为什么不是热点片」：栏目轮换 + 触发降级的原始判断。 */
    private static String digestReason(HeronDataSource pick, Column column, String why) {
        String base = "降级速览：" + (column == null ? "无可用栏目" : column.displayName() + " 当日轮换") + "（"
            + pick.getSourceKey() + "，cadence=" + pick.getCadence() + "）";
        return why == null || why.isBlank() ? base : base + "；" + why;
    }

    /** 栏内择优：先比更新频率，再比最近更新时间（未更新过的排最后），最后按 key 保证结果稳定。 */
    private static HeronDataSource bestIn(List<HeronDataSource> eligible, Column column) {
        return eligible.stream()
            .filter(source -> column == null || Column.forSource(source.getSourceKey()) == column)
            .max(Comparator.<HeronDataSource>comparingInt(source -> cadenceRank(source.getCadence()))
                .thenComparing(HeronDataSource::getLastUpdated, Comparator.nullsFirst(Comparator.naturalOrder()))
                .thenComparing(HeronDataSource::getSourceKey))
            .orElse(null);
    }

    /** 20 期一轮：科技 6、市场 4、商业 4、趋势 3、图鉴 3。 */
    public static List<Column> cycle() {
        List<Column> cycle = new ArrayList<>();
        for (int index = 0; index < 6; index++) cycle.add(Column.TECH);
        for (int index = 0; index < 4; index++) cycle.add(Column.MARKET);
        for (int index = 0; index < 4; index++) cycle.add(Column.BUSINESS);
        for (int index = 0; index < 3; index++) cycle.add(Column.TREND);
        for (int index = 0; index < 3; index++) cycle.add(Column.ATLAS);
        return List.copyOf(cycle);
    }

    private static final List<Column> CYCLE = cycle();

    /** 更新频率的排序权重：越高越优先，未知节奏排最后。 */
    static int cadenceRank(String cadence) {
        return switch (cadence == null ? "" : cadence) {
            case "realtime", "daily" -> 3;
            case "monthly" -> 2;
            case "annual" -> 1;
            default -> 0;
        };
    }

    private static HeronBusinessException slotEmpty(String reason) {
        return new HeronBusinessException(409, "dataset_slot_empty", reason);
    }

    private static String prompt(JsonNode input, List<HeronDataSource> eligible) {
        StringBuilder text = new StringBuilder()
            .append("标题：").append(input.path("title").asString("")).append('\n')
            .append("草稿：").append(input.path("draft").asString("")).append('\n')
            .append("可选源（近 7 天未用过）：\n");
        for (HeronDataSource source : eligible) {
            Column column = Column.forSource(source.getSourceKey());
            text.append("- ").append(source.getSourceKey())
                .append(" | ").append(source.getName())
                .append(" | 栏目=").append(column.displayName()).append("（权重 ").append(column.weight()).append("）")
                .append(" | cadence=").append(source.getCadence())
                .append(" | shapes=").append(source.getShapes())
                .append('\n');
        }
        return text.append("按契约输出 JSON。热点同时匹配多个源时优先权重高的栏目，但不能为了权重牺牲题材相关性。")
            .toString();
    }

    private static String resource(String path) {
        try (InputStream stream = DatasetRouter.class.getResourceAsStream(path)) {
            if (stream == null) throw new IllegalStateException("缺少提示词资源 " + path);
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("提示词资源不可读 " + path, e);
        }
    }
}
