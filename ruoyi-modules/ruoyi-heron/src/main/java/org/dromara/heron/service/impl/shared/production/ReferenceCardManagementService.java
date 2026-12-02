package org.dromara.heron.service.impl.shared.production;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.core.utils.MapstructUtils;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronReferenceCard;
import org.dromara.heron.domain.bo.ReferenceCardDraftBo;
import org.dromara.heron.domain.vo.ReferenceCardVo;
import org.dromara.heron.mapper.HeronReferenceCardMapper;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 人工调和和上架入口；草稿字段、已上架正文与原文分别保存。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReferenceCardManagementService {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String RAW = "raw";
    private static final String ADAPTED = "adapted";
    private static final String RETIRED = "retired";
    private final HeronReferenceCardMapper mapper;
    private final ReferenceCardService shelf;

    /** 分页只查摘要，不把原文或调和内容带进列表。 */
    public PageResult<ReferenceCardVo> page(String status, String sourceRepo, String keyword, PageQuery pageQuery) {
        var query = QueryBuilder.lambda(HeronReferenceCard.class)
            .eqIfText(HeronReferenceCard::getSourceRepo, sourceRepo)
            .likeIfText(HeronReferenceCard::getTitle, keyword)
            .build()
            .select(HeronReferenceCard::getId, HeronReferenceCard::getCardKey, HeronReferenceCard::getTitle,
                HeronReferenceCard::getSourceRepo, HeronReferenceCard::getSourcePath, HeronReferenceCard::getSourceUrl,
                HeronReferenceCard::getLegacyCardId, HeronReferenceCard::getStatus, HeronReferenceCard::getVersion,
                HeronReferenceCard::getUpdateTime);
        switch (status) {
            case "" -> { }
            case "draft" -> query.eq(HeronReferenceCard::getStatus, RAW).isNull(HeronReferenceCard::getLegacyCardId);
            case "on-shelf" -> query.in(HeronReferenceCard::getStatus, RAW, ADAPTED)
                .and(q -> q.isNotNull(HeronReferenceCard::getLegacyCardId)
                    .or(adapted -> adapted.eq(HeronReferenceCard::getStatus, ADAPTED).isNotNull(HeronReferenceCard::getAdaptedBody)));
            case RETIRED -> query.eq(HeronReferenceCard::getStatus, RETIRED);
            default -> throw new HeronBusinessException(400, "reference_card_status_invalid", "无法识别的参考卡状态");
        }
        query.orderByDesc(HeronReferenceCard::getUpdateTime).orderByDesc(HeronReferenceCard::getId);
        var result = mapper.selectVoPage(pageQuery.build(), query);
        return PageResult.build(result.getRecords(), result.getTotal());
    }

    /** 详情包含原始材料和两个版本，供编辑时对照。 */
    public ReferenceCardVo.Detail detail(long id) {
        HeronReferenceCard row = get(id);
        return new ReferenceCardVo.Detail(MapstructUtils.convert(row, ReferenceCardVo.class),
            row.getRawBody(), row.getAdaptedBody(), draftOf(row));
    }

    /** 只能关联导演当前可以读取的配方。 */
    public List<ReferenceCardVo.Option> options() {
        return shelf.loadShelf().entrySet().stream().sorted(Map.Entry.comparingByKey())
            .map(e -> new ReferenceCardVo.Option(e.getKey(), e.getValue().title())).toList();
    }

    /** 保存调和稿，不改变导演读到的正文与货架状态。 */
    public void saveDraft(long id, int version, ReferenceCardDraftBo draft) {
        validateRange(draft);
        apply(update(id, version).set(HeronReferenceCard::getAdaptedFields, JSON.writeValueAsString(draft)), id, "保存调和稿");
    }

    /** 用已保存的完整草稿生成导演正文，同一次写入设置上架状态。 */
    public void shelve(long id, int version) {
        HeronReferenceCard row = get(id);
        if (row.getVersion() != version) {
            throw conflict(id, "上架");
        }
        ReferenceCardDraftBo draft = draftOf(row);
        if (draft == null || StringUtils.isBlank(draft.useCase()) || StringUtils.isBlank(draft.firstView())
            || StringUtils.isBlank(draft.keyChange()) || StringUtils.isBlank(draft.pitfalls())) {
            log.info("参考卡拒绝上架 id={}：四项调和说明未填齐", id);
            throw new HeronBusinessException(400, "reference_card_draft_incomplete", "上架前请填齐适用场景、观众初见、关键变化和误用提醒，再保存草稿");
        }
        validateRange(draft);
        String related = draft.relatedCardId();
        String self = row.getLegacyCardId() == null ? "reference-card/" + id : row.getLegacyCardId();
        if (StringUtils.isNotBlank(related) && (self.equals(related) || !shelf.loadShelf().containsKey(related))) {
            log.info("参考卡拒绝上架 id={}：关联配方无效或引用自身", id);
            throw new HeronBusinessException(400, "reference_card_related_invalid", "请选择一张其他已上架的参考卡作为关联配方");
        }
        String body = "# " + draft.useCase().strip().replaceAll("\\s+", " ") + "\n\n"
            + "## 观众先看到什么\n" + draft.firstView().strip() + "\n\n"
            + "## 哪个变化让人看懂\n" + draft.keyChange().strip() + "\n\n"
            + "## 什么时候容易用错\n" + draft.pitfalls().strip();
        if (draft.startMs() != null) {
            body += String.format(Locale.ROOT, "\n\n原片片段：%.3f–%.3f 秒", draft.startMs() / 1000.0, draft.endMs() / 1000.0);
        }
        if (StringUtils.isNotBlank(related)) {
            body += "\n\n关联配方：`" + related + "`";
        }
        apply(update(id, version).set(HeronReferenceCard::getAdaptedBody, body)
            .set(HeronReferenceCard::getStatus, ADAPTED), id, "上架");
    }

    /** 下架只改变可见状态，保留原文、草稿和最近一次上架正文。 */
    public void retire(long id, int version) {
        apply(update(id, version).in(HeronReferenceCard::getStatus, RAW, ADAPTED)
            .and(q -> q.isNotNull(HeronReferenceCard::getLegacyCardId).or().eq(HeronReferenceCard::getStatus, ADAPTED))
            .set(HeronReferenceCard::getStatus, RETIRED), id, "下架");
    }

    private HeronReferenceCard get(long id) {
        HeronReferenceCard row = mapper.selectById(id);
        if (row == null) {
            throw new HeronBusinessException(404, "reference_card_missing", "参考卡不存在：" + id);
        }
        return row;
    }

    private ReferenceCardDraftBo draftOf(HeronReferenceCard row) {
        return StringUtils.isBlank(row.getAdaptedFields()) ? null : JSON.readValue(row.getAdaptedFields(), ReferenceCardDraftBo.class);
    }

    private static void validateRange(ReferenceCardDraftBo draft) {
        Integer start = draft.startMs();
        Integer end = draft.endMs();
        if ((start == null) != (end == null) || (start != null && (start < 0 || start >= end || end > 86400000))) {
            throw new HeronBusinessException(400, "reference_card_timecode_invalid", "时间码须成对填写，且结束时间要晚于开始时间");
        }
    }

    private static LambdaUpdateWrapper<HeronReferenceCard> update(long id, int version) {
        return Wrappers.lambdaUpdate(HeronReferenceCard.class).eq(HeronReferenceCard::getId, id)
            .eq(HeronReferenceCard::getVersion, version).set(HeronReferenceCard::getVersion, version + 1);
    }

    private void apply(LambdaUpdateWrapper<HeronReferenceCard> update, long id, String operation) {
        if (mapper.update(null, update) != 1) {
            throw conflict(id, operation);
        }
        log.info("参考卡{}成功 id={}", operation, id);
    }

    private static HeronBusinessException conflict(long id, String operation) {
        log.info("参考卡{}被拒 id={}：已变更或不符合当前操作条件", operation, id);
        return new HeronBusinessException(409, "reference_card_conflict", "参考卡状态或版本已变化，请刷新后再" + operation);
    }
}
