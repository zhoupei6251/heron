package org.dromara.heron.domain;

/**
 * 总编辑的一次发布决策，发生在任何 Run 之前。
 *
 * <p>{@code focusCandidateId} 与 {@code focusOpportunityId} 都是可选锚点：
 * 总编辑不指定时由线内编辑自己挑。放在 {@code domain} 是因为它会被
 * {@code ProductionSubmitBo} 等入口契约直接持有，不能反向依赖内容域。
 *
 * @param decision           PUBLISH 或 NO_PUBLISH
 * @param selectedLine       选中的生产线
 * @param reason             决策理由
 * @param editorialIntent    编辑意图
 * @param focusCandidateId   可选焦点候选
 * @param focusOpportunityId 可选焦点数据机会
 */
public record EditorialDecision(String decision, String selectedLine, String reason, String editorialIntent,
                                Long focusCandidateId, Long focusOpportunityId) {

    /** 老入口：没有锁定数据机会。 */
    public EditorialDecision(String decision, String selectedLine, String reason, String editorialIntent,
                             Long focusCandidateId) {
        this(decision, selectedLine, reason, editorialIntent, focusCandidateId, null);
    }

    /** true 表示今天要发（decision=PUBLISH），false 表示 NO_PUBLISH。 */
    public boolean publish() {
        return "PUBLISH".equals(decision);
    }
}
