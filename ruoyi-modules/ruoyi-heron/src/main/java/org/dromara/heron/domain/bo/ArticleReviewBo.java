package org.dromara.heron.domain.bo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.io.Serializable;

/**
 * 人工录入沙箱审稿结论，不授权发布。
 *
 * @param contentSha256 审稿人看到的稿件的完整 SHA-256
 * @param decision approved 或 rejected
 * @param reason 审稿理由，驳回时必填
 */
public record ArticleReviewBo(@NotBlank @Pattern(regexp = "[0-9a-f]{64}") String contentSha256,
                              @NotBlank @Pattern(regexp = "approved|rejected") String decision,
                              @Size(max = 1000) String reason) implements Serializable { }
