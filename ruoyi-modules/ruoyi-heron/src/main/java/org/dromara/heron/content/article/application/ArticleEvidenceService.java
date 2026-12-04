package org.dromara.heron.content.article.application;

import cn.hutool.core.util.IdUtil;
import cn.hutool.crypto.digest.DigestUtil;
import lombok.RequiredArgsConstructor;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.content.article.v2.ArticleClaim;
import org.dromara.heron.content.article.v2.ArticleV2Compiler;
import org.dromara.heron.content.article.v2.EvidenceSnapshot;
import org.dromara.heron.content.article.v2.EvidenceSnapshotFactory;
import org.dromara.heron.domain.HeronArticleClaim;
import org.dromara.heron.domain.HeronArticleClaimEvidence;
import org.dromara.heron.domain.HeronArticleEvidenceSegment;
import org.dromara.heron.domain.HeronArticleEvidenceSnapshot;
import org.dromara.heron.persistence.mapper.HeronArticleClaimEvidenceMapper;
import org.dromara.heron.persistence.mapper.HeronArticleClaimMapper;
import org.dromara.heron.persistence.mapper.HeronArticleEvidenceSegmentMapper;
import org.dromara.heron.persistence.mapper.HeronArticleEvidenceSnapshotMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 把 V2 编译结果落成可查询的证据、Claim 与原文区间。 */
@Service
@RequiredArgsConstructor
public class ArticleEvidenceService {

    private final HeronArticleEvidenceSnapshotMapper snapshots;
    private final HeronArticleEvidenceSegmentMapper segments;
    private final HeronArticleClaimMapper claims;
    private final HeronArticleClaimEvidenceMapper claimEvidence;
    private final ArticleArtifactService artifacts;

    @Transactional(rollbackFor = Exception.class)
    public HeronArticleEvidenceSnapshot record(long projectId, long versionId, long actor,
                                               ArticleV2Compiler.Compiled compiled) {
        if (compiled == null) return null;
        EvidenceSnapshot snapshot = compiled.snapshot();
        String normalizedHash = DigestUtil.sha256Hex(snapshot.normalizedText().getBytes(StandardCharsets.UTF_8));
        HeronArticleEvidenceSnapshot existing = snapshots.selectOne(QueryBuilder.lambda(HeronArticleEvidenceSnapshot.class)
            .eq(HeronArticleEvidenceSnapshot::getNormalizedHash, normalizedHash).build());
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        HeronArticleEvidenceSnapshot row = existing;
        Map<String, HeronArticleEvidenceSegment> byExternalId = new LinkedHashMap<>();
        if (row == null) {
            var artifact = artifacts.storeText(projectId, null, null, versionId, "EVIDENCE_SNAPSHOT",
                compiled.snapshotJson().toString(), "{\"segmenterVersion\":\"" + EvidenceSnapshotFactory.SEGMENTER_VERSION + "\"}", actor);
            row = new HeronArticleEvidenceSnapshot();
            row.setId(IdUtil.getSnowflakeNextId());
            row.setProjectId(projectId);
            row.setVersionId(versionId);
            row.setSourceCount(1);
            row.setNormalizedHash(normalizedHash);
            row.setArtifactId(artifact.getId());
            row.setSegmenterVersion(EvidenceSnapshotFactory.SEGMENTER_VERSION);
            row.setSourceUrl(snapshot.sourceUrl());
            row.setCreatedAt(now);
            row.setCreateBy(actor);
            row.setUpdateBy(actor);
            row.setCreateTime(now);
            row.setUpdateTime(now);
            snapshots.insert(row);
            for (EvidenceSnapshot.EvidenceSegment segment : snapshot.segments()) {
                HeronArticleEvidenceSegment entity = new HeronArticleEvidenceSegment();
                entity.setId(IdUtil.getSnowflakeNextId());
                entity.setSnapshotId(row.getId());
                entity.setSourceId(snapshot.snapshotId());
                entity.setSegmentNo(segment.index());
                entity.setStartOffset(segment.start());
                entity.setEndOffset(segment.end());
                entity.setSegmentHash(segment.sha256());
                entity.setSegmentText(segment.text());
                entity.setCreateTime(now);
                segments.insert(entity);
                byExternalId.put(segment.segmentId(), entity);
            }
        } else {
            if (existing.getVersionId() == null) {
                existing.setVersionId(versionId);
                existing.setUpdateBy(actor);
                existing.setUpdateTime(now);
                snapshots.updateById(existing);
            }
            List<HeronArticleEvidenceSegment> stored = segments.selectList(
                QueryBuilder.lambda(HeronArticleEvidenceSegment.class)
                    .eq(HeronArticleEvidenceSegment::getSnapshotId, existing.getId())
                    .orderByAsc(HeronArticleEvidenceSegment::getSegmentNo).build());
            for (int i = 0; i < stored.size() && i < snapshot.segments().size(); i++) {
                byExternalId.put(snapshot.segments().get(i).segmentId(), stored.get(i));
            }
        }
        if (claims.selectCount(QueryBuilder.lambda(HeronArticleClaim.class)
            .eq(HeronArticleClaim::getVersionId, versionId).build()) == 0) {
            recordClaims(versionId, compiled, byExternalId, actor, now);
        }
        return row;
    }

