package org.dromara.heron.article.claim;

import org.dromara.heron.domain.HeronArticleClaimAudit;
import org.dromara.heron.persistence.mapper.HeronArticleClaimAuditMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ArticleClaimAuditServiceTest {

    @Test
    void recordsSnapshotClaimsAndGateReportInOneRow() {
        var mapper = mock(HeronArticleClaimAuditMapper.class);
        when(mapper.insert(any(HeronArticleClaimAudit.class))).thenReturn(1);
        var article = JsonMapper.builder().build().createObjectNode()
            .put("title", "一篇没有证据的文章")
            .put("cover_asset_id", "1");
        article.putArray("paragraphs").addObject().put("text", "这里只有一句没有原文依据的评论。");
        var compiled = new ArticleClaimCompiler().compile("https://example.test/news",
            "这是一段和正文无关的原文，只用于证明 Claim 必须能定位到具体段落。", article, null);

        new ArticleClaimAuditService(mapper).record(10L, 20L, 30L, compiled);

        ArgumentCaptor<HeronArticleClaimAudit> captor = ArgumentCaptor.forClass(HeronArticleClaimAudit.class);
        verify(mapper).insert(captor.capture());
        var row = captor.getValue();
        assertEquals(10L, row.getWorkId());
        assertEquals(20L, row.getVersionId());
        assertEquals("FAIL", row.getStatus());
        assertEquals(compiled.snapshot().snapshotId(), row.getSnapshotId());
        assertFalse(row.getSnapshotJson().isBlank());
        assertFalse(row.getClaimsJson().isBlank());
        assertFalse(row.getReportJson().isBlank());
    }
}
