package org.dromara.heron.article.image;

import java.net.URI;
import java.util.List;

/**
 * 一个图源的检索与回查能力。缓存、请求头、地址闸、下载与图片格式校验统一在
 * {@link ArticleImageSources} 里，实现只负责解析自己图库的响应。
 *
 * <p>新增图库（含国内图库、AI 生图）时只实现本接口并登记到图源链，不改写作与审核流程。
 */
interface ImageSourceProvider {

    /** 图源键，与配置里的图源链、候选里的 provider 字段同名。 */
    String key();

    /** 是否具备调用条件（主要是 API Key）。为 false 时不允许出现在图源链里。 */
    boolean configured();

    /**
     * 检索候选：只返回元信息，不下载图片。
     *
     * @param query 1–120 字的单行检索词；调用方已做长度与字符校验
     * @return 通过本图源许可白名单的候选；没有结果返回空列表
     */
    List<ArticleImageSources.Candidate> search(String query);

    /**
     * 按 ID 回查作者、许可与文件身份，核验通过后再下载。
     *
     * @param id 本图源的图片 ID
     * @return 核验并下载成功的图片
     */
    ArticleImageSources.VerifiedImage load(String id);

    /** 发布与导出显示用的来源名。 */
    default String label() {
        return switch (key()) {
            case "pexels" -> "Pexels";
            case "pixabay" -> "Pixabay";
            default -> "Wikimedia Commons";
        };
    }
}
