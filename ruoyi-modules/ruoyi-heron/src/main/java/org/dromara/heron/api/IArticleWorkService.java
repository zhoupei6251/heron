package org.dromara.heron.api;

import org.dromara.common.core.domain.PageResult;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.heron.domain.bo.ArticleMarkdownBo;
import org.dromara.heron.domain.bo.ArticleReviewBo;
import org.dromara.heron.domain.bo.ArticleVersionBo;
import org.dromara.heron.domain.vo.ArticleVersionVo;
import org.dromara.heron.domain.vo.ArticleWorkVo;

/** 图文工作单、独立稿件版本与沙箱审稿。 */
public interface IArticleWorkService {
    /** 从候选建单；已有工作单只对有权查看的人返回。 */
    ArticleWorkVo create(long candidateId);

    /** 读取工作单及其最新版本 ID。 */
    ArticleWorkVo get(long workId);

    /** 分页查询版本历史，不返回正文。 */
    PageResult<ArticleVersionVo> history(long workId, PageQuery pageQuery);

    /** 读取指定工作单下的一版冻结稿件。 */
    ArticleVersionVo version(long workId, long versionId);

    /** 将编辑内容保存为一个新版本，旧版本不覆写。 */
    ArticleVersionVo saveVersion(long workId, ArticleVersionBo bo);

    /** 把编辑过的中间稿解析为新版本；封面留空时沿用上一版。 */
    ArticleVersionVo importMarkdown(long workId, ArticleMarkdownBo bo);

    /** 对当前稿件指纹记录人工沙箱结论，不发起外部发布。 */
    ArticleVersionVo review(long workId, long versionId, ArticleReviewBo bo);
}
