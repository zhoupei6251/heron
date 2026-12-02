package org.dromara.heron.service.impl.shared.production;

import org.dromara.heron.domain.EditorialSelection;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NewsProductionDomainSelectionTest {

    @Test
    void selectionNode_dualWritesEvidenceSource() {
        var selection = new EditorialSelection(EditorialSelection.DATA_BOARD, 1L, "src", false,
            "tpl", "angle", List.of("e1"));
        var node = NewsProductionDomain.selectionNode(selection);
        assertEquals(EditorialSelection.DATA_BOARD, node.get("line"));
        assertEquals(EditorialSelection.DATA_BOARD, node.get("evidenceSource"));
        assertEquals(1L, node.get("candidateId"));
    }

    @Test
    void kindOfLine_prefersEvidenceSource() {
        assertEquals("data_board", NewsProductionDomain.kindOfLine(Map.of(
            "evidenceSource", EditorialSelection.DATA_BOARD,
            "line", EditorialSelection.NEWS_EXPLAINER)));
    }
}
