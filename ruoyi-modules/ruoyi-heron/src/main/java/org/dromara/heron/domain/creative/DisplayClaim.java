package org.dromara.heron.domain.creative;

import java.util.List;

/** 屏上可核对的主张：字幕数字、年份或配方读数终值，须能追到冻结事实。 */
public record DisplayClaim(String claimId, String shotId, String kind, String literal,
                         List<String> factRefs, List<String> evidenceIds) {
    public static final String KIND_CAPTION_NUMBER = "caption_number";
    public static final String KIND_CAPTION_YEAR = "caption_year";
    public static final String KIND_CAPTION_QUOTE = "caption_quote";
    public static final String KIND_RECIPE_READOUT = "recipe_readout";

    public DisplayClaim {
        factRefs = factRefs == null ? List.of() : List.copyOf(factRefs);
        evidenceIds = evidenceIds == null ? List.of() : List.copyOf(evidenceIds);
    }
}
