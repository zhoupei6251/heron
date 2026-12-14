package org.dromara.heron.domain.bo;

import jakarta.validation.constraints.*;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 人工发布回执：链接、账号、发布时间必须绑定被发布成片的完整 SHA-256。
 *
 * @param workUrl     作品链接，须匹配当前发布出口的链接规则
 * @param account     平台账号标识，最长 120 字
 * @param publishedAt 实际发布时间，不能晚于当前时间
 * @param videoSha256 被发布 MP4 的 64 位小写 SHA-256，必须与该版本成片一致
 */
public record VideoPublishBo(@NotBlank @Size(max = 2048) String workUrl,
                            @NotBlank @Size(max = 120) String account,
                            @NotNull LocalDateTime publishedAt,
                            @NotBlank @Pattern(regexp = "[0-9a-f]{64}") String videoSha256) implements Serializable {
}
