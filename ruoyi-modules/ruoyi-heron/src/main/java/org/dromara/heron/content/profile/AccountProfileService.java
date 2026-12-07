package org.dromara.heron.content.profile;

import cn.hutool.crypto.digest.DigestUtil;
import lombok.RequiredArgsConstructor;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.domain.AccountProfileSnapshot;
import org.dromara.heron.domain.HeronContentAccountProfile;
import org.dromara.heron.persistence.mapper.HeronContentAccountProfileMapper;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 账号画像解析与哈希服务。
 *
 * <p>解析结果是不可变 {@link AccountProfileSnapshot}：消费方在一次 Run / 一次制作单内
 * 持有同一个快照，画像后续改版不会改写已冻结的提示词或制作单。
 *
 * <p>内容哈希按规范化内容计算：字段名排序稳定、列表顺序沿用落库顺序，不含时间戳、
 * 创建人等易变字段；同内容重算得到同一哈希，同账号不同版本内容不同则哈希不同。
 */
@Service
@RequiredArgsConstructor
public class AccountProfileService {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final HeronContentAccountProfileMapper profiles;

    /**
     * 解析指定账号的画像快照。
     *
     * @param accountId 账号别名；空值返回 null（降级为旧行为）
     * @param version   冻结版本号；为空取当前 ACTIVE 最新版本，非空时只按该版本解析
     * @return 不可变快照；账号无画像、指定版本不存在或解析失败时返回 null
     */
    public AccountProfileSnapshot resolve(String accountId, String version) {
        if (accountId == null || accountId.isBlank()) {
            return null;
        }
        HeronContentAccountProfile row;
        if (version != null && !version.isBlank()) {
            row = profiles.selectOne(QueryBuilder.lambda(HeronContentAccountProfile.class)
                .eq(HeronContentAccountProfile::getAccountId, accountId)
                .eq(HeronContentAccountProfile::getVersion, version).build());
        } else {
            row = profiles.selectOne(QueryBuilder.lambda(HeronContentAccountProfile.class)
                .eq(HeronContentAccountProfile::getAccountId, accountId)
                .eq(HeronContentAccountProfile::getStatus, HeronContentAccountProfile.STATUS_ACTIVE)
                .orderByDesc(HeronContentAccountProfile::getCreateTime).last("LIMIT 1").build());
        }
        return toSnapshot(row);
    }

    /** 解析当前 ACTIVE 版本；等价于 {@code resolve(accountId, null)}。 */
    public AccountProfileSnapshot resolveActive(String accountId) {
        return resolve(accountId, null);
    }

    /**
     * 计算快照的确定性内容哈希。独立可见，便于在构造快照时复核落库哈希。
     *
     * <p>哈希输入只含画像内容字段；状态、语料产物引用、时间戳与创建人不参与。
     */
    public static String contentHash(AccountProfileSnapshot snapshot) {
        if (snapshot == null) {
            return null;
        }
        Map<String, Object> canonical = new TreeMap<>();
        canonical.put("accountId", snapshot.accountId());
        canonical.put("version", snapshot.version());
        canonical.put("platforms", snapshot.platforms());
        canonical.put("audience", snapshot.audience());
        canonical.put("topics", snapshot.topics());
        canonical.put("voice", snapshot.voice());
        canonical.put("redLines", snapshot.redLines());
        canonical.put("visualIdentity", snapshot.visualIdentity());
        canonical.put("successfulPatterns", snapshot.successfulPatterns());
        canonical.put("negativeExamples", snapshot.negativeExamples());
        String canonicalJson = JSON.writeValueAsString(canonical);
        return DigestUtil.sha256Hex(canonicalJson.getBytes(StandardCharsets.UTF_8));
    }

    private AccountProfileSnapshot toSnapshot(HeronContentAccountProfile row) {
        if (row == null) {
            return null;
        }
        AccountProfileSnapshot snapshot = new AccountProfileSnapshot(
            row.getAccountId(), row.getVersion(), row.getStatus(),
            parseList(row.getPlatformsJson()), row.getAudience(), parseList(row.getTopicsJson()),
            row.getVoice(), parseList(row.getRedLinesJson()), row.getVisualIdentity(),
            parseList(row.getSuccessfulPatternsJson()), parseList(row.getNegativeExamplesJson()),
            row.getContentHash(), row.getPositiveCorpusArtifactId(), row.getNegativeCorpusArtifactId());
        String hash = snapshot.contentHash();
        if (hash == null || hash.isBlank()) {
            hash = contentHash(snapshot);
        }
        return new AccountProfileSnapshot(
            snapshot.accountId(), snapshot.version(), snapshot.status(),
            snapshot.platforms(), snapshot.audience(), snapshot.topics(), snapshot.voice(),
            snapshot.redLines(), snapshot.visualIdentity(), snapshot.successfulPatterns(),
            snapshot.negativeExamples(), hash,
            snapshot.positiveCorpusArtifactId(), snapshot.negativeCorpusArtifactId());
    }

    private static List<String> parseList(String json) {
        List<String> values = new ArrayList<>();
        if (json == null || json.isBlank()) {
            return values;
        }
        try {
            JsonNode node = JSON.readTree(json);
            if (node != null && node.isArray()) {
                node.forEach(item -> {
                    String text = item == null ? null : item.asString("");
                    if (text != null && !text.isBlank()) {
                        values.add(text.strip());
                    }
                });
            }
        } catch (RuntimeException ignored) {
            // 坏 JSON 按空列表处理：画像缺省不阻断创作，降级为无该约束。
        }
        return values;
    }
}
