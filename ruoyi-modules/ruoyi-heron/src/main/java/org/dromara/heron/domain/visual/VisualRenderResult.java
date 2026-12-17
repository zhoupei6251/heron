package org.dromara.heron.domain.visual;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 一次程序化渲染的产物（PNG、SVG 源、溯源、尺寸与 manifest）。
 *
 * @param png        PNG 字节，构造与读取均做防御拷贝
 * @param svg        SVG 源文本
 * @param provenance 溯源信息
 * @param width      图像宽度（像素）
 * @param height     图像高度（像素）
 * @param manifest   渲染器 manifest，null 归一为空 Map 并做防御拷贝
 */
public record VisualRenderResult(byte[] png, String svg, VisualProvenance provenance, int width, int height,
                                 Map<String, Object> manifest) {

    /** png 与 manifest 都在入口做防御拷贝，避免调用方后续修改污染结果。 */
    public VisualRenderResult {
        png = png == null ? null : png.clone();
        manifest = manifest == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(manifest));
    }

    /**
     * @return PNG 字节的防御拷贝（原始为 null 时返回 null）
     */
    @Override
    public byte[] png() {
        return png == null ? null : png.clone();
    }
}
