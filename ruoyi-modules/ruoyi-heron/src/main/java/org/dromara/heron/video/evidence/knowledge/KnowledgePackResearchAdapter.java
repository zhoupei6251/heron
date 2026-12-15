package org.dromara.heron.video.evidence.knowledge;

import org.dromara.heron.intake.research.SourceType;
import org.dromara.heron.intake.research.ResearchSupport;
import org.dromara.heron.intake.research.TopicSourceDraft;
import org.dromara.heron.intake.research.SignalDraft;
import org.dromara.heron.intake.research.EvidenceItem;
import org.dromara.heron.intake.research.ArticleResearchPackage;
import org.dromara.heron.intake.research.TopicSourceAdapter;
import org.dromara.heron.intake.research.ResearchRef;
import org.dromara.heron.intake.research.ResearchOutcome;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.config.properties.HeronProductionProperties;
import org.dromara.heron.video.evidence.knowledge.KnowledgePack;
import org.dromara.heron.domain.HeronBusinessException;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

/**
 * 知识包研究适配器：读本地静态知识包，不抓网页。
 *
 * <p>保留 packageId、条目 ID、版本（锁定 commit）、引用与过期状态。缺包、条目对不上、
 * 包已过期都直接排除路由，抛 {@code research_source_unsupported:knowledge_pack}；
 * 不会把知识条目套进新闻正文提示词。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KnowledgePackResearchAdapter implements TopicSourceAdapter {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final HeronProductionProperties properties;

    @Override
    public String sourceType() {
        return SourceType.KNOWLEDGE_PACK;
    }

    @Override
    public ResearchOutcome resolve(ResearchRef ref, JsonNode input) {
        String packageId = ref.packageId();
        List<String> entryIds = ref.entryIds();
        if (packageId == null) {
            throw ResearchSupport.unsupported(SourceType.KNOWLEDGE_PACK, "知识包研究引用缺少 packageId");
        }
        if (entryIds.isEmpty()) {
            throw ResearchSupport.unsupported(SourceType.KNOWLEDGE_PACK, "知识包研究引用没有选定条目: " + packageId);
        }

        KnowledgePack pack;
        try {
            pack = KnowledgePack.load(properties.knowledgeDir(), packageId);
        } catch (HeronBusinessException e) {
            throw ResearchSupport.unsupported(SourceType.KNOWLEDGE_PACK, "知识包不可用: " + packageId, e);
        }
        if (pack.isExpired()) {
            throw ResearchSupport.unsupported(SourceType.KNOWLEDGE_PACK, "知识包已过期，排除该路由: " + packageId);
        }
        // 版本冻结：启动时记下的 pinnedCommit 与当前包不一致就拒，不静默换成更新后的条目内容。
        String pinned = ref.version();
        if (pinned != null && !pinned.isBlank() && !pinned.equals(pack.pinnedCommit())) {
            throw ResearchSupport.unsupported(SourceType.KNOWLEDGE_PACK,
                "知识包版本已变化，拒绝改用新版本证据: " + packageId
                    + "（冻结 " + pinned + "，当前 " + pack.pinnedCommit() + "）");
        }

        List<KnowledgePack.Entry> selected = pack.require(entryIds);
        List<ArticleResearchPackage.KnowledgeEntry> entries = new ArrayList<>();
        List<EvidenceItem> evidence = new ArrayList<>();
        for (KnowledgePack.Entry entry : selected) {
            String citationUrl = entry.sourceUrls().isEmpty() ? pack.originUrl() : entry.sourceUrls().get(0);
            entries.add(new ArticleResearchPackage.KnowledgeEntry(entry.entryId(), pack.pinnedCommit(),
                citationUrl, entry.title(), entry.plain(), false));
            evidence.add(new EvidenceItem("citation", entry.entryId(), entry.title(), entry.sourceText(),
                entry.chapterTitle()));
        }

        ArticleResearchPackage pkg = ArticleResearchPackage.knowledge(ref, pack.title(),
            List.copyOf(entries), List.copyOf(evidence), LocalDateTime.now(ZoneOffset.UTC));

        TopicSourceDraft source = new TopicSourceDraft(SourceType.KNOWLEDGE_PACK, packageId, pack.title(),
            pack.originUrl(), pack.title(), null, null, ArticleResearchPackage.BODY_UNKNOWN, null);

        ObjectNode metadata = JSON.createObjectNode();
        metadata.put("digest", pack.digest());
        metadata.put("license", pack.license());
        metadata.put("entries", String.join(",", entryIds));
        List<SignalDraft> signals = List.of(new SignalDraft("KNOWLEDGE", String.join(",", entryIds), null,
            pack.pinnedCommit(), null, "knowledge/1", metadata.toString()));
        log.debug("知识包研究解析完成 packageId={} entries={}", packageId, entryIds.size());
        return new ResearchOutcome(pkg, source, signals);
    }
}
