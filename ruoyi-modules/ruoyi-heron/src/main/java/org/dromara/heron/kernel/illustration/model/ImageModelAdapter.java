package org.dromara.heron.kernel.illustration.model;

import java.util.Set;

/**
 * 图片模型厂商适配器：只管鉴权、请求/响应格式与错误归一化，不承载业务线语义。
 *
 * <p>一个厂商一个实现；模型注册表校验能力声明，网关按模型选择适配器。
 * 请求形状、成本口径与后处理和文本模型不同，因此不与文本侧共用生成接口。
 */
public interface ImageModelAdapter {

    /** 厂商键，对应模型定义里的 {@code vendor} 字段。 */
    String vendor();

    /** 凭据是否已配置；未配置时厂商整组不可用，不抛异常。 */
    boolean configured();

    /**
     * 调用厂商生成图片；失败归一化为 {@code HeronBusinessException}，不重试。
     *
     * @param request 模型定义、提示词、步数与输出格式
     * @return 图片字节与回传的模型/seed 溯源信息
     */
    ImageModelResult generate(ImageModelRequest request);

    /** 适配器支持的输出格式集合；注册表据此校验模型能力声明。 */
    default Set<String> supportedOutputFormats() {
        return Set.of("jpeg");
    }

    /** 适配器支持的步数上限；模型声明超过此值即启动失败。 */
    default int maxSteps() {
        return 8;
    }

    /** 是否支持参考图输入；模型声明参考图能力而适配器不支持时启动失败。 */
    default boolean supportsReferenceImage() {
        return false;
    }
}
