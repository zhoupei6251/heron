package org.dromara.heron.video.workbench;

import org.dromara.heron.video.media.ReferenceCardService;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronReferenceCard;
import org.dromara.heron.domain.bo.ReferenceCardDraftBo;
import org.dromara.heron.persistence.mapper.HeronReferenceCardMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;

class ReferenceCardManagementServiceTest {

    private final HeronReferenceCardMapper mapper = mock(HeronReferenceCardMapper.class);
    private final ReferenceCardService shelf = mock(ReferenceCardService.class);
    private final ReferenceCardManagementService service = new ReferenceCardManagementService(mapper, shelf);

    @BeforeAll
    static void initMappings() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "reference-card"), HeronReferenceCard.class);
    }

    @Test
    void savingDraftDoesNotChangePublishedBodyStatusOrRawMaterial() {
        when(mapper.update(isNull(), any())).thenReturn(1);

        service.saveDraft(7L, 2, new ReferenceCardDraftBo("一个开头", null, null, null, null, null, null));

        var update = update();
        assertTrue(update.getSqlSet().contains("adapted_fields"));
        assertFalse(update.getSqlSet().contains("adapted_body"));
        assertFalse(update.getSqlSet().contains("raw_body"));
        assertFalse(update.getSqlSet().contains("status"));
        assertTrue(update.getSqlSegment().contains("version"));
        assertTrue(update.getParamNameValuePairs().containsValue(2));
    }

    @Test
    void incompleteDraftCannotGoOnShelf() {
        when(mapper.selectById(7L)).thenReturn(row("{}"));

        assertThrows(HeronBusinessException.class, () -> service.shelve(7L, 2));

        verify(mapper, never()).update(isNull(), any());
    }

    @Test
    void shelvingBuildsDirectorBodyFromSavedDraftAndRetainsEvidence() {
        when(mapper.selectById(7L)).thenReturn(row("""
            {"useCase":"解释误差收敛","firstView":"先看目标","keyChange":"每轮误差减半",
             "pitfalls":"不用做成倒计时","startMs":12500,"endMs":16500,"relatedCardId":"heron-recipes/reveal"}
            """));
        when(shelf.loadShelf()).thenReturn(Map.of("heron-recipes/reveal", new ReferenceCardService.Card("揭示", "正文")));
        when(mapper.update(isNull(), any())).thenReturn(1);

        service.shelve(7L, 2);

        var update = update();
        assertTrue(update.getSqlSet().contains("adapted_body"));
        assertTrue(update.getParamNameValuePairs().containsValue("adapted"));
        assertTrue(update.getParamNameValuePairs().values().stream().anyMatch(value -> value instanceof String body
            && body.contains("解释误差收敛") && body.contains("12.500") && body.contains("heron-recipes/reveal")));
    }

    @Test
    void retirementPreservesBothDraftAndPublishedBodyAndRejectsConcurrentEdits() {
        when(mapper.update(isNull(), any())).thenReturn(1, 0);

        service.retire(7L, 2);
        var update = update();
        assertTrue(update.getParamNameValuePairs().containsValue("retired"));
        assertFalse(update.getSqlSet().contains("adapted_"));
        assertEquals("reference_card_conflict", assertThrows(HeronBusinessException.class, () -> service.retire(7L, 2)).getCode());
    }

    @Test
    void autofillBuildsDraftFromTechniqueWithoutShelving() {
        var row = row("{}");
        row.setRawBody("""
            {"technique":{"hookType":"number_shock","heronTemplateFit":"huashu/reveal：先给结果",
             "hookFirstFramePromise":"三秒内看到翻倍","retentionDevices":["每两秒加一层","数字跳一次"],
             "notReusable":["真人手部特写"]}}
            """);
        when(mapper.selectById(7L)).thenReturn(row);
        when(mapper.update(isNull(), any())).thenReturn(1);

        service.autofill(7L, 2);

        var update = update();
        assertTrue(update.getSqlSet().contains("adapted_fields"));
        assertFalse(update.getSqlSet().contains("status"));
        assertTrue(update.getSqlSet().contains("version"));
        assertTrue(update.getParamNameValuePairs().values().stream().anyMatch(value -> value instanceof String json
            && json.contains("三秒内看到翻倍") && json.contains("每两秒加一层") && json.contains("真人手部特写")));
    }

    @Test
    void savingEvidenceRequiresACompleteForwardRange() {
        assertThrows(HeronBusinessException.class, () -> service.saveDraft(7L, 2,
            new ReferenceCardDraftBo(null, null, null, null, 2000, 1000, null)));
        verify(mapper, never()).update(isNull(), any());
    }

    private HeronReferenceCard row(String fields) {
        var row = new HeronReferenceCard();
        row.setId(7L);
        row.setStatus("raw");
        row.setVersion(2);
        row.setAdaptedFields(fields);
        return row;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private LambdaUpdateWrapper<HeronReferenceCard> update() {
        ArgumentCaptor<LambdaUpdateWrapper> captured = ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(mapper).update(isNull(), captured.capture());
        return captured.getValue();
    }
}
