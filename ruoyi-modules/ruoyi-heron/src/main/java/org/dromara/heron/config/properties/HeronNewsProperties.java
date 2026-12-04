package org.dromara.heron.config.properties;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 新闻采集与素材边界：来源白名单、热榜采集、数据机会、参考素材（{@code heron.news.collection}）。
 *
 * <p>头条图文自动线在 {@code heron.news.auto}（{@link ArticleAutoProperties}）；
 * Vibe 视频线在 {@link HeronVibeProperties}（{@code heron.vibe}）；
 * 发布出口在 {@link HeronPublishProperties}（{@code heron.publish}）。
 */
@Data
@ConfigurationProperties(prefix = "heron.news.collection")
public class HeronNewsProperties {

    /** 采集总开关；关闭时不跑任何来源采集。 */
    private boolean enabled;

    /** 部署侧精确主机名，不接受通配符与客户端 IP。 */
    private List<String> allowedHosts = new ArrayList<>();

    /** NewsNow 热榜实例基址；默认公共实例，切自托管（如 news.heronaigc.top）只改这一行。 */
    private String newsnowBaseUrl = "https://newsnow.busiyi.world";

    /** NewsNow 条目是否允许进入解说线正文抓取；默认关闭，避免原站反爬把失败率推高。 */
    private boolean newsnowArticleBodyAllowed;

    /**
     * 选题评分。默认关：关时不查已发布作品、不写 scores，选线与现在相同。
     * 打开后把分数和门禁写进槽位留痕；poolGateEnforced 为 true 时 BLOCK 不进自动池。
     */
    private OpportunityScoring opportunityScoring = new OpportunityScoring();

    /**
     * 数据机会分析开关。第一步只算机会、不接入生产，默认关闭；
     * 关闭时既没有定时任务，也不影响任何现有链路，只能由接口手动触发。
     */
    private boolean dataAnalysisEnabled;

    /** 数据机会分析的 cron：跑在第一个产出槽位之前，产出决策才有机会看到当天结果。 */
    private List<String> dataAnalysisSlots = new ArrayList<>();

    /** 分析窗口点数；与源的 cadence 一起解释，同一个数字对日频与年频含义不同。 */
    private int dataAnalysisWindowPoints = 120;

    /** 字幕烧录会增加一次整片编码，默认关以保持既有成片逐字节不变。 */
    private Subtitles subtitles = new Subtitles();

    /** 封面抽帧与裁切默认关，待字幕烧录稳定观察后再逐期启用。 */
    private Cover cover = new Cover();

    @Data
    public static class Subtitles {
        private boolean burn;
    }

    @Data
    public static class Cover {
        private boolean enabled;
    }

    /** 权重是起点，部署可以覆盖；不做配置中心。默认值与 OpportunityScoringConfig.defaults 保持一致。 */
    @Data
    public static class OpportunityScoring {
        private boolean enabled;
        /** 建池与认领前硬挡 duplicate_published 等门禁；默认开。 */
        private boolean poolGateEnforced = true;
        /** 阶段 2 批量打分条数。阶段 1 不读。 */
        private int topN = 12;
        private int evidenceWeight = 20;
        private int noveltyWeight = 15;
        private int timelinessWeight = 10;
        private int audienceWeight = 25;
        private int tensionWeight = 20;
        private int visualWeight = 10;
        private List<String> blocklist = new ArrayList<>();
    }

    /**
     * 市面爆款采集：定时跑抖音热点榜单，把热视频按位次存下来。
     *
     * <p>默认关。纯 HTTP 取不到数据（接口回 200 但正文为空），只能靠浏览器渲染后拦截
     * 页面自己发的请求，所以这里要配解释器与脚本，不是一条 HTTP 调用。
     */
    private boolean trendEnabled;

    /** 采集 cron；空清单表示只由接口手动触发。 */
    private List<String> trendSlots = new ArrayList<>();

    /** 采集脚本路径，相对仓库根。 */
    private String trendScript = "data/tools/douyin-trend/trend.py";

    /** 跑采集脚本的 Python；用 social-auto-upload 的虚拟环境（其中已装 patchright）。 */
    private String trendPython = "data/tools/social-auto-upload/.venv/Scripts/python.exe";

    /** 采集脚本超时；抓不到数据时宁可失败也不要挂着。 */
    private int trendTimeoutSeconds = 180;

    /** 页面滚动次数：每滚一次多拿一批热视频，次数越多越慢。 */
    private int trendScrolls = 6;

    /**
     * 只留不超过这么久（毫秒）的作品。热榜里混着几分钟的长片，
     * 拆解一条要好几分钟，第一版先只处理短视频。0 表示不过滤。
     */
    private long trendMaxDurationMs = 90_000L;

    /** 学习批次最多选几条；硬上限 10，允许模型一条不选。 */
    private int trendLearnBatchSize = 10;

    /** 学习原片独立体积上限，不复用参考素材与新闻正文的限制。 */
    private long trendLearnMaxBytes = 100L * 1024 * 1024;

    /** rea-video 可执行文件或脚本路径。 */
    private String trendLearnCommand = "rea-video";

    /** 单条视频拆解超时。 */
    private int trendLearnTimeoutSeconds = 600;

    /** 技法卡与横向汇总的本地目录。 */
    private Path trendLearnOutputDir = Path.of("docs/learned");

    /** 单条参考视频上限；超限在读取前或流式写入时拒绝。 */
    private long referenceMaxBytes = 50L * 1024 * 1024;

    /** 参考素材总容量上限；ACQUIRING 按单文件上限预留，避免并发突破。 */
    private long referenceMaxTotalBytes = 512L * 1024 * 1024;

    /** 单实例并发下载数；数据库租约仍然阻止同一素材重复领取。 */
    private int referenceMaxConcurrent = 2;

    private int referenceConnectTimeoutSeconds = 10;

    private int referenceReadTimeoutSeconds = 120;

    private int referenceMaxRedirects = 3;

    /** 下载租约时长；超时后其他 worker 可以接管。 */
    private int referenceLeaseSeconds = 180;
}
