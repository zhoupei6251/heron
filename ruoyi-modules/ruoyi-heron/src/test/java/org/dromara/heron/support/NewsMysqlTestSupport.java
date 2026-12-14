package org.dromara.heron.support;

import cn.hutool.crypto.digest.DigestUtil;
import org.dromara.common.json.utils.JsonUtils;
import org.dromara.heron.config.properties.HeronProductionProperties;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.domain.bo.*;
import org.dromara.heron.domain.vo.*;
import org.dromara.heron.api.*;
import org.dromara.heron.video.workbench.VideoWorkServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.context.ContextConfiguration;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.sql.SQLException;
import java.sql.Statement;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** 所有 DDL/DML 仅由父类已校验的 heron_it_* DataSource 执行。 */
@ContextConfiguration(classes = NewsMysqlTestConfiguration.class, inheritLocations = false)
public abstract class NewsMysqlTestSupport extends HeronMysqlTestSupport {
    protected static final long OWNER = 101L;
    protected static final long OTHER = 102L;
    @Autowired protected IVideoWorkService news;
    @Autowired protected VideoWorkServiceImpl maintenance;
    @Autowired protected IProductionExecutionService execution;
    @Autowired protected HeronProductionProperties properties;
    @Autowired protected MutableClock clock;
    @Autowired protected ConfigurableApplicationContext context;
    private static byte[] testMp4;

    @BeforeEach
    void newsSchema() throws Exception {
        resetSchema();
        clearProductionData();
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            for (String table : List.of("heron_news_publish_attempt", "heron_publish_inventory", "heron_auto_slot", "heron_video_version", "heron_news_work", "heron_news_candidate", "heron_news_source", "heron_production_context")) {
                statement.execute("DROP TABLE IF EXISTS " + table);
            }
            Path ddl = Path.of("../../script/sql/heron/002-news.sql");
            if (!Files.isRegularFile(ddl)) ddl = Path.of("script/sql/heron/002-news.sql");
            ScriptUtils.executeSqlScript(connection, new FileSystemResource(ddl));
            Path candidateSourceDdl = Path.of("../../script/sql/heron/043-candidate-source.sql");
            if (!Files.isRegularFile(candidateSourceDdl)) candidateSourceDdl = Path.of("script/sql/heron/043-candidate-source.sql");
            ScriptUtils.executeSqlScript(connection, new FileSystemResource(candidateSourceDdl));
            // 044还修改独立的数据源注册表；新闻事务夹具只镜像其候选列，不创建无关的注册表。
            statement.execute("ALTER TABLE heron_news_candidate ADD COLUMN source_key varchar(128) NULL AFTER source_kind");
            // 研究关联列与索引：直接用 Flyway 迁移目录里的 V46/V48，
            // 不再走 script/sql/heron/047 —— 那份手工脚本与 V46/V48 重复，
            // 两条活路径迟早漂移，schema 的唯一定义必须在 db/migration 下。
            ScriptUtils.executeSqlScript(connection, migrationDdl("V46__candidate_research_id.sql"));
            ScriptUtils.executeSqlScript(connection, migrationDdl("V48__news_candidate_research_index.sql"));
            // 002 之后的分批迁移（自动模式字段与槽位表）同样要在这个隔离库里建起来
            Path autoDdl = Path.of("../../script/sql/heron/006-news-auto.sql");
            if (!Files.isRegularFile(autoDdl)) autoDdl = Path.of("script/sql/heron/006-news-auto.sql");
            ScriptUtils.executeSqlScript(connection, new FileSystemResource(autoDdl));
            // 002 之后的新列（审稿结论）同样要建起来，否则实体多一个字段就整批 SQL 报未知列
            Path reviewDdl = Path.of("../../script/sql/heron/027-editorial-review.sql");
            if (!Files.isRegularFile(reviewDdl)) reviewDdl = Path.of("script/sql/heron/027-editorial-review.sql");
            ScriptUtils.executeSqlScript(connection, new FileSystemResource(reviewDdl));
            // 冻结上下文表：生产提交时写入，执行前校验
            Path contextDdl = Path.of("../../script/sql/heron/028-production-context.sql");
            if (!Files.isRegularFile(contextDdl)) contextDdl = Path.of("script/sql/heron/028-production-context.sql");
            ScriptUtils.executeSqlScript(connection, new FileSystemResource(contextDdl));
            ScriptUtils.executeSqlScript(connection, metricDdl());
            ScriptUtils.executeSqlScript(connection, migrationDdl("V47__news_publish_attempt.sql"));
            // 发布库存池：新版本入池、旧条目置 SUPERSEDED 都走这张表；基线脚本不含它。
            ScriptUtils.executeSqlScript(connection, migrationDdl("V20261127020000000__publish_inventory.sql"));
            // V49 给版本行加 quality_report / content_profile，给槽位表加 strategy_override；
            // 实体字段已存在而夹具不跑迁移会让整批 SQL 报未知列。
            ScriptUtils.executeSqlScript(connection, migrationDdl("V49__news_quality_and_content_profile.sql"));
            // 基线脚本停在 V61 之前：实体主键已统一改名 id（V61），隔离库在这里补齐同名重命名，
            // 与 heron_dev 当前库对齐；外键列（candidate_id / work_id / version_id 等）保留 xxx_id 不动。
            alignRenamedFixtureSchema(statement);
        }
        var factory = (DefaultListableBeanFactory) context.getBeanFactory();
        ProductionBizType.videoLanes().forEach(line -> factory.destroySingleton(line.pipelineBean()));
        properties.setDataRoot(Files.createTempDirectory("heron_it_news_"));
        properties.setWorkerEnabled(true);
        // Capability checks only; no executable is invoked by the production services in these tests.
        String java = Path.of(System.getProperty("java.home"), "bin",
            System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java").toString();
        properties.setNode(java);
        properties.setFfmpeg(java);
        properties.setFfprobe(java);
        properties.setPython(java);
        properties.setHyperframes(java);
        Path profiles = Path.of("../../data/profiles");
        properties.setNewsProfile(Files.isDirectory(profiles) ? profiles : Path.of("data/profiles"));
        properties.setNewsTemplate(Files.createTempDirectory("heron_it_template_"));
        grantNews(OWNER);
        grantNews(OTHER);
        loginAs(OWNER);
    }

