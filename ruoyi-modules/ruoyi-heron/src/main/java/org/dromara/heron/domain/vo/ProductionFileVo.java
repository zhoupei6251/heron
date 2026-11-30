package org.dromara.heron.domain.vo;

/**
 * 对外文件描述，不含存储路径。
 *
 * @param artifactId 产物标识，如 mp4 / contact_sheet
 * @param kind       产物类型
 * @param bytes      字节数
 * @param sha256     内容指纹
 * @param mediaType  内容类型
 * @param available  文件当前是否仍可取；版本已清理或文件缺失时为 false
 */
public record ProductionFileVo(String artifactId, String kind, long bytes,
                               String sha256, String mediaType, boolean available) {
}
