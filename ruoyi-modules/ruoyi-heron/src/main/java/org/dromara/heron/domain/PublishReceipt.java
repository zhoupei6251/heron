package org.dromara.heron.domain;

import java.time.LocalDateTime;

/**
 * 发布回执：source 决定这条记录能不能被当成「已上平台」的证据。
 * sandbox 只证明链路通了，不证明内容已发布。
 *
 * @param workUrl     平台作品链接；命令行出口不回传链接时为 null，需人工补
 * @param account     实际发布的目标账号
 * @param publishedAt 发布时间，取调用方时钟
 * @param source      发布出口标识（sandbox / douyin-cli / youtube）
 */
public record PublishReceipt(String workUrl, String account, LocalDateTime publishedAt, String source) {
}
