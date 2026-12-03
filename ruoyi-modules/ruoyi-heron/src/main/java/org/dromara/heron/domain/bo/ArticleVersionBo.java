package org.dromara.heron.domain.bo;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import tools.jackson.databind.JsonNode;

import java.io.Serializable;

/**
 * 保存新草稿版本，不覆盖旧版本内容。
 *
 * @param expectedLatestVersionId 编辑时看到的最新版本；首版传空
 * @param article 草稿对象，允许尚未配图或未达到成稿要求
 */
public record ArticleVersionBo(@Positive Long expectedLatestVersionId, @NotNull JsonNode article) implements Serializable { }
