package org.dromara.heron.service.impl.shared.production;

import cn.hutool.core.util.IdUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronReferenceCard;
import org.dromara.heron.domain.HeronTrendVideo;
import org.dromara.heron.domain.TrendTechniqueCard;
import org.dromara.heron.mapper.HeronReferenceCardMapper;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** 归档学习草稿并读取导演可用的参考卡；同一生产任务共用一份货架快照。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReferenceCardService {

    private static final String RAW = "raw";
    private static final String ADAPTED = "adapted";
    private static final String TREND_SOURCE = "trend-learn";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final HeronReferenceCardMapper mapper;

    /**
     * 按平台作品身份归档一张学习草稿。重试只确认已有记录，保留其正文与调和状态。
     *
     * @param video 已拆解的来源视频，含原片 OSS 指针
     * @param technique 已校验的学习结果
     * @param rawOssKeys 原始拆解产物名到 OSS 键；具体时间码以拆解产物为准
     */
    public void archiveTrendTechnique(HeronTrendVideo video, TrendTechniqueCard technique, Map<String, String> rawOssKeys) {
        String platform = video.getPlatform() == null ? "" : video.getPlatform().toLowerCase(Locale.ROOT);
        String awemeId = video.getAwemeId();
        if (!platform.matches("[a-z0-9][a-z0-9_-]{0,31}") || awemeId == null || !awemeId.matches("[A-Za-z0-9_-]{1,64}")) {
            throw new HeronBusinessException(409, "trend_card_source_invalid", "参考卡归档缺少合法平台作品标识");
        }
        String sourcePath = platform + "/" + awemeId;
        String cardKey = TREND_SOURCE + "/" + sourcePath;
        Map<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("platform", platform);
        evidence.put("awemeId", awemeId);
        evidence.put("trendId", video.getId());
        evidence.put("ossId", video.getOssId());
        evidence.put("rawOssKeys", rawOssKeys);

        var row = new HeronReferenceCard();
        row.setId(IdUtil.getSnowflakeNextId());
        row.setCardKey(cardKey);
        row.setSourceRepo(TREND_SOURCE);
        row.setSourcePath(sourcePath);
        if ("douyin".equals(platform) && awemeId.matches("[0-9]+")) {
            row.setSourceUrl("https://www.douyin.com/video/" + awemeId);
        }
        row.setTitle("拆片技法 · " + technique.hookType() + " / " + awemeId);
        row.setStatus(RAW);
        row.setRawBody(JSON.writeValueAsString(Map.of("source", evidence, "technique", technique.toMap())));
        row.setDelFlag("0");
        try {
            if (mapper.insert(row) != 1) {
                throw new HeronBusinessException(503, "trend_card_archive_failed", "参考卡入库未写入：" + cardKey);
            }
        } catch (DuplicateKeyException e) {
            var query = QueryBuilder.lambda(HeronReferenceCard.class).eq(HeronReferenceCard::getCardKey, cardKey).build();
            if (mapper.exists(query)) {
                log.info("拆片技法卡已归档，保留既有版本 cardKey={}", cardKey);
                return;
            }
            throw new HeronBusinessException(409, "trend_card_archive_conflict", "参考卡身份冲突或已删除：" + cardKey, e);
        } catch (DataAccessException e) {
            throw new HeronBusinessException(503, "trend_card_archive_failed", "参考卡入库失败：" + cardKey, e);
        }
    }

    /** 可发送给导演的标题与正文。 */
    public record Card(String title, String body) { }

    /**
     * @return 旧货架卡及已调和、正文非空的卡，按工具 ID 索引；下架、软删与新 raw 卡不会返回
     */
    public Map<String, Card> loadShelf() {
        var query = QueryBuilder.lambda(HeronReferenceCard.class).build()
            .select(HeronReferenceCard::getId, HeronReferenceCard::getLegacyCardId, HeronReferenceCard::getTitle,
                HeronReferenceCard::getStatus, HeronReferenceCard::getRawBody, HeronReferenceCard::getAdaptedBody)
            .in(HeronReferenceCard::getStatus, RAW, ADAPTED)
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
