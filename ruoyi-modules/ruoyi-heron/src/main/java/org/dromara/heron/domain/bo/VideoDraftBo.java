package org.dromara.heron.domain.bo;

import io.github.linpeilie.annotations.AutoMapper;
import org.dromara.heron.domain.HeronNewsWork;
import jakarta.validation.constraints.*;
import java.io.Serializable;

/**
 * 以 expectedRevision 保存下一版草稿，不接收 owner 或任务指针。
 *
 * @param expectedRevision 客户端持有的草稿版本号；保存成功后 revision+1，不一致返回 409 revision_conflict
 * @param title            标题，入库前 strip
 * @param draft            草稿正文，入库前统一换行
 * @param templateKey      模板标识，仅允许字母、数字、下划线、连字符，1-80 位
 * @param voiceKey         声音标识，仅允许字母、数字、下划线、连字符，1-80 位
 */
@AutoMapper(target = HeronNewsWork.class, reverseConvertGenerate = false)
public record VideoDraftBo(@NotNull @Positive Long expectedRevision,
                          @NotBlank @Size(max = 200) String title,
                          @NotBlank @Size(max = 16000) String draft,
                          @NotBlank @Pattern(regexp = "[a-zA-Z0-9_-]{1,80}") String templateKey,
                          @NotBlank @Pattern(regexp = "[a-zA-Z0-9_-]{1,80}") String voiceKey) implements Serializable {
}
