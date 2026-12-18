package org.dromara.heron.article.pipeline;
import cn.hutool.crypto.digest.DigestUtil;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.dromara.heron.api.contract.NewsArticleBody;
import org.dromara.heron.article.image.ArticleImageSources;
import org.dromara.heron.article.quality.ArticleFormatProfile;
import org.dromara.heron.article.workbench.ArticleArtifactService;
import org.dromara.heron.config.properties.ArticleClaimProperties;
import org.dromara.heron.config.properties.ArticlePipelineProperties;
import org.dromara.heron.domain.AccountProfileSnapshot;
import org.dromara.heron.domain.HeronArticleArtifact;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.vo.ProductionResultVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.intake.profile.AccountProfileService;
import org.dromara.heron.intake.research.ArticleResearchPackage;
import org.dromara.heron.intake.research.SourceType;
import org.dromara.heron.intake.source.ArticleResearchBodyFetcher;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;

/**
 * 阶段执行的共享支撑：产物读取、身份与格式冻结校验、缓存键与输出壳。
 */
@Slf4j(topic = "org.dromara.heron.article.pipeline.ArticleStageService")
abstract class ArticleStageSupport {

    static final JsonMapper JSON = JsonMapper.builder().build();

    final ArticleAutoContent content;
    final ArticleArtifactService artifacts;
    final AccountProfileService accountProfiles;
    final ArticlePipelineProperties pipelinePolicy;
    final ArticleClaimProperties claimPolicy;

    ArticleStageSupport(ArticleAutoContent content, ArticleArtifactService artifacts,
                        AccountProfileService accountProfiles, ArticlePipelineProperties pipelinePolicy,
                        ArticleClaimProperties claimPolicy) {
        this.content=content; this.artifacts=artifacts; this.accountProfiles=accountProfiles;
        this.pipelinePolicy=pipelinePolicy; this.claimPolicy=claimPolicy;
    }

    NewsArticleBody body(JsonNode input, long sourceArtifactId) {
        if (sourceArtifactId <= 0) {
            throw new HeronBusinessException(409, "article_research_missing", "缺少取证产物");
        }
        String html = new String(artifacts.read(sourceArtifactId), StandardCharsets.UTF_8);
        LocalDateTime fetchedAt = LocalDateTime.now(ZoneOffset.UTC);
        String frozen = input.path("fetchedAt").asString("");
        if (!frozen.isBlank()) {
            try {
                fetchedAt = LocalDateTime.parse(frozen);
            } catch (RuntimeException ignored) {
                // 历史 Run 没有可解析的取证时间时按当前时间继续，正文 SHA 仍是唯一事实边界。
            }
        }
        return new NewsArticleBody(input.path("sourceUrl").asString(), fetchedAt, html,
            input.path("sourceSha256").asString());
    }

    /** 新闻读 HTML 正文；非新闻读冻结语料或把研究包渲染成与 {@link ArticleEvidenceText} 一致的写作证据。 */
    NewsArticleBody evidenceBody(JsonNode input, long sourceArtifactId) {
        if (sourceArtifactId <= 0) {
            throw new HeronBusinessException(409, "article_research_missing", "缺少取证产物");
        }
        String sourceType = SourceType.normalize(input.path("sourceType").asString(SourceType.NEWS));
        if (SourceType.isNews(sourceType)) {
            return body(input, sourceArtifactId);
        }
        ArticleSourceCorpus corpus = frozenCorpus(input);
        if (corpus != null) {
            return corpus.primary();
        }
        try {
            String json = new String(artifacts.read(sourceArtifactId), StandardCharsets.UTF_8);
            ArticleResearchPackage pkg = JSON.readValue(json, ArticleResearchPackage.class);
            return ArticleEvidenceText.render(pkg).body(parsedFetchedAt(input));
        } catch (HeronBusinessException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new HeronBusinessException(422, "article_evidence_render", "非新闻取证产物无法渲染为写作证据", e);
        }
    }

