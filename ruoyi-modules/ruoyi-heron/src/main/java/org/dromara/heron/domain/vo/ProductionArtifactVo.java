package org.dromara.heron.domain.vo;

/**
 * 内部产物描述，storageKey 不对外暴露。
 *
 * @param artifactId 产物标识，如 mp4 / contact_sheet
 * @param kind       产物类型
 * @param storageKey 存储定位，仅内部使用
 * @param bytes      字节数
 * @param sha256     内容指纹
 * @param mediaType  内容类型
 */
public record ProductionArtifactVo(String artifactId, String kind, String storageKey,
                                   long bytes, String sha256, String mediaType) {
}