    /**
     * 把夹具基线脚本里的旧业务主键重命名为 id（对齐 V61），并补齐基线之后才加入的身份列。
     * 只作用于 heron_it_ 隔离库；生产库由 Flyway 迁移负责，这里不碰。
     */
    private static void alignRenamedFixtureSchema(Statement statement) throws SQLException {
        record Rename(String table, String oldColumn) { }
        for (Rename rename : List.of(
            new Rename("heron_news_source", "source_id"),
            new Rename("heron_news_candidate", "candidate_id"),
            new Rename("heron_news_work", "work_id"),
            new Rename("heron_video_version", "version_id"),
            new Rename("heron_news_metric", "metric_id"),
            new Rename("heron_production_context", "context_id"),
            new Rename("heron_news_publish_attempt", "attempt_id"))) {
            statement.execute("ALTER TABLE " + rename.table() + " RENAME COLUMN " + rename.oldColumn() + " TO id");
        }
        statement.execute("ALTER TABLE heron_video_version ADD COLUMN cover_url varchar(2048) NULL COMMENT '原比例封面预览地址'");
        statement.execute("ALTER TABLE heron_video_version ADD COLUMN project_id bigint NULL COMMENT '所属视频项目'");
        statement.execute("ALTER TABLE heron_video_version ADD COLUMN context_id bigint NULL COMMENT '冻结上下文'");
        statement.execute("ALTER TABLE heron_production_context ADD COLUMN project_id bigint NULL COMMENT '所属视频项目'");
    }

    /** 表现表：002 里没有，选题器与归因都读它。 */
    private static FileSystemResource metricDdl() {
        Path ddl = Path.of("../../script/sql/heron/007-news-metric.sql");
        if (!Files.isRegularFile(ddl)) ddl = Path.of("script/sql/heron/007-news-metric.sql");
        return new FileSystemResource(ddl);
    }

    /**
     * Flyway 迁移目录里的脚本。schema 的唯一定义在 db/migration 下，
     * 手工迁移目录只保留 001~045 的历史，不再有第二份可执行的活路径。
     */
    private static FileSystemResource migrationDdl(String fileName) {
        for (String candidate : List.of(
            Path.of("..", "..", "ruoyi-admin", "src", "main", "resources", "db", "migration", fileName).toString(),
            Path.of("ruoyi-admin", "src", "main", "resources", "db", "migration", fileName).toString())) {
            Path path = Path.of(candidate);
            if (Files.isRegularFile(path)) {
                return new FileSystemResource(path);
            }
        }
        throw new IllegalStateException("找不到 Flyway 迁移脚本: " + fileName);
    }

