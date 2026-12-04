package org.dromara.heron.domain.bo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.io.Serializable;

/**
 * 把编辑过的中间稿导入为新版本，不覆盖旧版本内容。
 *
 * @param expectedLatestVersionId 编辑时看到的最新版本；首版传空
 * @param coverAssetId 封面图片 ID；留空沿用上一版封面，没有历史版本时退回首张配图
 * @param markdown 从文章包取出的 article.md，允许尚未达到成稿要求
 */
public record ArticleMarkdownBo(@Positive Long expectedLatestVersionId,
                                String coverAssetId,
                                @NotBlank @Size(max = 65536) String markdown) implements Serializable { }
