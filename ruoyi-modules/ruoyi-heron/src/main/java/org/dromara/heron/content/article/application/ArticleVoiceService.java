package org.dromara.heron.content.article.application;

import cn.hutool.core.util.IdUtil;
import lombok.RequiredArgsConstructor;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.domain.HeronArticleVoiceProfile;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.persistence.mapper.HeronArticleVoiceProfileMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

/** 账号文风：规则、正负例与版本；不复制原文句子，不伪造经历。 */
@Service
@RequiredArgsConstructor
public class ArticleVoiceService {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final HeronArticleVoiceProfileMapper profiles;

    @Transactional(rollbackFor = Exception.class)
    public HeronArticleVoiceProfile save(String accountId, String version, JsonNode rules,
                                         Long positiveArtifactId, Long negativeArtifactId, long actor) {
        if (accountId == null || !accountId.matches("[a-z][a-z0-9-]{0,63}")) {
            throw new HeronBusinessException(400, "article_voice_account", "账号别名不合法");
        }
        if (version == null || !version.matches("[a-z0-9][a-z0-9._-]{0,31}")) {
            throw new HeronBusinessException(400, "article_voice_version", "文风版本不合法");
        }
        if (rules == null || !rules.isObject()) {
            throw new HeronBusinessException(400, "article_voice_rules", "文风规则必须是 JSON 对象");
        }
        HeronArticleVoiceProfile existing = profiles.selectOne(QueryBuilder.lambda(HeronArticleVoiceProfile.class)
            .eq(HeronArticleVoiceProfile::getAccountId, accountId)
            .eq(HeronArticleVoiceProfile::getVersion, version).build());
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        if (existing != null) {
            existing.setRulesJson(rules.toString());
            existing.setPositiveCorpusArtifactId(positiveArtifactId);
            existing.setNegativeCorpusArtifactId(negativeArtifactId);
            existing.setUpdateBy(actor);
            existing.setUpdateTime(now);
            profiles.updateById(existing);
            return existing;
        }
        List<HeronArticleVoiceProfile> active = profiles.selectList(QueryBuilder.lambda(HeronArticleVoiceProfile.class)
            .eq(HeronArticleVoiceProfile::getAccountId, accountId)
            .eq(HeronArticleVoiceProfile::getStatus, "ACTIVE").build());
        for (HeronArticleVoiceProfile profile : active) {
            profile.setStatus("ARCHIVED");
            profile.setUpdateBy(actor);
            profile.setUpdateTime(now);
            profiles.updateById(profile);
        }
        HeronArticleVoiceProfile row = new HeronArticleVoiceProfile();
        row.setId(IdUtil.getSnowflakeNextId());
        row.setAccountId(accountId);
        row.setVersion(version);
        row.setPositiveCorpusArtifactId(positiveArtifactId);
        row.setNegativeCorpusArtifactId(negativeArtifactId);
        row.setRulesJson(rules.toString());
        row.setStatus("ACTIVE");
        row.setCreateBy(actor);
        row.setUpdateBy(actor);
        row.setCreateTime(now);
        row.setUpdateTime(now);
        profiles.insert(row);
        return row;
    }

    public HeronArticleVoiceProfile active(String accountId) {
        if (accountId == null) return null;
        return profiles.selectOne(QueryBuilder.lambda(HeronArticleVoiceProfile.class)
            .eq(HeronArticleVoiceProfile::getAccountId, accountId)
            .eq(HeronArticleVoiceProfile::getStatus, "ACTIVE")
            .orderByDesc(HeronArticleVoiceProfile::getCreateTime).last("LIMIT 1").build());
    }

    public String promptFor(String accountId) {
        HeronArticleVoiceProfile profile = active(accountId);
        if (profile == null) return "";
        try {
            JsonNode rules = JSON.readTree(profile.getRulesJson());
            String prompt = rules.path("prompt").asString("");
            if (!prompt.isBlank()) return prompt;
            return "账号文风 " + profile.getVersion() + "：句长和段落节奏自然变化；不复制样例句子；没有真实经历时不写亲历。";
        } catch (RuntimeException e) {
            return "";
        }
    }

    public List<HeronArticleVoiceProfile> list(String accountId) {
        var query = QueryBuilder.lambda(HeronArticleVoiceProfile.class);
        if (accountId != null && !accountId.isBlank()) query.eq(HeronArticleVoiceProfile::getAccountId, accountId);
        return profiles.selectList(query.orderByDesc(HeronArticleVoiceProfile::getCreateTime).build());
    }
}
