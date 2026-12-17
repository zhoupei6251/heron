package org.dromara.heron.article.pipeline;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.dromara.heron.api.contract.ToutiaoArticleContract;
import org.dromara.heron.article.claim.NumericTokens;
import org.dromara.heron.article.image.ArticleImageSources;
import org.dromara.heron.article.image.IllustrationSource;
import org.dromara.heron.kernel.illustration.IllustrationBrief;
import org.dromara.heron.article.quality.ArticleFormatProfile;
import org.dromara.heron.article.quality.ArticleQualityGate;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.kernel.artifact.ImageInspector;
import tools.jackson.databind.JsonNode;
import org.dromara.heron.article.pipeline.ArticleAutoContent.DraftResult;
import org.dromara.heron.article.pipeline.ArticleAutoContent.NumberGateException;
import static org.dromara.heron.article.pipeline.ArticleAuditor.label;
import static org.dromara.heron.article.pipeline.ArticleAutoContent.MIN_OFFERS;
import static org.dromara.heron.article.pipeline.ArticleAutoContent.OFFER_LIMIT;
import static org.dromara.heron.article.pipeline.ArticleModelCall.JSON;
import static org.dromara.heron.article.pipeline.ArticleModelCall.denied;
import static org.dromara.heron.article.pipeline.ArticleRepairer.cardIndex;
import lombok.extern.slf4j.Slf4j;

/**
 * 配图阶段：按 image_query 检索候选、选图核验与正文/封面装配。
 *
 * <p>检索只累积去重候选，下载与授权核验留到选图时按需进行；图源瞬断保留可重试语义，
 * 不把上游故障伪装成“这一段没有可用的图”。</p>
 */
@Slf4j(topic = "org.dromara.heron.article.pipeline.ArticleAutoContent")
final class ArticleVisuals {

    private final ArticleImageSources images;
    /** 生成链与检索链平行；未装配或生成失败时 concept 段降级检索链。 */
    private final IllustrationSource illustrations;

    ArticleVisuals(ArticleImageSources images) {
        this(images, null);
    }

    ArticleVisuals(ArticleImageSources images, IllustrationSource illustrations) {
        this.images = images;
        this.illustrations = illustrations;
    }

    static String defaultCaption(JsonNode plan, int card) {
        for (var intent : plan.path("image_intents")) {
            if (intent.path("section").asInt(0) != card) continue;
            String caption = intent.path("caption_hint").asString("").strip()
                .replaceFirst("^资料图[：:]\\s*", "");
            if (!caption.isBlank()) return caption.length() > 40 ? caption.substring(0, 40) : caption;
        }
        return "现场示意图";
    }

    static String cleanText(String value) {
        return ArticleQualityGate.normalize(value).replaceAll("\\s+([。！？；，、：])", "$1");
    }

    Map<Integer, List<ArticleImageSources.Candidate>> buildOffers(JsonNode draft, String provider) {
        return buildOffers(draft, provider, null);
    }

    /**
     * 按段落用途检索候选：历史、科学类段落走知识链，其余走通用链。
     *
     * @param provider          运行输入冻结的通用链
     * @param knowledgeProvider 知识链；空时全部段落都用通用链
     */
    Map<Integer, List<ArticleImageSources.Candidate>> buildOffers(JsonNode draft, String provider,
                                                                  String knowledgeProvider) {
        return buildOffers(draft, provider, knowledgeProvider, false);
    }

