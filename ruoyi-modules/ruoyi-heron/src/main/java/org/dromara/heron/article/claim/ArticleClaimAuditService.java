package org.dromara.heron.article.claim;

import cn.hutool.core.util.IdUtil;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.domain.HeronArticleV2Audit;
import org.dromara.heron.domain.vo.ArticleV2AuditVo;
import org.dromara.heron.persistence.mapper.HeronArticleV2AuditMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * 把一次 V2 编译固化到审计表。
 *
 * <p>写入发生在稿件版本落库的同一事务里，避免出现“有版本、无证据”的半截记录。
 */
@Service
public class ArticleClaimAuditService {

    private final HeronArticleV2AuditMapper audits;

    public ArticleClaimAuditService(HeronArticleV2AuditMapper audits) {
        this.audits = audits;
    }

    @Transactional
    public void record(long workId, long versionId, long actor, ArticleClaimCompiler.Compiled compiled) {
        if (compiled == null) return;
        HeronArticleV2Audit existing = audits.selectOne(QueryBuilder.lambda(HeronArticleV2Audit.class)
            .eq(HeronArticleV2Audit::getVersionId, versionId).build());
        if (existing != null) {
            if (compiled.documentSha256().equals(existing.getContentSha256())) return;
            throw new IllegalStateException("图文 V2 审计已绑定其他内容 versionId=" + versionId);
        }
        var row = new HeronArticleV2Audit();
        row.setId(IdUtil.getSnowflakeNextId());
        row.setWorkId(workId);
        row.setVersionId(versionId);
        row.setSchemaVersion(ArticleClaimCompiler.REPORT_SCHEMA);
        row.setSnapshotId(compiled.snapshot().snapshotId());
        row.setStatus(compiled.pass() ? "PASS" : "FAIL");
        row.setSourceUrl(compiled.snapshot().sourceUrl());
        row.setSourceSha256(compiled.snapshot().sourceSha256());
        row.setContentSha256(compiled.documentSha256());
        row.setSnapshotJson(compiled.snapshotJson().toString());
        row.setClaimsJson(compiled.claimsJson().toString());
        row.setReportJson(compiled.qualitySummary().toString());
        LocalDateTime at = LocalDateTime.now(ZoneOffset.UTC);
        row.setCreateBy(actor);
        row.setUpdateBy(actor);
        row.setCreateTime(at);
        row.setUpdateTime(at);
        int affected = audits.insert(row);
        if (affected != 1) throw new IllegalStateException("图文 V2 审计写入失败 versionId=" + versionId);
    }

    /** 工作台按版本读取；找不到返回 null，由调用方区分“没跑过 V2”和“跑失败”。 */
    public ArticleV2AuditVo findByVersionId(long versionId) {
        return audits.selectVoOne(QueryBuilder.lambda(HeronArticleV2Audit.class)
            .eq(HeronArticleV2Audit::getVersionId, versionId).build());
    }
}
