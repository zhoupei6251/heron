package org.dromara.heron.domain.bo;

import jakarta.validation.constraints.*;
import java.io.Serializable;

/**
 * 人工审核与确认发布共用；审核必须绑定联络表与 MP4 两个完整 SHA-256。
 *
 * @param decision      审核结论：approved / rejected
 * @param contactSha256 联络表产物的 64 位小写 SHA-256
 * @param videoSha256   MP4 产物的 64 位小写 SHA-256
 * @param reason        审核理由，最长 1000 字；rejected 时必填
 */
public record VideoReviewBo(@NotBlank @Pattern(regexp = "approved|rejected") String decision,
                           @NotBlank @Pattern(regexp = "[0-9a-f]{64}") String contactSha256,
                           @NotBlank @Pattern(regexp = "[0-9a-f]{64}") String videoSha256,
                           @Size(max = 1000) String reason) implements Serializable {
}
