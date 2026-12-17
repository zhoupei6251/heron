package org.dromara.heron.article.workbench;

import cn.hutool.core.util.IdUtil;
import lombok.RequiredArgsConstructor;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.domain.HeronArticleEvalCase;
import org.dromara.heron.domain.HeronArticleEvalResult;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.persistence.mapper.HeronArticleEvalCaseMapper;
import org.dromara.heron.persistence.mapper.HeronArticleEvalResultMapper;
import org.dromara.heron.persistence.mapper.HeronArticleVersionMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

/** 时间切分的离线盲评：先固定样本，再收集人工标签与模型评分。 */
@Service
@RequiredArgsConstructor
public class ArticleEvalService {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Set<String> PREFERRED = Set.of("BASELINE", "CANDIDATE", "ALTERNATE", "TIE");
    private final HeronArticleEvalCaseMapper cases;
    private final HeronArticleEvalResultMapper results;
    private final HeronArticleVersionMapper versions;

    @Transactional(rollbackFor = Exception.class)
    public HeronArticleEvalCase create(String datasetVersion, String category, String pairKey,
                                       long baselineVersionId, long candidateVersionId, long actor) {
        if (datasetVersion == null || !datasetVersion.matches("[a-z0-9][a-z0-9._-]{0,31}")) {
            throw new HeronBusinessException(400, "article_eval_dataset", "数据集版本不合法");
        }
        if (category == null || category.isBlank() || category.length() > 64) {
            throw new HeronBusinessException(400, "article_eval_category", "题材不能为空");
        }
        if (baselineVersionId == candidateVersionId || versions.selectById(baselineVersionId) == null || versions.selectById(candidateVersionId) == null) {
            throw new HeronBusinessException(400, "article_eval_versions", "基线与候选版本必须存在且不同");
        }
        String key = pairKey == null || pairKey.isBlank() ? baselineVersionId + ":" + candidateVersionId : pairKey.strip();
        HeronArticleEvalCase existing = cases.selectOne(QueryBuilder.lambda(HeronArticleEvalCase.class)
            .eq(HeronArticleEvalCase::getDatasetVersion, datasetVersion)
            .eq(HeronArticleEvalCase::getPairKey, key).build());
        if (existing != null) return existing;
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        HeronArticleEvalCase row = new HeronArticleEvalCase();
        row.setId(IdUtil.getSnowflakeNextId());
        row.setDatasetVersion(datasetVersion);
        row.setCategory(category.strip());
        row.setPairKey(key);
        row.setBaselineVersionId(baselineVersionId);
        row.setCandidateVersionId(candidateVersionId);
        row.setBlindLabel("UNLABELED");
        row.setHumanLabel(null);
        row.setStatus("PENDING");
        row.setCreateBy(actor);
        row.setUpdateBy(actor);
        row.setCreateTime(now);
        row.setUpdateTime(now);
        cases.insert(row);
        return row;
    }

    public List<HeronArticleEvalCase> list(String datasetVersion) {
        var query = QueryBuilder.lambda(HeronArticleEvalCase.class);
        if (datasetVersion != null && !datasetVersion.isBlank()) {
            query.eq(HeronArticleEvalCase::getDatasetVersion, datasetVersion);
        }
        return cases.selectList(query.orderByAsc(HeronArticleEvalCase::getCreateTime).build());
    }

    @Transactional(rollbackFor = Exception.class)
    public HeronArticleEvalCase label(long caseId, String preferred, JsonNode scores, String reviewer, long actor) {
        HeronArticleEvalCase row = cases.selectById(caseId);
        if (row == null) throw new HeronBusinessException(404, "article_eval_case_not_found", "评测样本不存在");
        String verdict = preferred == null ? "" : preferred.strip().toUpperCase();
        if (!PREFERRED.contains(verdict)) {
            throw new HeronBusinessException(400, "article_eval_label", "偏好只能是 BASELINE/CANDIDATE/ALTERNATE/TIE");
        }
        if (reviewer == null || reviewer.isBlank()) throw new HeronBusinessException(400, "article_eval_reviewer", "评审人不能为空");
        if (scores != null && !scores.isObject()) throw new HeronBusinessException(400, "article_eval_scores", "评分必须是对象");
        var human = JSON.createObjectNode().put("preferred", verdict).put("reviewer", reviewer.strip());
        if (scores != null) human.set("scores", scores);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        row.setBlindLabel(verdict);
        row.setHumanLabel(human.toString());
        row.setStatus("LABELED");
        row.setUpdateBy(actor);
        row.setUpdateTime(now);
        cases.updateById(row);
        HeronArticleEvalResult result = new HeronArticleEvalResult();
        result.setId(IdUtil.getSnowflakeNextId());
        result.setCaseId(caseId);
        result.setEvaluator(reviewer.strip());
        result.setResultJson(human.toString());
        result.setCreatedAt(now);
        result.setCreateBy(actor);
        result.setUpdateBy(actor);
        result.setCreateTime(now);
        result.setUpdateTime(now);
        results.insert(result);
        return row;
    }

    @Transactional(rollbackFor = Exception.class)
    public HeronArticleEvalResult addModelResult(long caseId, String evaluator, JsonNode resultJson, long actor) {
        if (cases.selectById(caseId) == null) throw new HeronBusinessException(404, "article_eval_case_not_found", "评测样本不存在");
        if (evaluator == null || evaluator.isBlank() || resultJson == null || !resultJson.isObject()) {
            throw new HeronBusinessException(400, "article_eval_result", "评测器与 JSON 结果不能为空");
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        HeronArticleEvalResult result = new HeronArticleEvalResult();
        result.setId(IdUtil.getSnowflakeNextId());
        result.setCaseId(caseId);
        result.setEvaluator(evaluator.strip());
        result.setResultJson(resultJson.toString());
        result.setCreatedAt(now);
        result.setCreateBy(actor);
        result.setUpdateBy(actor);
        result.setCreateTime(now);
        result.setUpdateTime(now);
        results.insert(result);
        return result;
    }

    public Summary summary(String datasetVersion) {
        List<HeronArticleEvalCase> rows = list(datasetVersion);
        int baseline = 0, candidate = 0, tie = 0, pending = 0;
        for (HeronArticleEvalCase row : rows) {
            switch (row.getBlindLabel() == null ? "UNLABELED" : row.getBlindLabel()) {
                case "BASELINE" -> baseline++;
                case "CANDIDATE" -> candidate++;
                case "TIE" -> tie++;
                default -> pending++;
            }
        }
        int labeled = baseline + candidate + tie;
        double candidateWinRate = baseline + candidate == 0 ? 0 : (double) candidate / (baseline + candidate);
        return new Summary(datasetVersion, rows.size(), labeled, pending, baseline, candidate, tie, candidateWinRate,
            labeled < 20 ? "INSUFFICIENT_SAMPLE" : "DESCRIPTIVE_ONLY");
    }

    public record Summary(String datasetVersion, int total, int labeled, int pending, int baselineWins,
                          int candidateWins, int ties, double candidateWinRate, String confidence) {
    }
}
