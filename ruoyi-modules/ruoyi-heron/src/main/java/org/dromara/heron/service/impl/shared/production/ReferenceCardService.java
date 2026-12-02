package org.dromara.heron.service.impl.shared.production;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronReferenceCard;
import org.dromara.heron.mapper.HeronReferenceCardMapper;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.Map;

/** 读取导演可用的参考卡；同一任务的分镜导演与镜头工具共用一份快照。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReferenceCardService {

    private static final String ADAPTED = "adapted";
    private final HeronReferenceCardMapper mapper;

    /** 可发送给导演的标题与正文。 */
    public record Card(String title, String body) { }

    /**
     * @return 旧货架卡及已调和、正文非空的卡，按工具 ID 索引；下架、软删与新 raw 卡不会返回
     */
    public Map<String, Card> loadShelf() {
        var query = QueryBuilder.lambda(HeronReferenceCard.class).build()
            .select(HeronReferenceCard::getId, HeronReferenceCard::getLegacyCardId, HeronReferenceCard::getTitle,
                HeronReferenceCard::getStatus, HeronReferenceCard::getRawBody, HeronReferenceCard::getAdaptedBody)
            .in(HeronReferenceCard::getStatus, "raw", ADAPTED)
            .and(visible -> visible.isNotNull(HeronReferenceCard::getLegacyCardId)
                .or(adapted -> adapted.eq(HeronReferenceCard::getStatus, ADAPTED)
                    .isNotNull(HeronReferenceCard::getAdaptedBody)));
        Map<String, Card> cards = new HashMap<>();
        try {
            for (HeronReferenceCard row : mapper.selectList(query)) {
                String legacyId = row.getLegacyCardId();
                boolean adapted = ADAPTED.equals(row.getStatus()) && row.getAdaptedBody() != null
                    && !row.getAdaptedBody().isBlank();
                if (legacyId != null || adapted) {
                    String id = legacyId == null ? "reference-card/" + row.getId() : legacyId;
                    cards.put(id, new Card(row.getTitle(), adapted ? row.getAdaptedBody() : row.getRawBody()));
                }
            }
        } catch (DataAccessException e) {
            log.warn("数据库参考卡货架读取失败 table=heron_reference_card", e);
            throw new HeronBusinessException(503, "reference_cards_unavailable", "数据库参考卡货架无法读取", e);
        }
        if (cards.isEmpty()) {
            log.warn("数据库参考卡货架无可用卡 table=heron_reference_card，请先导入旧货架或调和参考卡");
        }
        return Map.copyOf(cards);
    }
}
