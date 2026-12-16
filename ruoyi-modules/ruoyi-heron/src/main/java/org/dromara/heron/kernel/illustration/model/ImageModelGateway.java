package org.dromara.heron.kernel.illustration.model;

import org.dromara.heron.domain.HeronBusinessException;
import org.springframework.stereotype.Service;

/**
 * 图片模型调用入口：按注册表校验模型、选厂商适配器后调用，失败直接抛出，不重试也不静默降级。
 *
 * <p>降级到链里下一个模型由调用方（如文章线生成链）决定并逐跳记日志；这里只负责一次确定的调用。
 */
@Service
public class ImageModelGateway {

    private final ModelRegistry registry;

    public ImageModelGateway(ModelRegistry registry) {
        this.registry = registry;
    }

    /**
     * 按模型 id 生成一张图片。
     *
     * @param modelId 注册表模型 id
     * @param prompt  提示词
     * @param seed    溯源种子，可空
     * @return 生成结果
     * @throws HeronBusinessException 400 {@code article_image_input} 未登记模型；503 {@code illustration_model_unavailable}
     *         厂商未配置凭据；其余为适配器归一化后的上游错误
     * @throws IllegalStateException 模型未启用（或适配器意外缺失）
     */
    public ImageModelResult generate(String modelId, String prompt, Long seed) {
        IllustrationModelSpec spec = registry.require(modelId);
        if (!spec.enabled()) {
            throw new IllegalStateException("插画模型未启用：" + spec.id());
        }
        ImageModelAdapter adapter = registry.adapter(spec.vendor());
        if (adapter == null) {
            throw new IllegalStateException("插画模型 " + spec.id() + " 的厂商适配器不存在：" + spec.vendor());
        }
        if (!adapter.configured()) {
            throw new HeronBusinessException(503, "illustration_model_unavailable",
                "插画模型 " + spec.id() + " 的厂商 " + spec.vendor() + " 未配置凭据");
        }
        // spec 不单独声明默认步数，steps 传 null 交给厂商默认（Schnell 默认 4）；输出格式取声明集合里字典序第一项。
        String outputFormat = spec.capabilities().outputFormats() == null ? null
            : spec.capabilities().outputFormats().stream().sorted().findFirst().orElse(null);
        ImageModelRequest request = new ImageModelRequest(spec.id(), spec.model(), prompt, null, outputFormat, seed);
        return adapter.generate(request);
    }
}