    public SnapshotView snapshot(long versionId) {
        HeronArticleEvidenceSnapshot snapshot = snapshots.selectOne(QueryBuilder.lambda(HeronArticleEvidenceSnapshot.class)
            .eq(HeronArticleEvidenceSnapshot::getVersionId, versionId).build());
        if (snapshot == null) {
            // 同一份证据可被多个版本复用；versionId 只记录首次关联，按 Claim 的 Segment 反查。
            List<HeronArticleClaim> claimRows = claims.selectList(QueryBuilder.lambda(HeronArticleClaim.class)
                .eq(HeronArticleClaim::getVersionId, versionId).last("LIMIT 1").build());
            if (!claimRows.isEmpty()) {
                List<HeronArticleClaimEvidence> links = claimEvidence.selectList(
                    QueryBuilder.lambda(HeronArticleClaimEvidence.class)
                        .eq(HeronArticleClaimEvidence::getClaimId, claimRows.getFirst().getId()).last("LIMIT 1").build());
                if (!links.isEmpty()) {
                    HeronArticleEvidenceSegment segment = segments.selectById(links.getFirst().getSegmentId());
                    if (segment != null) snapshot = snapshots.selectById(segment.getSnapshotId());
                }
            }
        }
        if (snapshot == null) return null;
        List<HeronArticleEvidenceSegment> rows = segments.selectList(QueryBuilder.lambda(HeronArticleEvidenceSegment.class)
            .eq(HeronArticleEvidenceSegment::getSnapshotId, snapshot.getId())
            .orderByAsc(HeronArticleEvidenceSegment::getSegmentNo).build());
        return new SnapshotView(snapshot, rows);
    }

    public HeronArticleEvidenceSegment segment(long id) {
        HeronArticleEvidenceSegment segment = segments.selectById(id);
        if (segment == null) throw new org.dromara.heron.domain.HeronBusinessException(
            404, "article_segment_not_found", "证据分段不存在");
        return segment;
    }

    public List<ClaimView> claims(long versionId) {
        List<HeronArticleClaim> rows = claims.selectList(QueryBuilder.lambda(HeronArticleClaim.class)
            .eq(HeronArticleClaim::getVersionId, versionId)
            .orderByAsc(HeronArticleClaim::getBlockId).orderByAsc(HeronArticleClaim::getId).build());
        if (rows.isEmpty()) return List.of();
        List<Long> ids = rows.stream().map(HeronArticleClaim::getId).toList();
        List<HeronArticleClaimEvidence> evidenceRows = claimEvidence.selectList(
            QueryBuilder.lambda(HeronArticleClaimEvidence.class)
                .in(HeronArticleClaimEvidence::getClaimId, ids).orderByAsc(HeronArticleClaimEvidence::getId).build());
        Map<Long, List<HeronArticleClaimEvidence>> byClaim = new LinkedHashMap<>();
        evidenceRows.forEach(item -> byClaim.computeIfAbsent(item.getClaimId(), key -> new ArrayList<>()).add(item));
        List<Long> segmentIds = evidenceRows.stream().map(HeronArticleClaimEvidence::getSegmentId).distinct().toList();
        Map<Long, HeronArticleEvidenceSegment> segmentMap = new LinkedHashMap<>();
        if (!segmentIds.isEmpty()) {
            segments.selectBatchIds(segmentIds).forEach(segment -> segmentMap.put(segment.getId(), segment));
        }
        List<ClaimView> views = new ArrayList<>();
        for (HeronArticleClaim claim : rows) {
            List<EvidenceView> evidence = byClaim.getOrDefault(claim.getId(), List.of()).stream()
                .map(item -> new EvidenceView(item, segmentMap.get(item.getSegmentId())))
                .toList();
            views.add(new ClaimView(claim, evidence));
        }
        return views;
    }