    /** 按段落用途检索候选；{@code knowledgeDefault} 为真时整篇默认走知识链，段落显式 image_role 覆盖。 */
    Map<Integer, List<ArticleImageSources.Candidate>> buildOffers(JsonNode draft, String provider,
                                                                  String knowledgeProvider, boolean knowledgeDefault) {
        var offers = new LinkedHashMap<Integer, List<ArticleImageSources.Candidate>>();
        var paragraphs = draft.path("paragraphs");
        int conceptParagraphs = 0;
        for (int i = 0; i < paragraphs.size(); i++) {
            JsonNode part = paragraphs.get(i);
            if (imageQuery(part) != null && "concept".equals(imageRole(part))) conceptParagraphs++;
        }
        IllustrationSource.ArticleBudget illustrationBudget = illustrations == null || conceptParagraphs == 0
            ? null : illustrations.openBudget(conceptParagraphs);
        for (int i = 0; i < paragraphs.size(); i++) {
            JsonNode part = paragraphs.get(i);
            String query = imageQuery(part);
            if (query == null) continue;
            int paragraph = i + 1;
            String role = imageRole(part);
            boolean explicitRole = part.path("image_role").isTextual() && !part.path("image_role").asString("").isBlank();
            if ("concept".equals(role)
                && tryGeneratedOffer(part, paragraph, role, query, offers, illustrationBudget)) {
                continue;
            }
            var providers = imageProviders(
                providerFor(provider, knowledgeProvider, role, knowledgeDefault && !explicitRole));
            var queries = new ArrayList<String>();
            queries.add(query);
            queries.addAll(fallbackQueries(query));
            var found = new ArrayList<ArticleImageSources.Candidate>();
            HeronBusinessException upstreamFailure = null;
            for (String candidateQuery : queries) {
                if (found.size() >= MIN_OFFERS) break;
                for (int p = 0; p < providers.size(); p++) {
                    String candidateProvider = providers.get(p);
                    try {
                        // 不在 visual 阶段逐张下载：图源会按请求数限流（429）。
                        // 只把候选累积去重，下载与授权核验留到 audit 选图时按需进行。
                        var results = images.search(candidateProvider, candidateQuery);
                        boolean next = p + 1 < providers.size();
                        if (results.isEmpty()) {
                            if (next) log.info("图文图源回退 paragraph={} query={} role={} from={} to={} reason=empty",
                                paragraph, candidateQuery, role, candidateProvider, providers.get(p + 1));
                            continue;
                        }
                        for (ArticleImageSources.Candidate candidate : results) {
                            boolean duplicate = found.stream().anyMatch(item ->
                                item.provider().equals(candidate.provider()) && item.id().equals(candidate.id()));
                            if (!duplicate) found.add(candidate);
                            if (found.size() >= OFFER_LIMIT) break;
                        }
                        break;
                    } catch (HeronBusinessException e) {
                        // 图源搜索偶发 504/连接失败时继续尝试下一图源；授权、参数等确定性错误直接上抛。
                        if (!"article_image_upstream".equals(e.getCode())) throw e;
                        upstreamFailure = e;
                        boolean next = p + 1 < providers.size();
                        log.warn("图文图源回退 paragraph={} query={} role={} from={} to={} reason=upstream error={}",
                            paragraph, candidateQuery, role, candidateProvider, next ? providers.get(p + 1) : "<none>",
                            e.getMessage());
                    }
                }
                if (found.size() < MIN_OFFERS) {
                    log.info("图文配图候选不足，继续兜底 paragraph={} query={} role={} candidates={}",
                        paragraph, candidateQuery, role, found.size());
                }
            }
            if (found.isEmpty()) {
                if (upstreamFailure != null) throw upstreamFailure;
                throw denied("article_auto_image_missing", "配图闸：第 " + paragraph + " 段的图库检索词「" + query
                    + "」没有候选图，换成更通用、可拍摄的英文具体名词（如 charging station、smartphone、office），不要品牌名和抽象词");
            }
            var relevant = relevantCandidates(part.path("text").asString(""), found);
            if (relevant.isEmpty()) {
                log.info("图文配图无实体相关候选，保留通用示意图 paragraph={} query={} candidates={}",
                    paragraph, query, found.size());
            } else if (relevant.size() < found.size()) {
                log.info("图文配图剔除无关候选 paragraph={} kept={} dropped={}",
                    paragraph, relevant.size(), found.size() - relevant.size());
                found = new ArrayList<>(relevant);
            }
            offers.put(paragraph, found.stream().limit(OFFER_LIMIT).toList());
        }
        return offers;
    }

    /**
     * 尝试生成插画候选：只在 concept 段调用；任何失败都记 WARN 并返回 false，由调用方降级检索链。
     *
     * @return 已写入生成候选返回 true；失败返回 false
     */
    private boolean tryGeneratedOffer(JsonNode part, int paragraph, String role, String query,
                                      Map<Integer, List<ArticleImageSources.Candidate>> offers,
                                      IllustrationSource.ArticleBudget budget) {
        if (illustrations == null) {
            log.warn("图文配图 concept 生成链不可用，降级检索链 paragraph={} query={} role={} reason=未装配插画源",
                paragraph, query, role);
            return false;
        }
        IllustrationBrief brief = illustrationBrief(part);
        if (brief == null) {
            log.warn("图文配图 concept 段缺少冻结的 illustration_brief，降级检索链 paragraph={} query={} role={}",
                paragraph, query, role);
            return false;
        }
        try {
            var generated = illustrations.generate(brief, "第 " + paragraph + " 段", budget);
            offers.put(paragraph, List.of(illustrations.candidate(generated)));
            log.info("图文配图 concept 生成完成 paragraph={} provider={} id={} model={} seed={}",
                paragraph, IllustrationSource.PROVIDER, generated.id(), generated.provenance().modelId(),
                generated.provenance().seed());
            return true;
        } catch (RuntimeException e) {
            String reason = e instanceof HeronBusinessException business
                ? business.getCode() + ": " + business.getMessage() : e.getMessage();
            log.warn("图文配图 concept 生成失败，降级检索链 paragraph={} query={} role={} reason={}",
                paragraph, query, role, reason);
            return false;
        }
    }

