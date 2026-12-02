package org.dromara.heron.domain.bo;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

/** 人工调和字段。允许部分保存，四项叙事说明在上架时才要求齐全。 */
public record ReferenceCardDraftBo(
    @Size(max = 240) String useCase,
    @Size(max = 1000) String firstView,
    @Size(max = 1000) String keyChange,
    @Size(max = 1000) String pitfalls,
    @PositiveOrZero @Max(86400000) Integer startMs,
    @PositiveOrZero @Max(86400000) Integer endMs,
    @Size(max = 242) String relatedCardId) {
}
