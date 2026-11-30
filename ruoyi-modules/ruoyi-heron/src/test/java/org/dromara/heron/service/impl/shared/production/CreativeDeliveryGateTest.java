package org.dromara.heron.service.impl.shared.production;

import cn.hutool.crypto.digest.DigestUtil;
import org.dromara.heron.config.properties.HeronProductionProperties;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.vo.ProductionArtifactVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.enums.ProductionBizType;
import org.dromara.heron.service.impl.shared.support.ProductionArtifactService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class CreativeDeliveryGateTest {

    @TempDir Path dataRoot;

    @org.junit.jupiter.api.BeforeAll
    static void initializeJsonContext() {
        var context = new org.springframework.context.support.GenericApplicationContext();
        context.registerBean(tools.jackson.databind.json.JsonMapper.class, () -> tools.jackson.databind.json.JsonMapper.builder().build());
        context.refresh();
        new org.dromara.common.core.utils.SpringUtils().setApplicationContext(context);
    }

    @Test
    void letsPreviewRemainCompleteWithoutPublishRights() throws Exception {
        assertFalse(delivery(false, "preview-only").path("mediaPublishEligible").asBoolean());
    }

    @Test
    void refusesAPublishFlagThatContradictsFrozenMediaScope() {
        assertThrows(HeronBusinessException.class, () -> delivery(true, "preview-only"));
    }

    private tools.jackson.databind.JsonNode delivery(boolean flag, String useScope) throws Exception {
        var properties = new HeronProductionProperties();
        properties.setDataRoot(dataRoot);
        var service = new ProductionArtifactService(properties, null);
        var domain = new NewsProductionDomain(null, null, null, null, null, null, null, service, properties, null);
        var run = new ProductionRunVo(1, ProductionBizType.knowledge_explainer, 2, 3, 1, UUID.randomUUID().toString(), "{}");
        String videoSha = DigestUtil.sha256Hex("fixture video bytes");
        var video = new ProductionArtifactVo("clip", "mp4", "fixture", 19, videoSha, "video/mp4");
        Path file = service.prepareWorkDirectory(run).resolve("creative.json");
        Files.writeString(file, """
            {"schemaVersion":1,"status":"CREATION_COMPLETE","mediaPublishEligible":%s,"scenes":[],"reviews":[],
             "plan":{"direction":{"creative":{"body":{}}},"visual":{"body":{}},"music":{"body":{"useScope":"%s"}},
                     "storyboard":{"body":{"shots":[]}}},
             "finalReview":{"inputHash":"%s","body":{"verdict":"PASS","score":80,"findings":[]}}}
            """.formatted(flag, useScope, DigestUtil.sha256Hex(videoSha)));
        return domain.creativeDelivery(List.of(video, service.finalizeFile(run, "creative", file, "application/json")));
    }
}
