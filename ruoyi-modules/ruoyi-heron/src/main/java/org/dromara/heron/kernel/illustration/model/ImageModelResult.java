package org.dromara.heron.kernel.illustration.model;

/**
 * 一次图片生成结果。
 *
 * @param image       图片字节
 * @param mediaType   图片媒体类型，如 {@code image/jpeg}
 * @param modelId     注册表模型 id
 * @param actualModel 网关实际路由到的底层模型名（如 Magpie 路由组返回的 {@code model}），未回传则等于请求模型名
 * @param seed        溯源种子；厂商不支持 seed 时回传请求值，未指定则为 null
 */
public record ImageModelResult(byte[] image, String mediaType, String modelId, String actualModel, Long seed) {

    /** 兼容旧构造：actualModel 置空。 */
    public ImageModelResult(byte[] image, String mediaType, String modelId, Long seed) {
        this(image, mediaType, modelId, null, seed);
    }
}
