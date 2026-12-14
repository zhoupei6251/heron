package org.dromara.heron.domain.bo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.io.Serializable;

/**
 * 补回作品链接：命令行发布不回传链接，人从抖音后台复制一次填进来。
 *
 * @param workUrl 抖音作品链接；只允许补在 douyin-cli 来源且尚无链接的版本
 */
public record VideoPublishUrlBo(@NotBlank @Size(max = 2048) String workUrl) implements Serializable {
}
