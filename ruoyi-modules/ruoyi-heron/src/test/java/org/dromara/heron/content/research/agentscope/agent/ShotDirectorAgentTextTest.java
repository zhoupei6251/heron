package org.dromara.heron.content.research.agentscope.agent;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ShotDirectorAgentTextTest {

    @Test
    void extractsACompleteHtmlDocumentFromReplyText() {
        String reply = "好的，下面是画面：\n```html\n<!doctype html><html><body>ok</body></html>\n```\n完成。";
        assertEquals("<!doctype html><html><body>ok</body></html>", ShotDirectorAgent.htmlFromText(reply));
    }

    @Test
    void refusesIncompleteOrNonHtmlReplies() {
        assertNull(ShotDirectorAgent.htmlFromText("我写好了，但没贴出来"));
        assertNull(ShotDirectorAgent.htmlFromText("<html><body>缺结束标签"));
        assertNull(ShotDirectorAgent.htmlFromText(null));
    }
}