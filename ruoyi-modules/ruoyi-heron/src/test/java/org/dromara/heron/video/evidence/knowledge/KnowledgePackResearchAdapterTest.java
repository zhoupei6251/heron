package org.dromara.heron.video.evidence.knowledge;

import org.dromara.heron.intake.research.SourceType;
import org.dromara.heron.intake.research.SignalDraft;
import org.dromara.heron.intake.research.ResearchRef;
import org.dromara.heron.intake.research.ResearchOutcome;
import org.dromara.heron.intake.research.ArticleResearchPackage;
import org.dromara.heron.config.properties.HeronProductionProperties;
import org.dromara.heron.domain.HeronBusinessException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class KnowledgePackResearchAdapterTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PACK = "writing-book";

    @TempDir
    Path temp;

    private KnowledgePackResearchAdapter adapter() {
        HeronProductionProperties props = new HeronProductionProperties();
        props.setKnowledgeRoot(temp);
        return new KnowledgePackResearchAdapter(props);
    }

    private void writePack(String manifest) throws Exception {
        Path dir = temp.resolve(PACK);
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("manifest.json"), manifest);
        Files.writeString(dir.resolve("entries.json"), """
            {"entries":[{"entryId":"e1","chapterTitle":"第一章","title":"标题条目",
            "plain":"说人话的正文摘录","benefit":"好处","cost":"代价","evidenceLevel":"standard",
            "sourceText":"原文摘录","sourceUrls":["https://example.org/e1"]}]}""");
        Files.writeString(dir.resolve("LICENSE"), "CC BY 4.0");
    }

    /** 冻结版本与当前包不一致时拒绝：知识包更新后不能静默换成新证据。 */
    @Test
    void changedPinnedCommitIsRejectedInsteadOfSwitchingEvidence() throws Exception {
        writePack("""
            {"title":"写作书","originUrl":"https://example.org","pinnedCommit":"new999",
            "pinnedDate":"2026-12-01","license":"CC BY 4.0"}""");

        var error = assertThrows(HeronBusinessException.class, () -> adapter().resolve(
            ResearchRef.knowledgePack(PACK, "abc123", List.of("e1")), JSON.createObjectNode()));

        assertTrue(error.getMessage().contains("版本"), error.getMessage());
    }

    /** 写入时没有记录版本（历史数据）不阻断：只在冻结值存在且不一致时拒绝。 */
    @Test
    void missingPinnedCommitStillResolves() throws Exception {
        writePack("""
            {"title":"写作书","originUrl":"https://example.org","pinnedCommit":"abc123",
            "pinnedDate":"2026-12-01","license":"CC BY 4.0"}""");

        ResearchOutcome outcome = adapter().resolve(
            ResearchRef.knowledgePack(PACK, "", List.of("e1")), JSON.createObjectNode());

        assertEquals(1, outcome.pkg().knowledgeEntries().size());
    }

    @Test
    void keepsPackageEntryVersionCitationAndPlain() throws Exception {
        writePack("""
            {"title":"写作书","originUrl":"https://example.org","pinnedCommit":"abc123",
            "pinnedDate":"2026-12-01","license":"CC BY 4.0"}""");

        ResearchOutcome outcome = adapter().resolve(
            ResearchRef.knowledgePack(PACK, "abc123", List.of("e1")), JSON.createObjectNode());
        ArticleResearchPackage pkg = outcome.pkg();

        assertEquals(SourceType.KNOWLEDGE_PACK, pkg.sourceType());
        assertEquals("abc123", pkg.ref().version());
        assertEquals(1, pkg.knowledgeEntries().size());
        ArticleResearchPackage.KnowledgeEntry entry = pkg.knowledgeEntries().get(0);
        assertEquals("e1", entry.entryId());
        assertEquals("abc123", entry.version());
        assertEquals("https://example.org/e1", entry.citationUrl());
        assertEquals("标题条目", entry.title());
        assertEquals("说人话的正文摘录", entry.plain());
        assertFalse(entry.expired());
        assertNull(pkg.heat());
        assertNull(pkg.rank());

        SignalDraft signal = outcome.signals().get(0);
        assertEquals("KNOWLEDGE", signal.signalType());
        assertNull(signal.rawValue());
        assertEquals("abc123", signal.windowKey());
    }

    @Test
    void missingPackIsExcludedWithStableCode() {
        HeronBusinessException error = assertThrows(HeronBusinessException.class,
            () -> adapter().resolve(
                ResearchRef.knowledgePack("no-pack", null, List.of("e1")), JSON.createObjectNode()));
        assertEquals("research_source_unsupported:knowledge_pack", error.getCode());
    }

    @Test
    void expiredPackIsExcluded() throws Exception {
        writePack("""
            {"title":"旧书","originUrl":"https://example.org","pinnedCommit":"old123",
            "pinnedDate":"2026-01-01","license":"CC BY 4.0","deprecated":true}""");

        HeronBusinessException error = assertThrows(HeronBusinessException.class,
            () -> adapter().resolve(
                ResearchRef.knowledgePack(PACK, "old123", List.of("e1")), JSON.createObjectNode()));
        assertEquals("research_source_unsupported:knowledge_pack", error.getCode());
    }

    @Test
    void missingEntryIdsIsRejected() {
        HeronBusinessException error = assertThrows(HeronBusinessException.class,
            () -> adapter().resolve(
                ResearchRef.knowledgePack(PACK, null, List.of()), JSON.createObjectNode()));
        assertEquals("research_source_unsupported:knowledge_pack", error.getCode());
    }
}
