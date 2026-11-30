package org.dromara.heron.domain.bo;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Builder;

import java.io.Serializable;
import java.util.List;

/**
 * 场景选材需求；sceneNumber 用于映射既有 sceneN_image 模板变量。
 *
 * @param sceneId     场景 ID，仅允许 1-250 个 ASCII 字母、数字或 {@code _ . : # [ ] -}
 * @param sceneNumber 场景序号，1-99，对应模板变量 sceneN_image 中的 N
 * @param sceneType   场景类型；只有 IMAGE 场景参与选材，其它类型退回纯文字
 * @param assetId     显式指定的素材；优先于 sourceUrl，非正数拒绝
 * @param orientation 期望方向 PORTRAIT / LANDSCAPE / SQUARE；空表示不限
 * @param keywords    场景关键词；全部命中素材 tags 才算匹配，空表示不限
 * @param sourceUrl   稿件中的素材地址，按已登记素材的 OSS URL 反查；查不到退回纯文字
 */
@Builder
public record MediaAssetSelectionBo(
    @NotBlank(message = "场景 ID 不能为空")
    @Pattern(regexp = MediaAssetSelectionBo.SCENE_ID_PATTERN, message = "场景 ID 仅允许 1-250 个 ASCII 字母、数字或 _ . : # [ ] -")
    String sceneId,
    @NotNull(message = "场景序号不能为空") @Min(value = 1, message = "场景序号必须大于 0")
    @Max(value = 99, message = "场景序号不能超过 99") Integer sceneNumber,
    @NotBlank(message = "场景类型不能为空") String sceneType,
    Long assetId,
    String orientation,
    @Size(max = 20, message = "场景关键词不能超过 20 个") List<String> keywords,
    String sourceUrl
) implements Serializable {

    /** 250 + Gate 的 scene: 前缀 6 字符，合计不超过现有 checks 的 256 字符上限。 */
    public static final String SCENE_ID_PATTERN = "[a-zA-Z0-9_.:#\\[\\]-]{1,250}";

    /** 省去 sourceUrl 的便捷构造，用于不按稿件地址反查素材的调用方。 */
    public MediaAssetSelectionBo(String sceneId, Integer sceneNumber, String sceneType, Long assetId,
                                 String orientation, List<String> keywords) {
        this(sceneId, sceneNumber, sceneType, assetId, orientation, keywords, null);
    }

    /** 关键词统一去空、去 null；null 归一为空列表，避免下游重复判空。 */
    public MediaAssetSelectionBo {
        keywords = keywords == null ? List.of() : keywords.stream()
            .filter(item -> item != null && !item.isBlank()).toList();
    }
}