    /**
     * 解析图源链；单值仍按只含一项的链处理，未知项直接拒绝。
     *
     * <p>链里每一项必须是已登记图源；是否配了 Key 由 {@code ArticleImageSources} 在启动时校验。
     */
    static List<String> imageProviders(String provider) {
        var chain = new LinkedHashSet<String>();
        for (String item : (provider == null ? "" : provider).split(",")) {
            String value = item.strip().toLowerCase(Locale.ROOT);
            if (value.isEmpty()) continue;
            if (!KNOWN_PROVIDERS.contains(value)) {
                throw new HeronBusinessException(400, "article_image_input",
                    "未登记的图源：" + value + "；可用图源=" + KNOWN_PROVIDERS);
            }
            chain.add(value);
        }
        if (chain.isEmpty()) throw new HeronBusinessException(400, "article_image_input", "图源链不能为空");
        return List.copyOf(chain);
    }

    /** 已登记的图源键；与 {@code ImageSourceProvider} 实现一一对应。 */
    static final Set<String> KNOWN_PROVIDERS = Set.of("pixabay", "commons", "openverse", "pexels");

    /** 段落用途：决定这一段先走哪条图源链。缺失或未知按 {@code scene}。 */
    static String imageRole(JsonNode paragraph) {
        String role = paragraph.path("image_role").asString("").strip().toLowerCase(Locale.ROOT);
        return switch (role) {
            case "history", "science", "concept" -> role;
            default -> "scene";
        };
    }

    /**
     * 按用途选图源链：知识类段落（历史、科学）走知识链，其余走通用链。
     *
     * @param provider          运行输入里冻结的通用链
     * @param knowledgeProvider 知识链；空时退回通用链
     * @param role              {@link #imageRole}
     */
    static String providerFor(String provider, String knowledgeProvider, String role) {
        return providerFor(provider, knowledgeProvider, role, false);
    }

    /**
     * 按用途选图源链：知识类段落（历史、科学）走知识链；整篇默认知识链时，未显式写 {@code scene}
     * 的段落也走知识链。
     */
    static String providerFor(String provider, String knowledgeProvider, String role, boolean knowledgeDefault) {
        boolean useKnowledge = "history".equals(role) || "science".equals(role)
            || (knowledgeDefault && "scene".equals(role));
        if (!useKnowledge) return provider;
        String knowledge = knowledgeProvider == null ? "" : knowledgeProvider.strip();
        return knowledge.isEmpty() ? provider : knowledge;
    }

    /** 实体词：含字母的英文专名、型号与带单位的数字（如 RTX、Spark、M016EB、100W）。纯数字不算实体。 */
    static final Pattern ENTITY = Pattern.compile("[A-Za-z0-9][A-Za-z0-9.\\-]{2,}");
    /** 图库标题里高频的通用词，命中它们不代表候选图讲的是这一段的主体。 */
    static final Set<String> ENTITY_STOPWORDS = Set.of(
        "file", "jpg", "jpeg", "png", "the", "and", "for", "with", "from", "top", "open", "photo", "image",
        "picture", "view", "zoom", "zoomed", "installed", "new", "old");

    /**
     * 候选图标题必须提到本段的实体词才算相关；一个都不沾的候选容易变成“同类但不是这个产品”的图。
     * 段落没有实体词、或没有任何候选命中时返回空列表，由调用方保留全部候选。
     */
    static List<ArticleImageSources.Candidate> relevantCandidates(String paragraphText,
                                                                   List<ArticleImageSources.Candidate> candidates) {
        var tokens = new LinkedHashSet<String>();
        var matcher = ENTITY.matcher(paragraphText == null ? "" : paragraphText);
        while (matcher.find()) {
            String token = matcher.group().toLowerCase(java.util.Locale.ROOT);
            if (token.chars().anyMatch(Character::isLetter) && !ENTITY_STOPWORDS.contains(token)) tokens.add(token);
        }
        if (tokens.isEmpty()) return List.of();
        var relevant = new ArrayList<ArticleImageSources.Candidate>();
        for (ArticleImageSources.Candidate candidate : candidates) {
            String title = candidate.title() == null ? "" : candidate.title().toLowerCase(java.util.Locale.ROOT);
            if (tokens.stream().anyMatch(title::contains)) relevant.add(candidate);
        }
        return relevant;
    }

    static String imageQuery(JsonNode paragraph) {
        JsonNode node = paragraph.path("image_query");
        if (!node.isTextual()) return null;
        String query = node.asString("").strip().toLowerCase();
        return query.isEmpty() ? null : query;
    }