    private static LocalDateTime parsedFetchedAt(JsonNode input) {
        String frozen = input.path("fetchedAt").asString("");
        if (!frozen.isBlank()) {
            try {
                return LocalDateTime.parse(frozen);
            } catch (RuntimeException ignored) {
                // 历史 Run 没有可解析的取证时间时按当前时间继续。
            }
        }
        return LocalDateTime.now(ZoneOffset.UTC);
    }

    /**
     * 写作语料：有冻结语料读语料（可能含补充来源），没有则从主来源正文抽取。
     * 旧 Run 没有 corpusArtifactId 时行为与历史单来源完全一致。
     */
    String corpusText(JsonNode input, NewsArticleBody body) {
        ArticleSourceCorpus corpus = frozenCorpus(input);
        return corpus == null
            ? content.source(body, ArticleResearchBodyFetcher.bodySelector(body.html(), input.path("selector").asString("")))
            : corpus.text();
    }

    ArticleSourceCorpus frozenCorpus(JsonNode input) {
        long corpusArtifactId = input.path("corpusArtifactId").asLong(0);
        if (corpusArtifactId <= 0) return null;
        String json = new String(artifacts.read(corpusArtifactId), StandardCharsets.UTF_8);
        return ArticleSourceCorpus.read(json);
    }

    /** 读取冻结研究简报；旧 Run 没有简报时返回空串，计划阶段按单来源语料继续。 */
    String researchBrief(JsonNode input) {
        long artifactId = input.path("researchBriefArtifactId").asLong(0);
        if (artifactId <= 0) return "";
        String json = new String(artifacts.read(artifactId), StandardCharsets.UTF_8);
        return org.dromara.heron.intake.research.ArticleResearchBrief
            .read(json, Math.max(1, input.path("sourceCount").asInt(1))).promptText();
    }

    /** 缓存整个阶段输出，含归属于本 Run 和上游的产物 ID，不能只按内容哈希跨 Run 复用。 */
    static String cacheInputHash(ProductionRunVo run, JsonNode input) {
        return sha("run-lineage/1|" + run.taskId() + "|" + input.toString());
    }

    /** 旧视觉输出漏传画像；用冻结 PLAN 补齐，不读取 ACTIVE。 */
    AccountProfileSnapshot frozenProfile(String account, JsonNode input, JsonNode plan) {
        String version = text(input, "accountProfileVersion");
        String expected = text(input, "accountProfileHash");
        if (version.isBlank()) version = text(plan, "account_profile_version");
        if (expected.isBlank()) expected = text(plan, "account_profile_hash");
        AccountProfileSnapshot snapshot = profile(account, version);
        if (!expected.isBlank() && (snapshot == null || !expected.equals(snapshot.contentHash()))) {
            throw new HeronBusinessException(409, "article_profile_drift",
                "账号画像与 Run 冻结指纹不一致：" + account + "@" + version);
        }
        return snapshot;
    }

    AccountProfileSnapshot profile(String account, String version) {
        if (account == null || account.isBlank()) return null;
        if (version != null && version.isBlank()) {
            // 策划阶段没有冻结画像时，后续阶段也不能临时读取 ACTIVE 版本。
            return null;
        }
        AccountProfileSnapshot snapshot = version == null
            ? accountProfiles.resolveActive(account) : accountProfiles.resolve(account, version);
        if (snapshot == null && version != null) {
            throw new HeronBusinessException(409, "article_profile_missing",
                "冻结账号画像不存在，不能按当前画像重写：" + account + "@" + version);
        }
        return snapshot;
    }

    /**
     * 按 Run 冻结的格式档案执行；哈希对不上说明代码里的档案被改过而 Run 仍指向旧版本，
     * 这时必须停，不能悄悄按新档案重写同一篇稿子。
     */
    static ArticleFormatProfile format(JsonNode input) {
        ArticleFormatProfile format = ArticleFormatProfile.resolve(input.path("formatProfile").asString(""));
        String expected = input.path("formatProfileHash").asString("");
        if (!expected.isBlank() && !expected.equals(format.contentHash())) {
            throw new HeronBusinessException(409, "article_format_drift",
                "文章格式档案与 Run 冻结版本不一致：" + format.id());
        }
        return format;
    }