    protected void grantNews(long actor) {
        grantPermissions(actor, "heron:newsCandidate:manual", "heron:newsCandidate:claim",
            "heron:newsCandidate:list", "heron:newsCandidate:query", "heron:newsWork:list",
            "heron:newsWork:query", "heron:newsWork:edit", "heron:newsWork:generate",
            "heron:newsWork:review", "heron:newsWork:reviewPreview", "heron:newsWork:download", "heron:newsWork:publish",
            "heron:newsSource:list", "heron:newsSource:query", "heron:newsSource:add",
            "heron:newsSource:edit", "heron:newsSource:remove", "heron:newsSource:fetch");
    }

    protected void allowProduction() {
        // 资产锁随模板目录走：根目录下建一套 default 模板，等价于部署侧跑过 template-lock.mjs。
        try {
            Path template = Files.createDirectories(properties.getNewsTemplate().resolve("default"));
            Files.writeString(template.resolve("LOCK.json"), JsonUtils.toJsonString(Map.of(
                "templateKey", "default", "templateVersion", "fixture-1",
                "fontSha256", "a".repeat(64), "voiceKey", "default", "voiceVersion", "fixture-1",
                "assetManifestSha256", "b".repeat(64))));
        } catch (IOException e) {
            throw new IllegalStateException("无法写入测试模板 LOCK.json", e);
        }
        for (var line : ProductionBizType.videoLanes()) {
            if (!context.containsBean(line.pipelineBean())) {
                context.getBeanFactory().registerSingleton(line.pipelineBean(), (IProductionPipeline) run -> {
                    throw new AssertionError("事务 fixture 不执行模型或流水线");
                });
            }
        }
    }

    protected NewsCandidateBo manual(String title, String summary) {
        NewsCandidateBo bo = new NewsCandidateBo();
        bo.setTitle(title);
        bo.setSummary(summary);
        return bo;
    }

    protected VideoWorkVo work() {
        return news.claim(news.addManual(manual("测试新闻" + UUID.randomUUID(), "来源事实与授权待人工核对")).getId());
    }

    protected Completed completed() throws Exception { return completed(work()); }

    protected Completed completed(VideoWorkVo work) throws Exception {
        allowProduction();
        ProductionReceiptVo receipt = news.generate(work.getId(), new VideoGenerateBo(UUID.randomUUID().toString(), work.getRevision()));
        ProductionRunVo run = execution.claim(ProductionBizType.news_explainer).orElseThrow();
        List<ProductionArtifactVo> files = fixtureFiles(run);
        String checks = checksJson();
        // 审稿记录现在是自动发布的必备条件，fixture 必须给一份干净的 PASS
        String review = JsonUtils.toJsonString(Map.of(
            "schemaVersion", "1.0", "result", "PASS",
            "issues", List.of(), "repairAttempts", 0,
            "promptVersion", "episode-review", "reviewedAt", "2026-11-12T00:00:00"));
        // 质量报告与内容属性都是「有就更好」：fixture 给一份，让落库路径也被走到。
        // 视觉闸（checkVisualPass）只认落盘的 screenshot.verdict=pass、frames>0、findings 为空，
        // 缺结论会在入库存环节被 fail closed；这里给一份干净的视觉结论。
        String qualityReport = JsonUtils.toJsonString(Map.of(
            "schemaVersion", "quality-review/1", "versionId", run.versionId(), "mode", "final",
            "reviewedAt", "2026-11-19T00:00:00", "promptVersion", "quality-review-v1",
            "modelId", "test-model", "criteria", List.of(), "summary", Map.of(), "notes", List.of(),
            "screenshot", Map.of("verdict", "pass", "frames", 1, "findings", List.of())));
        String contentProfile = JsonUtils.toJsonString(Map.of(
            "schemaVersion", "content-profile/1", "hookType", "数字反差",
            "opening", Map.of("shape", "data_first", "hasFact", true, "hasQuestion", false),
            "writtenAt", "2026-11-19T00:00:00"));
        String result = JsonUtils.toJsonString(Map.of(
            "script", JsonUtils.parseObject(scriptJson(), Object.class),
            "checks", JsonUtils.parseObject(checks, Object.class),
            "editorialReview", JsonUtils.parseObject(review, Object.class),
            "qualityReport", JsonUtils.parseObject(qualityReport, Object.class),
            "contentProfile", JsonUtils.parseObject(contentProfile, Object.class),
            "durationMs", 1000));
        org.junit.jupiter.api.Assertions.assertTrue(execution.succeed(run, new ProductionResultVo(files, result)));
        return new Completed(work.getId(), receipt.versionId(), files);
    }