    /** 策划阶段冻结的视觉意图：同一段落一旦有 query，写稿只能用这一词，避免计划与成稿各搜一套图。 */
    static String plannedImageQuery(JsonNode plan, int section) {
        JsonNode intents = plan.path("image_intents");
        if (!intents.isArray()) return null;
        for (JsonNode intent : intents) {
            if (intent.path("section").asInt(0) == section) {
                String query = intent.path("query").asString("").strip().toLowerCase();
                return query.isEmpty() ? null : query;
            }
        }
        return null;
    }

    /** 策划阶段冻结的段落用途（scene / history / science）；未写或取值未知时返回 null。 */
    static String plannedImageRole(JsonNode plan, int section) {
        JsonNode intents = plan.path("image_intents");
        if (!intents.isArray()) return null;
        for (JsonNode intent : intents) {
            if (intent.path("section").asInt(0) != section) continue;
            String role = intent.path("image_role").asString("").strip().toLowerCase(Locale.ROOT);
            return switch (role) {
                case "scene", "history", "science", "concept" -> role;
                default -> null;
            };
        }
        return null;
    }

    /** 策划阶段冻结的 concept 插画简报；只有该卡 image_role=concept 且带对象 brief 时返回。 */
    static JsonNode plannedIllustrationBrief(JsonNode plan, int section) {
        JsonNode intents = plan.path("image_intents");
        if (!intents.isArray()) return null;
        for (JsonNode intent : intents) {
            if (intent.path("section").asInt(0) != section) continue;
            String role = intent.path("image_role").asString("").strip().toLowerCase(Locale.ROOT);
            if (!"concept".equals(role)) return null;
            JsonNode brief = intent.path("illustration_brief");
            return brief.isObject() ? brief : null;
        }
        return null;
    }

    /** 把写稿段里的冻结 illustration_brief 解析成共用域简报；缺失或字段不合规时返回 null 由调用方降级。 */
    static IllustrationBrief illustrationBrief(JsonNode paragraph) {
        JsonNode node = paragraph.path("illustration_brief");
        if (!node.isObject()) return null;
        JsonNode seed = node.path("seed");
        return new IllustrationBrief(text(node, "style_card"), text(node, "anchor"), text(node, "structure_type"),
            text(node, "metaphor"), strings(node.path("elements")), strings(node.path("labels")),
            seed.isIntegralNumber() ? seed.asLong() : null);
    }

    private static String text(JsonNode node, String field) {
        return node.path(field).asString("").strip();
    }

    private static List<String> strings(JsonNode array) {
        if (!array.isArray()) return List.of();
        var values = new ArrayList<String>();
        for (JsonNode item : array) values.add(item.asString("").strip());
        return List.copyOf(values);
    }

    /** 先按题材兜底，再逐级缩短检索词，最后才退到泛词；每级只在前一级为空时才调用图库。 */
    static List<String> fallbackQueries(String query) {
        var out = new java.util.LinkedHashSet<String>();
        String value = query.toLowerCase();
        if (value.contains("tesla") || value.contains("charging") || value.contains("charger") || value.contains("electric car")) out.add("electric car charging");
        if (value.matches(".*\\bai\\b.*") || value.contains("artificial") || value.contains("robot")) out.add("artificial intelligence");
        if (value.contains("phone") || value.contains("iphone") || value.contains("app") || value.contains("smartphone")) out.add("smartphone");
        if (value.contains("certification") || value.contains("document") || value.contains("certificate")) {
            out.add("office document");
            out.add("smartphone");
        }
        if (value.contains("game") || value.contains("gaming")) out.add("video game");
        if (value.contains("home") || value.contains("appliance")) out.add("home appliance");
        if (value.contains("health") || value.contains("medical")) out.add("health");
        if (value.contains("office") || value.contains("work")) out.add("office");
        String[] words = value.trim().split("\\s+");
        if (words.length >= 3) out.add(words[words.length - 2] + " " + words[words.length - 1]);
        if (words.length >= 2) out.add(words[0]);
        if (value.contains("car") || value.contains("vehicle")) out.add("car");
        out.add("technology");
        return List.copyOf(out);
    }

    static List<Map<String, String>> offersPayload(Map<Integer, List<ArticleImageSources.Candidate>> offers) {
        var payload = new ArrayList<Map<String, String>>();
        offers.forEach((paragraph, list) -> {
            for (int i = 0; i < list.size(); i++) {
                var item = list.get(i);
                payload.add(Map.of(
                    "paragraph", Integer.toString(paragraph),
                    "option", Integer.toString(i + 1),
                    "title", item.title(),
                    "provider", item.provider(),
                    "id", item.id()));
            }
        });
        return payload;
    }

    DraftResult materialize(JsonNode draft, JsonNode plan, JsonNode review, String source,
                                    Map<Integer, List<ArticleImageSources.Candidate>> offers, String provider,
                                    ArticleFormatProfile format) {
        return materialize(draft, plan, review, source, offers, provider, null, format);
    }