    void requireNews(JsonNode input) {
        String sourceType = SourceType.normalize(input.path("sourceType").asString(SourceType.NEWS));
        if (!SourceType.isNews(sourceType)) {
            throw new HeronBusinessException(409, "article_source_unsupported:" + sourceType,
                "该来源类型的正文写作证据闸尚未落地: " + sourceType);
        }
    }

    JsonNode readArtifactJson(long artifactId, String label) {
        if (artifactId <= 0) throw new HeronBusinessException(409, "article_artifact_missing", "缺少" + label + "产物");
        try {
            return JSON.readTree(new String(artifacts.read(artifactId), StandardCharsets.UTF_8));
        } catch (RuntimeException e) {
            throw new HeronBusinessException(422, "article_artifact_invalid", label + "产物不可读", e);
        }
    }

    /**
     * 复用冻结产物前的强制校验：归属项目、产物类型、可读字节 SHA 与声明摘要逐项一致。
     *
     * @param expectedSha 调用方声明的 SHA-256；空表示只核对产物自身登记摘要与字节
     */
    HeronArticleArtifact verifyArtifact(long projectId, long artifactId, String kind, String expectedSha) {
        if (artifactId <= 0) {
            throw new HeronBusinessException(409, "article_resume_missing", "复用产物缺少 ID：" + kind);
        }
        HeronArticleArtifact artifact = artifacts.get(artifactId);
        if (!Long.valueOf(projectId).equals(artifact.getProjectId()) || !kind.equals(artifact.getKind())
            || !"AVAILABLE".equals(artifact.getStatus())) {
            throw new HeronBusinessException(409, "article_resume_mismatch",
                "复用产物归属或类型不符：" + kind + "#" + artifactId);
        }
        String actual;
        try {
            actual = DigestUtil.sha256Hex(artifacts.read(artifactId));
        } catch (RuntimeException e) {
            throw new HeronBusinessException(409, "article_resume_mismatch",
                "复用产物无法读取：" + kind + "#" + artifactId, e);
        }
        if (!actual.equals(artifact.getSha256())
            || (expectedSha != null && !expectedSha.isBlank() && !actual.equals(expectedSha))) {
            throw new HeronBusinessException(409, "article_resume_mismatch",
                "复用产物 SHA-256 不匹配：" + kind + "#" + artifactId);
        }
        return artifact;
    }

    static String offersJson(Map<Integer, List<ArticleImageSources.Candidate>> offers) {
        ObjectNode root = JSON.createObjectNode();
        ObjectNode rows = root.putObject("offers");
        offers.forEach((paragraph, candidates) -> {
            ArrayNode array = rows.putArray(Integer.toString(paragraph));
            for (ArticleImageSources.Candidate candidate : candidates) {
                array.addObject().put("provider", candidate.provider()).put("id", candidate.id())
                    .put("title", candidate.title()).put("creator", candidate.creator())
                    .put("license", candidate.license())
                    .put("sourcePage", candidate.sourcePage() == null ? "" : candidate.sourcePage().toString());
            }
        });
        return root.toString();
    }

    static Map<Integer, List<ArticleImageSources.Candidate>> readOffers(JsonNode node) {
        Map<Integer, List<ArticleImageSources.Candidate>> offers = new LinkedHashMap<>();
        JsonNode rows = node.path("offers");
        if (!rows.isObject()) return offers;
        rows.properties().forEach(entry -> {
            List<ArticleImageSources.Candidate> candidates = new java.util.ArrayList<>();
            for (JsonNode item : entry.getValue()) {
                candidates.add(new ArticleImageSources.Candidate(item.path("provider").asString(""),
                    item.path("id").asString(""), item.path("title").asString(""),
                    item.path("creator").asString(""), item.path("license").asString(""),
                    uri(item.path("sourcePage").asString(""))));
            }
            int paragraph;
            try {
                paragraph = Integer.parseInt(entry.getKey());
            } catch (NumberFormatException e) {
                return;
            }
            offers.put(paragraph, List.copyOf(candidates));
        });
        return offers;
    }

