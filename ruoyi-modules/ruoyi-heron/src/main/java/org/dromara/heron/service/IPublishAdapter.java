package org.dromara.heron.service;

import org.dromara.heron.domain.PublishReceipt;
import org.dromara.heron.domain.PublishRequest;

/** 发布出口。失败必须抛异常并带原因，不返回半份回执。 */
public interface IPublishAdapter {
    /** 回执来源标识，落 heron_video_version.publish_source。 */
    String source();

    /** 上传前冻结目标账号；未使用账号的适配器可留空。 */
    default String account() { return null; }

    /** 创建发布尝试前检查出口配置；不可用时抛出带配置原因的异常。 */
    default void validate() { }

    /**
     * 执行一次发布。
     *
     * <p>失败必须抛异常并带原因，不返回半份回执；外部结果无法确认时由调用方按 unknown 收口。
     */
    PublishReceipt publish(PublishRequest request);
}