    /**
     * 按段落用途选图并装配正文与封面。
     *
     * @param knowledgeProvider 知识链；空时全部段落都用通用链
     */
    DraftResult materialize(JsonNode draft, JsonNode plan, JsonNode review, String source,
                                    Map<Integer, List<ArticleImageSources.Candidate>> offers, String provider,
                                    String knowledgeProvider, ArticleFormatProfile format) {
        return materialize(draft, plan, review, source, offers, provider, knowledgeProvider, false, format);
    }

    /** 按段落用途选图并装配；材料化时回退检索也沿用同一套段落分流规则。 */
    DraftResult materialize(JsonNode draft, JsonNode plan, JsonNode review, String source,
                                    Map<Integer, List<ArticleImageSources.Candidate>> offers, String provider,
                                    String knowledgeProvider, boolean knowledgeDefault, ArticleFormatProfile format) {
        int minImages = format.minImages();
        int maxImages = format.maxImages();
        if (!review.path("pass").isBoolean()) {
            log.warn("图文审核返回缺少 pass 字段 review={}", review);
            throw denied("article_auto_review_rejected", "内容审核闸：模型返回无法解析");
        }
        if (!review.path("pass").asBoolean()) {
            log.warn("图文事实审核未通过 review={}", review);
            String part = label(review.path("part").asString("content"));
            String reason = review.path("reason").asString("rejected");
            throw denied("article_auto_review_rejected", "内容审核闸：" + part + "未通过（" + reason + "）");
        }
        String titleQuote = review.path("title_quote").asString("").strip();
        if (titleQuote.length() < 20 || titleQuote.length() > 240 || !ArticleQualityGate.supportsQuote(source, titleQuote)) {
            throw denied("article_auto_review_rejected", "内容审核闸：标题证据无法在原文中定位");
        }
        var quotes = review.path("paragraph_quotes");
        var paragraphs = draft.path("paragraphs");
        int cardCount = plan.path("evidence_cards").isArray() ? plan.path("evidence_cards").size() : 0;
        // 短段结构下多段共用一张卡：审稿可以逐段给引文，也可以逐卡给引文，但数量必须对得上其中一种。
        boolean perParagraph = quotes.isArray() && quotes.size() == paragraphs.size();
        boolean perCard = quotes.isArray() && cardCount > 0 && quotes.size() == cardCount;
        if (!perParagraph && !perCard) {
            throw denied("article_auto_review_rejected", "内容审核闸：段落证据数量不匹配");
        }
        for (int i = 0; i < paragraphs.size(); i++) {
            String quote = quotes.get(perParagraph ? i : cardIndex(paragraphs, i + 1) - 1).asString("").strip();
            String text = paragraphs.get(i).path("text").asString("");
            // 下限与审稿提示词一致（12 字）；更短的引文不足以支撑一段事实，更长的引文通常是拼接。
            if (quote.length() < 12 || quote.length() > 240 || !ArticleQualityGate.supportsQuote(source, quote)) {
                throw denied("article_auto_review_rejected", "内容审核闸：第 " + (i + 1) + " 段证据无法在原文中定位");
            }
            var card = plan.path("evidence_cards").path(cardIndex(paragraphs, i + 1) - 1);
            String evidenceQuote = ArticleDrafter.supplementedCard(card, paragraphs.get(i), source, i + 1)
                .path("quote").asString("").strip();
            if (evidenceQuote.isBlank()) evidenceQuote = quote;
            var unsupported = NumericTokens.unsupported(text, evidenceQuote);
            if (!unsupported.isEmpty()) {
                throw new NumberGateException("内容审核闸：第 " + (i + 1) + " 段数字或日期缺少原文支持「"
                    + String.join("、", unsupported) + "」", i + 1, evidenceQuote);
            }
        }
        int coverParagraph = review.path("cover_paragraph").asInt(0);
        var picks = new LinkedHashMap<String, ArticleBundleService.Selection>();
        var captions = new LinkedHashMap<Integer, String>();
        var rights = new LinkedHashMap<Integer, String>();
        var used = new HashSet<String>();
        var usedHashes = new ArrayList<Long>();
        for (var chosen : review.path("images")) {
            int paragraph = chosen.path("paragraph").asInt(0);
            int option = chosen.path("option").asInt(0);
            String caption = chosen.path("caption").asString("").strip().replaceFirst("^资料图[：:]\\s*", "");
            var slot = offers.get(paragraph);
            if (slot == null || slot.isEmpty()) {
                // 该段本来就没有候选图：丢掉这个选择不会发出别的图，与「越界图号」性质不同。
                // 整篇退稿代价太大——后面的数量闸会按候选段补齐，缺的段由它补或由它给出明确数量原因。
                log.info("图文审稿选图落在没有候选的段，跳过该选择 paragraph={} option={}", paragraph, option);
                continue;
            }
            // 越界图号必须拒：静默顺延会变成「审稿选了 A、系统发了 B」的无声错配，宁可由修复轮重新选图。
            // 图注只是文本，不合规时用策划的图注提示兜底，不因一个措辞问题报废整篇。
            if (option < 1 || option > slot.size()) {
                throw denied("article_auto_image_review", "配图闸：第 " + paragraph + " 段选图不合规（option=" + option
                    + "，可选 1-" + slot.size() + "）");
            }
            if (caption.isEmpty() || caption.length() > 100) {
                caption = defaultCaption(plan, cardIndex(paragraphs, paragraph));
                log.info("图文审稿图注不合规，改用策划图注 paragraph={} caption={}", paragraph, caption);
            }
            Pick pick = usablePick(slot, option, used, usedHashes, paragraph,
                fallbackOffers(paragraphs, paragraph, slot, provider, knowledgeProvider, knowledgeDefault));
            picks.put(Integer.toString(paragraph), pick.selection());
            captions.put(paragraph, caption);
            rights.put(paragraph, pick.rightsStatus());
        }
        if (picks.size() < minImages || picks.size() > maxImages
            || !picks.containsKey(Integer.toString(coverParagraph))) {
            // 图片数量/封面是编排契约，不是事实判断；审核模型漏选时用候选图做确定性补齐，避免整篇因配图元数据退稿。
            if (!picks.containsKey(Integer.toString(coverParagraph)) && !picks.isEmpty()) {
                coverParagraph = Integer.parseInt(picks.keySet().iterator().next());
            }
            for (var entry : offers.entrySet()) {
                if (picks.size() >= minImages) break;
                int paragraph = entry.getKey();
                if (captions.containsKey(paragraph) || entry.getValue().isEmpty()) continue;
                try {
                    Pick pick = usablePick(entry.getValue(), 1, used, usedHashes, paragraph,
                        fallbackOffers(paragraphs, paragraph, entry.getValue(), provider, knowledgeProvider, knowledgeDefault));
                    picks.put(Integer.toString(paragraph), pick.selection());
                    captions.put(paragraph, defaultCaption(plan, cardIndex(paragraphs, paragraph)));
                    rights.put(paragraph, pick.rightsStatus());
                } catch (HeronBusinessException ignored) {
                    // 该候选不可用时继续尝试下一段，最终数量不足仍由下面的闸门拦截。
                }
            }
            if (picks.size() < minImages || picks.size() > maxImages) {
                throw denied("article_auto_image_review", "配图闸：可用配图 " + picks.size() + " 张，格式 "
                    + format.id() + " 要求 " + minImages + "-" + maxImages + " 张");
            }
            if (!picks.containsKey(Integer.toString(coverParagraph))) {
                coverParagraph = Integer.parseInt(picks.keySet().iterator().next());
            }
        }
        var coverOffers = offers.get(coverParagraph);
        if (coverOffers == null || coverOffers.isEmpty()) {
            // 审稿选的封面段没有候选：回落到任意一个有图段落，别让一个编号使整篇退稿。
            int fallback = picks.keySet().stream().mapToInt(Integer::parseInt).min().orElse(0);
            if (fallback <= 0 || offers.get(fallback) == null || offers.get(fallback).isEmpty()) {
                throw denied("article_auto_image_review", "配图闸：没有任何段落有可用候选图");
            }
            log.info("图文封面段没有候选图，回落到有图段落 from={} to={}", coverParagraph, fallback);
            coverParagraph = fallback;
            coverOffers = offers.get(coverParagraph);
        }
        String coverAssetId = reserveCoverAssetId(picks.keySet());
        Pick coverPick = usablePick(coverOffers, 1, used, usedHashes, coverParagraph,
            fallbackOffers(paragraphs, coverParagraph, coverOffers, provider, knowledgeProvider, knowledgeDefault));
        picks.put(coverAssetId, coverPick.selection());
        var article = JSON.createObjectNode().put("title", cleanText(draft.path("title").asString("")))
            .put("cover_asset_id", coverAssetId)
            .put("cover_rights_status", coverPick.rightsStatus());
        var output = article.putArray("paragraphs");
        for (int i = 0; i < paragraphs.size(); i++) {
            int paragraph = i + 1;
            var node = output.addObject().put("text", cleanText(paragraphs.get(i).path("text").asString("")));
            if (captions.containsKey(paragraph)) {
                node.putObject("image").put("asset_id", Integer.toString(paragraph))
                    .put("caption", captions.get(paragraph))
                    .put("rights_status", rights.getOrDefault(paragraph, "UNKNOWN"));
            }
        }
        List<String> violations = ToutiaoArticleContract.violations(article);
        if (!violations.isEmpty()) {
            throw denied("article_auto_contract", "成稿结构闸：" + String.join("；", violations.stream().limit(5).toList()));
        }
        return new DraftResult(article, Map.copyOf(picks), titleQuote);
    }

