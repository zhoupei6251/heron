package org.dromara.heron.domain.bo;

import jakarta.validation.constraints.*;
import java.io.Serializable;

/**
 * 生成请求的持久幂等键与版本依据，不携带可变草稿内容。
 *
 * <p>同一 requestKey 重复提交返回原任务；同一请求键配不同 expectedRevision 会被拒绝。
 *
 * @param requestKey       幂等键，1-64 位字母、数字或 {@code . _ : -}
 * @param expectedRevision 生成所基于的草稿版本号，参与请求哈希
 */
public record VideoGenerateBo(@NotBlank @Pattern(regexp = "[a-zA-Z0-9._:-]{1,64}") String requestKey,
                             @NotNull @Positive Long expectedRevision) implements Serializable {
}
