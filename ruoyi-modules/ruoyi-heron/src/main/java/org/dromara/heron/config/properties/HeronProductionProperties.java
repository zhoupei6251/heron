package org.dromara.heron.config.properties;

import org.dromara.heron.config.properties.HeronProductionProperties;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.file.Path;

/**
 * 生产执行的文件与工具边界，默认不启动后台执行。
 */
@Data
@ConfigurationProperties(prefix = "heron.production")
public class HeronProductionProperties {

    private Path dataRoot = Path.of("data");

    private long newsMaxBytes = 200L * 1024 * 1024;

    private boolean workerEnabled;

    /**
     * M2 DAG 调度开关：开启后 vibe_video / article_line 由 DagRunWorker 接管，旧 Runner 跳过该队列。
     *
     * <p>未显式配置（null）时跟随 {@link #workerEnabled}；显式 {@code true/false} 优先。
     * 避免 worker 已开、dag 缺省 false 时 DAG 队列半开空转。
     */
    private Boolean dagEnabled;

    /** @return DAG 开关：显式配置取显式值，未配置跟随 worker-enabled。 */
    public boolean isDagEnabled() {
        return dagEnabled != null ? dagEnabled : workerEnabled;
    }

    /** 统一创意产线准入开关。只影响新任务，历史任务按各自冻结的调度类型执行。 */
    private boolean creativeEngineEnabled;

    /** 文章新闻路径开关；关闭后只允许数据看板模板，文章模板与文章分支一律拒绝。 */
    private boolean articleEnabled = true;

    private int cleanupRetentionDays = 15;

    private String python = "python3";

    private String node = "node";

    private String ffmpeg = "ffmpeg";

    private String ffprobe = "ffprobe";

    private String hyperframes;

    /** edge-tts 语速，形如 +12%；资讯口播默认略快，同样的稿子能省下约一成时长。 */
    private String voiceRate = "+12%";

    /**
     * 创意产线音轨方式：{@code auto}（默认，叙事模型按题材选讲解或纯配乐）、{@code voiceover} 全线锁讲解、
     * {@code music} 全线锁纯配乐。
     *
     * <p>制作单 {@code expressionHints.narrationMode} 人工指定优先；选到讲解时必须先配好配音音色，
     * 没有音色会在导演阶段直接拒，不会静默退回无旁白。
     */
    private String creativeNarrationMode = "auto";

    /** 知识解释线允许与原文连续相同的最大字数；超过即判照抄，CC BY 4.0 要求「有修改」。 */
    private int knowledgeVerbatimMaxChars = 20;

    /** 知识包根目录；留空时取 data-root 下的 knowledge/。 */
    private Path knowledgeRoot;

    /** 知识包实际目录：部署默认 data/knowledge，测试可指向独立卷而不动产物目录。 */
    public Path knowledgeDir() {
        return knowledgeRoot != null ? knowledgeRoot : dataRoot.resolve("knowledge");
    }

    /** Windows 开发机上 Linux 监护脚本跑不起来，只能显式关掉；关掉就没有 rlimit 三项，不做平台自动探测。 */
    private boolean guardEnabled = true;

    private Path newsTemplate;

    /** 导演系统 VisualDesignProfile 根目录；默认 data/profiles。模板拆除后字幕/封面尺寸真源从这里取。 */
    private Path newsProfile = Path.of("data", "profiles");

    /** 指向基座 sys_oss_config 的 config_key；留空即本地产物盘模式，测试与未接对象存储的部署行为不变。 */
    private String ossConfigKey;
}