    /** 正文 asset_id 固定为段号；封面单独占一个未使用的 ID，避免与正文槽位共用同一张图源。 */
    static String reserveCoverAssetId(Set<String> bodyImageAssetIds) {
        for (int n = 1; n <= 20; n++) {
            String candidate = Integer.toString(n);
            if (!bodyImageAssetIds.contains(candidate)) {
                return candidate;
            }
        }
        throw new HeronBusinessException(409, "article_auto_image_review", "配图闸：没有可用的封面图片 ID");
    }

    /**
     * 模型按视觉选的图可能下载回来是坏文件，或与已选图只差一个裁切；同段顺延到下一张可读且不近似的候选，
     * 避免到组包阶段才被去重闸拒绝、整条自动线白跑。
     */
    Pick usablePick(List<ArticleImageSources.Candidate> slot, int option,
                            Set<String> used, List<Long> usedHashes, int paragraph) {
        return usablePick(slot, option, used, usedHashes, paragraph, List::of);
    }

    /**
     * 主候选全部用不了（下载失败、授权不过或与已选图重复）时，才向 {@code fallback} 要回退图源的候选再顺延。
     * 回退按需发生：主图源能用就不多打一次回退图源。
     */
    Pick usablePick(List<ArticleImageSources.Candidate> slot, int option, Set<String> used, List<Long> usedHashes,
                    int paragraph, Supplier<List<ArticleImageSources.Candidate>> fallback) {
        var upstream = new ArrayList<HeronBusinessException>(1);
        Pick pick = firstUsable(slot, option, used, usedHashes, paragraph, upstream);
        if (pick != null) return pick;
        var spare = fallback.get();
        if (!spare.isEmpty()) {
            log.info("图文主图源候选均不可用，改走回退图源 paragraph={} provider={} candidates={}",
                paragraph, spare.getFirst().provider(), spare.size());
            pick = firstUsable(spare, 1, used, usedHashes, paragraph, upstream);
            if (pick != null) return pick;
        }
        if (!upstream.isEmpty()) {
            // 全部候选只因图源瞬断不可用时，保留可重试语义，不能伪装成“这一段没有可用的图”。
            throw upstream.getFirst();
        }
        throw denied("article_auto_image_missing", "配图闸：第 " + paragraph + " 段候选图均无法读取或与已选图重复");
    }

