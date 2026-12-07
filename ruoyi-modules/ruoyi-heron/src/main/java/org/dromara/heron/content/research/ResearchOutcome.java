package org.dromara.heron.content.research;

import java.util.List;

/**
 * 适配器统一产出：研究包 + 主题来源草稿 + 信号草稿。
 *
 * <p>同一来源身份重复 resolve 得到等价草稿，由写入侧按身份键幂等落库；
 * 原始载荷与定位信息保留在 {@link ArticleResearchPackage} 中可回看。
 */
public record ResearchOutcome(ArticleResearchPackage pkg, TopicSourceDraft source,
                              List<SignalDraft> signals) {

    public ResearchOutcome {
        if (pkg == null) {
            throw new IllegalArgumentException("研究包不能为空");
        }
        signals = signals == null ? List.of() : List.copyOf(signals);
    }
}
