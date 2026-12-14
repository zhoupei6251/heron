package org.dromara.heron.domain.bo;

import java.io.Serializable;

/**
 * 核对必须绑定具体尝试和视频；确认已发布时提供平台回执，确认未发布时先停止上传。
 *
 * <p>字段校验在服务端完成：decision 只接受 published / not_published，reason 必填且不超过 1000 字。
 *
 * @param decision      核对结论：published 已发布 / not_published 未发布
 * @param videoSha256   本次尝试的成片 SHA-256，必须与尝试记录一致
 * @param reason        核对理由，必填
 * @param uploadStopped 是否已确认上传停止；not_published 时必须为 true
 * @param receipt       published 时的平台回执，not_published 时忽略
 */
public record VideoPublishResolveBo(String decision, String videoSha256, String reason,
                                   boolean uploadStopped, VideoPublishBo receipt) implements Serializable {
}