    /**
     * 这一段回退图源的候选：图源链里排在后面、这一段候选里还没出现过的图源，用同一检索词按需检索。
     * 回退图源瞬断只记日志换下一个；授权、配置等确定性错误照常上抛。
     */
    Supplier<List<ArticleImageSources.Candidate>> fallbackOffers(JsonNode paragraphs, int paragraph,
                                                                 List<ArticleImageSources.Candidate> slot, String provider) {
        return fallbackOffers(paragraphs, paragraph, slot, provider, null);
    }

    Supplier<List<ArticleImageSources.Candidate>> fallbackOffers(JsonNode paragraphs, int paragraph,
                                                                 List<ArticleImageSources.Candidate> slot,
                                                                 String provider, String knowledgeProvider) {
        return fallbackOffers(paragraphs, paragraph, slot, provider, knowledgeProvider, false);
    }

    Supplier<List<ArticleImageSources.Candidate>> fallbackOffers(JsonNode paragraphs, int paragraph,
                                                                 List<ArticleImageSources.Candidate> slot,
                                                                 String provider, String knowledgeProvider,
                                                                 boolean knowledgeDefault) {
        return () -> {
            JsonNode part = paragraphs.path(paragraph - 1);
            String query = imageQuery(part);
            if (query == null) return List.of();
            var present = new HashSet<String>();
            slot.forEach(candidate -> present.add(candidate.provider()));
            var queries = new ArrayList<String>();
            queries.add(query);
            queries.addAll(fallbackQueries(query));
            String role = imageRole(part);
            boolean explicitRole = part.path("image_role").isTextual() && !part.path("image_role").asString("").isBlank();
            for (String next : imageProviders(
                providerFor(provider, knowledgeProvider, role, knowledgeDefault && !explicitRole))) {
                if (present.contains(next)) continue;
                for (String candidateQuery : queries) {
                    try {
                        var results = images.search(next, candidateQuery);
                        if (results.isEmpty()) continue;
                        var relevant = relevantCandidates(part.path("text").asString(""), results);
                        return (relevant.isEmpty() ? results : relevant).stream().limit(OFFER_LIMIT).toList();
                    } catch (HeronBusinessException e) {
                        if (!"article_image_upstream".equals(e.getCode())) throw e;
                        log.warn("图文回退图源检索失败 paragraph={} provider={} query={} error={}",
                            paragraph, next, candidateQuery, e.getMessage());
                        break;
                    }
                }
            }
            return List.of();
        };
    }

