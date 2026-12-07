package org.dromara.heron.domain;

import java.util.List;

/**
 * 账号画像的不可变解析快照：一次 Run 只解析一次，后续策划、初稿、修复与制作单
 * 都消费同一个实例，不再回查可能已改版的账号配置。
 *
 * <p>列表字段在紧凑构造器中复制为不可变副本；时间戳、创建人等易变字段不进快照。
 */
public record AccountProfileSnapshot(
    String accountId,
    String version,
    String status,
    List<String> platforms,
    String audience,
    List<String> topics,
    String voice,
    List<String> redLines,
    String visualIdentity,
    List<String> successfulPatterns,
    List<String> negativeExamples,
    String contentHash,
    Long positiveCorpusArtifactId,
    Long negativeCorpusArtifactId) {

    public AccountProfileSnapshot {
        platforms = copy(platforms);
        topics = copy(topics);
        redLines = copy(redLines);
        successfulPatterns = copy(successfulPatterns);
        negativeExamples = copy(negativeExamples);
        audience = blankToNull(audience);
        voice = blankToNull(voice);
        visualIdentity = blankToNull(visualIdentity);
    }

    private static List<String> copy(List<String> source) {
        return source == null ? List.of() : List.copyOf(source);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    /** 冻结进产出物的引用：身份、版本与内容哈希。 */
    public AccountProfileRef ref() {
        return AccountProfileRef.of(accountId, version, contentHash);
    }
}
