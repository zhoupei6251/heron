package org.dromara.heron.video.director;

import org.dromara.heron.video.director.ShotDirectorAgent;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** 镜头导演 system 附上与审片共用的镜头验收单，导演规则在前。 */
class ShotDirectorSystemPromptTest {

    @Test
    void systemPromptCarriesTheSharedAcceptance() {
        String system = ShotDirectorAgent.systemPrompt();
        assertTrue(system.startsWith("# 单镜画面导演"));
        assertTrue(system.indexOf("# 镜头验收单") > system.indexOf("## 提交前自检"), "验收单附在导演规则之后");
    }
}