    /** 从 {@code option} 起顺延取第一张能用的图；图源瞬断记进 {@code upstream}，都不能用返回 null。 */
    private Pick firstUsable(List<ArticleImageSources.Candidate> slot, int option, Set<String> used,
                             List<Long> usedHashes, int paragraph, List<HeronBusinessException> upstream) {
        for (int i = option - 1; i < slot.size(); i++) {
            var candidate = slot.get(i);
            String key = candidate.provider() + ":" + candidate.id();
            if (used.contains(key)) continue;
            try {
                var image = loadWithRetry(candidate);
                if (image == null || image.bytes() == null) {
                    throw new HeronBusinessException(409, "article_image_invalid", "候选图没有可核验的图像内容");
                }
                var info = ImageInspector.inspect(image.bytes());
                String rights = rightsStatus(image.license());
                if (!candidate.provider().equals(image.provider()) || !candidate.id().equals(image.id())
                    || !info.mediaType().equals(image.mediaType()) || "UNKNOWN".equals(rights)) {
                    throw new HeronBusinessException(409, "article_image_invalid", "候选图的身份、格式或授权校验未通过");
                }
                long hash = info.differenceHash();
                if (usedHashes.stream().anyMatch(seen -> Long.bitCount(seen ^ hash) <= 6)) {
                    log.info("图文候选图与已选图近似，顺延下一张 paragraph={} provider={} id={}", paragraph,
                        candidate.provider(), candidate.id());
                    continue;
                }
                String verification = IllustrationSource.PROVIDER.equals(candidate.provider()) ? null : images.retain(image);
                usedHashes.add(hash);
                used.add(key);
                return new Pick(new ArticleBundleService.Selection(candidate.provider(), candidate.id(), verification), rights);
            } catch (HeronBusinessException e) {
                if ("article_image_upstream".equals(e.getCode())) upstream.add(e);
                log.warn("图文候选图不可用 paragraph={} provider={} id={} reason={}", paragraph,
                    candidate.provider(), candidate.id(), e.getMessage());
            }
        }
        return null;
    }

    /**
     * 图源限流后的退避。传输层不回传响应头，拿不到 Retry-After，按固定间隔退避；
     * 包内可见只为单测置零，运行时不改。
     */
    Duration throttleBackoff = Duration.ofSeconds(5);

    /** 图源瞬时失败再试一次；限流（429）先退避再试。许可、身份等确定性拒绝不重试。 */
    ArticleImageSources.VerifiedImage loadWithRetry(ArticleImageSources.Candidate candidate) {
        if (IllustrationSource.PROVIDER.equals(candidate.provider())) {
            if (illustrations == null) {
                throw new HeronBusinessException(503, "illustration_unavailable", "插画生成源未装配");
            }
            return illustrations.load(candidate.id());
        }
        try {
            return images.load(candidate.provider(), candidate.id());
        } catch (HeronBusinessException e) {
            if (!"article_image_upstream".equals(e.getCode())) throw e;
            if (e.getStatus() == 429) {
                // 0.5 秒内重打只会延长限流窗口：Wikimedia 系主机一个候选要连发三次请求。
                log.info("图源限流，退避 {} 毫秒后重试一次 provider={} id={}", throttleBackoff.toMillis(),
                    candidate.provider(), candidate.id());
                try {
                    Thread.sleep(throttleBackoff);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            } else {
                log.info("图源瞬时失败，重试一次 provider={} id={}", candidate.provider(), candidate.id());
            }
            return images.load(candidate.provider(), candidate.id());
        }
    }

    /** 把图源许可收敛为发布链认识的授权状态；未知一律 UNKNOWN，由发布准入拒绝。 */
    static String rightsStatus(String license) {
        String value = license == null ? "" : license.strip().toUpperCase(java.util.Locale.ROOT);
        return switch (value) {
            case "CC0", "PUBLIC_DOMAIN", "PUBLIC DOMAIN" -> "PUBLIC_DOMAIN";
            case "CC_BY", "CC_BY_SA", "CC-BY", "CC-BY-SA", "PEXELS", "PIXABAY", "LICENSED" -> "LICENSED";
            case "OWNED" -> "OWNED";
            case "AUTHORIZED" -> "AUTHORIZED";
            case "GENERATED" -> "GENERATED";
            default -> "UNKNOWN";
        };
    }

    /** 一张已核验候选图：Selection 将图源与审核指纹传给组包，rightsStatus 给版本冻结和发布准入。 */
    record Pick(ArticleBundleService.Selection selection, String rightsStatus) { }
}