    protected List<ProductionArtifactVo> fixtureFiles(ProductionRunVo run) throws Exception {
        Path directory = properties.getDataRoot().resolve("videos/" + run.bizId() + "/v" + run.versionId()
            + "/a" + run.attemptNo() + "-" + run.runToken());
        Files.createDirectories(directory);
        List<ProductionArtifactVo> files = new ArrayList<>();
        for (String kind : List.of("mp4", "contact_sheet", "script", "subtitles", "checks", "asset_manifest")) {
            String id = UUID.randomUUID().toString();
            String ext = kind.equals("mp4") ? "mp4" : kind.equals("contact_sheet") ? "png" : kind.equals("subtitles") ? "srt" : "json";
            Path file = directory.resolve(id + "." + ext);
            if (kind.equals("mp4")) Files.write(file, realTestMp4());
            else if (kind.equals("contact_sheet")) {
                BufferedImage image = new BufferedImage(16, 16, BufferedImage.TYPE_INT_RGB);
                // TYPE_INT_RGB 丢弃 alpha 字节，单像素只能带 24 位；按 4 位步长铺满 64 位版本号，指纹才不会撞车
                for (int column = 0; column < 16; column++) {
                    image.setRGB(column, 0, (int) ((run.versionId() >>> (4 * column)) & 0xFF) * 0x010101);
                }
                ImageIO.write(image, "png", file.toFile());
            } else Files.writeString(file, kind.equals("checks") ? checksJson() : kind.equals("script") ? scriptJson()
                : kind.equals("subtitles") ? "1\n00:00:00,000 --> 00:00:01,000\n测试\n" : "{}");
            files.add(new ProductionArtifactVo(id, kind, properties.getDataRoot().relativize(file).toString().replace('\\', '/'),
                Files.size(file), DigestUtil.sha256Hex(file.toFile()), kind.equals("mp4") ? "video/mp4"
                : kind.equals("contact_sheet") ? "image/png" : kind.equals("subtitles") ? "application/x-subrip" : "application/json"));
        }
        return files;
    }

    /** 事务 fixture 用的合规稿件：出处三字段是假值，只证明契约闸在完整链路上生效。 */
    protected static String scriptJson() {
        return """
            {"title":"测试新闻","closing":"结尾一句话","source_name":"测试来源",\
            "source_url":"https://feed.example.test/news/1","fetched_at":"2026-11-02T10:00:00Z","body_sha256":"%s",\
            "scenes":[{"lead":"领句一","body":"正文一","duration_s":10},\
            {"lead":"领句二","body":"正文二","duration_s":10},\
            {"lead":"领句三","body":"正文三","duration_s":10}]}""".formatted("a".repeat(64));
    }

    protected static String checksJson() {
        return JsonUtils.toJsonString(List.of("schema", "evidence", "audio", "audio_mix", "subtitles", "render",
                "decode", "visual", "aigc_metadata", "aigc_visible", "assets").stream()
            .map(gate -> Map.of("gate", gate, "inputLocator", "fixture", "passed", true,
                "reason", "仅事务测试，非真实生产验收", "measured", Map.of())).toList());
    }

    private static synchronized byte[] realTestMp4() throws Exception {
        if (testMp4 == null) {
            Path directory = Files.createTempDirectory("heron_it_news_media_");
            Path output = directory.resolve("fixture.mp4");
            Path log = directory.resolve("ffmpeg.log");
            // A real, locally generated MP4 fixture, never advertised as news pipeline output.
            Process process = new ProcessBuilder("ffmpeg", "-nostdin", "-v", "error", "-f", "lavfi", "-i",
                "color=c=black:s=16x16:r=1", "-t", "1", "-c:v", "mpeg4", "-y", output.toString())
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
            if (!process.waitFor(30, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw new IllegalStateException("测试 MP4 fixture 生成超时");
            }
            if (process.exitValue() != 0) throw new IllegalStateException("测试需要 PATH 中的 ffmpeg");
            testMp4 = Files.readAllBytes(output);
        }
        return testMp4.clone();
    }

    protected record Completed(long workId, long versionId, List<ProductionArtifactVo> files) {
        public ProductionArtifactVo file(String kind) { return files.stream().filter(f -> f.kind().equals(kind)).findFirst().orElseThrow(); }
        public VideoReviewBo approve() { return new VideoReviewBo("approved", file("contact_sheet").sha256(), file("mp4").sha256(), null); }
    }
}