    private void recordClaims(long versionId, ArticleV2Compiler.Compiled compiled,
                              Map<String, HeronArticleEvidenceSegment> segmentsById, long actor, LocalDateTime now) {
        for (ArticleClaim claim : compiled.ledger().claims()) {
            HeronArticleClaim row = new HeronArticleClaim();
            row.setId(IdUtil.getSnowflakeNextId());
            row.setVersionId(versionId);
            row.setBlockId(claim.blockId());
            row.setClaimType(mapType(claim.type()));
            row.setNormalizedText(truncate(claim.text(), 2000));
            row.setSeverity(mapSeverity(claim.severity()));
            row.setStatus(mapStatus(claim.status()));
            row.setVerificationJson("{\"originalType\":\"" + claim.type() + "\",\"originalStatus\":\""
                + claim.status() + "\",\"issue\":\"" + escape(claim.issue()) + "\"}");
            row.setCreateBy(actor);
            row.setUpdateBy(actor);
            row.setCreateTime(now);
            row.setUpdateTime(now);
            claims.insert(row);
            for (ArticleClaim.ClaimEvidence evidence : claim.evidence()) {
                HeronArticleEvidenceSegment segment = segmentsById.get(evidence.segmentId());
                if (segment == null) continue;
                HeronArticleClaimEvidence link = new HeronArticleClaimEvidence();
                link.setId(IdUtil.getSnowflakeNextId());
                link.setClaimId(row.getId());
                link.setSegmentId(segment.getId());
                link.setRelation(evidence.relation());
                link.setCoverage(null);
                link.setVerifier("deterministic");
                link.setConfidence(null);
                link.setStartOffset(evidence.start());
                link.setEndOffset(evidence.end());
                link.setQuote(truncate(evidence.quote(), 2000));
                link.setCreateTime(now);
                claimEvidence.insert(link);
            }
        }
    }

    private static String mapType(String type) {
        if (type == null) return "FACT";
        return switch (type) {
            case "NUMBER", "DATE" -> "NUMBER";
            case "QUOTE" -> "QUOTE";
            case "COMPARISON" -> "COMPARISON";
            case "CAUSAL" -> "CAUSAL";
            case "OPINION" -> "OPINION";
            case "VISUAL_DATA" -> "VISUAL_DATA";
            default -> "FACT";
        };
    }

    private static String mapStatus(String status) {
        return "SUPPORTED".equals(status) || "NOT_REQUIRED".equals(status) ? "SUPPORTED" : "UNSUPPORTED";
    }

    private static String mapSeverity(String severity) {
        return "CRITICAL".equals(severity) ? "CRITICAL" : "MINOR";
    }

    private static String truncate(String value, int max) {
        if (value == null) return "";
        return value.length() <= max ? value : value.substring(0, max);
    }

    private static String escape(String value) {
        if (value == null) return "";
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    public record SnapshotView(HeronArticleEvidenceSnapshot snapshot, List<HeronArticleEvidenceSegment> segments) {
    }

    public record ClaimView(HeronArticleClaim claim, List<EvidenceView> evidence) {
    }

    public record EvidenceView(HeronArticleClaimEvidence link, HeronArticleEvidenceSegment segment) {
    }
}