    static URI uri(String value) {
        try {
            return value == null || value.isBlank() ? null : URI.create(value);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    String configHash(String stage, String... parts) {
        StringBuilder builder = new StringBuilder(pipelinePolicy == null
            ? "article-stage-cache" : value(pipelinePolicy.getStageCacheSchemaVersion()))
            .append('|').append(stage)
            .append("|graph=").append(pipelinePolicy == null ? "" : pipelinePolicy.getGraphVersion());
        for (String part : parts) {
            builder.append('|').append(value(part));
        }
        return sha(builder.toString());
    }

    String claimPolicyFingerprint() {
        if (claimPolicy == null) return "default";
        return claimPolicy.getMinBodyChars() + "-" + claimPolicy.getMaxBodyChars() + ":"
            + claimPolicy.getMinTitleChars() + "-" + claimPolicy.getMaxTitleChars() + ":"
            + claimPolicy.getMinSourceChars() + ":" + claimPolicy.getMaxModelSourceChars();
    }

    static ObjectNode base(JsonNode input) {
        ObjectNode out = JSON.createObjectNode();
        for (String field : List.of("title", "sourceType", "sourceUrl", "sourceSha256", "sourceArtifactId",
            "fetchedAt", "selector", "sourceId", "accountId", "ownerId", "provider", "knowledgeProvider", "intent",
            "formatProfile", "formatProfileVersion", "formatProfileHash", "accountProfileVersion", "accountProfileHash",
            "corpusArtifactId", "corpusSha256", "sourceCount", "publisherCount",
            "researchBriefArtifactId", "researchBriefSha256", "confirmedFactCount", "conflictCount")) {
            JsonNode value = input.path(field);
            if (value.isNumber()) out.set(field, value);
            else out.put(field, value.asString(""));
        }
        if (input.has("researchRef")) out.set("researchRef", input.path("researchRef"));
        if (input.has("previousVersionId")) {
            out.set("previousVersionId", input.path("previousVersionId"));
            out.set("reworkActorId", input.path("reworkActorId"));
        }
        return out;
    }

    static ProductionResultVo result(ObjectNode out) {
        String json = out.toString();
        return new ProductionResultVo(List.of(), json, json);
    }

    static ProductionResultVo result(String json) {
        return new ProductionResultVo(List.of(), json, json);
    }

    static JsonNode readObject(String json, String message) {
        if (json == null || json.isBlank()) throw new HeronBusinessException(409, "article_input_missing", message);
        try {
            JsonNode node = JSON.readTree(json);
            if (!node.isObject()) throw new HeronBusinessException(422, "article_input_invalid", message);
            return node;
        } catch (HeronBusinessException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new HeronBusinessException(422, "article_input_invalid", message, e);
        }
    }

    /**
     * RunTaskService 把直接上游按 nodeKey 包成 {@code {"research.fetch":"..."}}；
     * 图文节点只消费一个上游，剥到真正的阶段输出，避免把包装层当业务字段。
     */
    static JsonNode unwrap(JsonNode input) {
        JsonNode current = input;
        for (int depth = 0; depth < 3 && current.isObject(); depth++) {
            String nested = null;
            int fields = 0;
            for (var entry : current.properties()) {
                fields++;
                if (entry.getValue().isString() && entry.getKey().contains(".")) nested = entry.getValue().asString();
            }
            if (fields != 1 || nested == null) return current;
            try {
                JsonNode parsed = JSON.readTree(nested);
                if (!parsed.isObject()) return current;
                current = parsed;
            } catch (RuntimeException e) {
                return current;
            }
        }
        return current;
    }

    static String text(JsonNode input, String field) {
        return Objects.toString(input.path(field).asString(""), "").strip();
    }

    static String value(String value) {
        return value == null ? "" : value;
    }

    static String sha(String value) {
        return DigestUtil.sha256Hex(value.getBytes(StandardCharsets.UTF_8));
    }

    static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    /** 日志与摘要里只显示 SHA 前 12 位，完整值留在产物与检查点。 */
    static String shortened(String sha) {
        return sha == null || sha.length() <= 12 ? (sha == null ? "" : sha) : sha.substring(0, 12);
    }

    static String clipped(String value, int max) {
        if (value == null) return "";
        return value.length() <= max ? value : value.substring(0, max);
    }
}

