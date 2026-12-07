package org.dromara.heron.domain;

import org.dromara.common.core.utils.StringUtils;

/**
 * 产出物中冻结的账号画像引用：只带身份、版本与内容哈希，不复制画像正文。
 *
 * <p>制作单 / 稿件计划序列化此引用；后续画像改版只影响新 Decision / 新 Run，
 * 已冻结产出物仍指向当时那一版。
 */
public record AccountProfileRef(String accountId, String version, String contentHash) {

    public AccountProfileRef {
        accountId = StringUtils.isBlank(accountId) ? null : accountId.strip();
        version = StringUtils.isBlank(version) ? null : version.strip();
        contentHash = StringUtils.isBlank(contentHash) ? null : contentHash.strip();
    }

    /** 没有任何可冻结身份时返回 null，旧产出物不写该键。 */
    public static AccountProfileRef of(String accountId, String version, String contentHash) {
        AccountProfileRef ref = new AccountProfileRef(accountId, version, contentHash);
        return ref.accountId() == null && ref.version() == null && ref.contentHash() == null ? null : ref;
    }

    public boolean isBlank() {
        return accountId == null && version == null && contentHash == null;
    }
}
