package org.dromara.heron.domain.bo;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;

import java.io.Serializable;

/** 人工确认将指定冻结包提交给本地沙箱账号。 */
public record ArticleSandboxSubmitBo(@NotNull @Positive Long bundleId,
                                     @NotNull @Pattern(regexp = "[0-9a-f]{64}") String bundleSha256,
                                     @NotNull @Pattern(regexp = "[a-z][a-z0-9-]{0,63}") String account,
                                     @NotNull @Positive Long sourceId,
                                     @NotNull @Pattern(regexp = "[a-z0-9][a-z0-9:_-]{0,79}") String slotKey) implements Serializable { }
