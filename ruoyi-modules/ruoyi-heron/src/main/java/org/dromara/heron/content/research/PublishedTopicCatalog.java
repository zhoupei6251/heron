package org.dromara.heron.content.research;

import org.dromara.heron.domain.HeronNewsCandidate;
import org.dromara.heron.domain.HeronNewsWork;
import org.dromara.heron.domain.HeronVideoVersion;
import org.dromara.heron.persistence.mapper.HeronNewsCandidateMapper;
import org.dromara.heron.persistence.mapper.HeronNewsWorkMapper;
import org.dromara.heron.persistence.mapper.HeronVideoVersionMapper;
import org.dromara.common.mybatis.core.query.QueryBuilder;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/** 已发布作品目录：供选题去重闸比对，对比全集（无时间窗）。 */
public final class PublishedTopicCatalog {

    private PublishedTopicCatalog() {
    }

    /**
     * 所有 {@code publish_at} 非空的版本，附作品标题与候选去重键。
     */
    public static List<OpportunityFacts.Publication> load(HeronVideoVersionMapper versionMapper,
                                                        HeronNewsWorkMapper workMapper,
                                                        HeronNewsCandidateMapper candidateMapper) {
        List<HeronVideoVersion> versions = versionMapper.selectList(QueryBuilder.lambda(HeronVideoVersion.class)
            .isNotNull(HeronVideoVersion::getPublishAt)
            .orderByDesc(HeronVideoVersion::getPublishAt).build());
        if (versions.isEmpty()) {
            return List.of();
        }
        var workIds = versions.stream().map(HeronVideoVersion::getWorkId)
            .filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, HeronNewsWork> works = workIds.isEmpty() ? Map.of() : workMapper.selectList(
            QueryBuilder.lambda(HeronNewsWork.class).in(HeronNewsWork::getId, workIds).build()).stream()
            .filter(work -> work.getId() != null)
            .collect(Collectors.toMap(HeronNewsWork::getId, work -> work, (left, right) -> left));
        var candidateIds = works.values().stream().map(HeronNewsWork::getCandidateId)
            .filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, HeronNewsCandidate> candidates = candidateIds.isEmpty() ? Map.of() : candidateMapper.selectList(
            QueryBuilder.lambda(HeronNewsCandidate.class).in(HeronNewsCandidate::getId, candidateIds).build()).stream()
            .filter(candidate -> candidate.getId() != null)
            .collect(Collectors.toMap(HeronNewsCandidate::getId, candidate -> candidate, (left, right) -> left));
        List<OpportunityFacts.Publication> publications = new ArrayList<>(versions.size());
        for (HeronVideoVersion version : versions) {
            HeronNewsWork work = works.get(version.getWorkId());
            HeronNewsCandidate candidate = work == null ? null : candidates.get(work.getCandidateId());
            publications.add(new OpportunityFacts.Publication(version.getId(),
                work == null || work.getTitle() == null ? "" : work.getTitle(),
                candidate == null ? null : candidate.getDedupKey(), version.getPublishAt()));
        }
        return List.copyOf(publications);
    }

    public static OpportunityScore.GateResult gateCandidate(HeronNewsCandidate candidate, String sourceType,
                                                            List<OpportunityFacts.Publication> published,
                                                            List<String> blocklist, java.time.LocalDateTime now) {
        return OpportunityGate.evaluate(
            OpportunityFacts.fromCandidate(candidate, sourceType), published, blocklist, now);
    }
}
