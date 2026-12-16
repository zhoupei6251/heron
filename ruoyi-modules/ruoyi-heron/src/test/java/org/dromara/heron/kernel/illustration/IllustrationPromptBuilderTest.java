package org.dromara.heron.kernel.illustration;

import org.dromara.heron.kernel.illustration.prompt.IllustrationPromptBuilder;
import org.dromara.heron.kernel.illustration.style.StyleCardRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("插画提示词组装：硬约束、模型族回退与长度控制")
class IllustrationPromptBuilderTest {

    private final StyleCard card = new StyleCardRegistry().require("plain-sketch");
    private final IllustrationPromptBuilder builder = new IllustrationPromptBuilder();

    @Test
    @DisplayName("提示词包含无文字硬约束与简报语义")
    void includesNoTextHardRequirementsAndBrief() {
        IllustrationBrief brief = new IllustrationBrief("plain-sketch", "一只闹钟", "对比", "快与慢",
            List.of("闹钟", "秒表"), List.of("锚点", "结构"), 42L);

        String prompt = builder.build(card, brief, "flux");
        String lower = prompt.toLowerCase();

        assertTrue(lower.contains("no text"), "必须明确禁止文字");
        assertTrue(lower.contains("no letters"), "必须明确禁止字母");
        assertTrue(lower.contains("no numbers"));
        assertTrue(lower.contains("pure white background"));
        assertTrue(lower.contains("thin black"));
        assertTrue(lower.contains("white space"));
        assertTrue(prompt.contains("16:9"));
        assertTrue(prompt.contains("one structure"));
        assertTrue(prompt.contains("一只闹钟"));
        assertTrue(prompt.contains("对比"));
        assertTrue(prompt.contains("快与慢"));
        assertTrue(prompt.contains("闹钟; 秒表"));
        assertFalse(prompt.contains("锚点, 结构"), "标注词不发给模型，避免中文触发伪汉字");
        assertFalse(prompt.contains("do NOT draw them as text"));
        assertTrue(prompt.length() <= IllustrationPromptBuilder.MAX_PROMPT_LENGTH);
    }

    @Test
    @DisplayName("未知模型族回退到 default 片段")
    void fallsBackToDefaultFragment() {
        IllustrationBrief brief = new IllustrationBrief("plain-sketch", "锚点", "流程", null,
            List.of(), List.of(), null);

        String fallback = builder.build(card, brief, "unknown-family");
        String defaultPrompt = builder.build(card, brief, null);

        assertTrue(fallback.startsWith(card.promptFragments().get("default")));
        assertTrue(defaultPrompt.startsWith(card.promptFragments().get("default")));
        assertFalse(fallback.startsWith(card.promptFragments().get("flux")));
    }

    @Test
    @DisplayName("指定模型族使用对应片段")
    void usesRequestedModelFamilyFragment() {
        IllustrationBrief brief = new IllustrationBrief("plain-sketch", "锚点", "流程", null,
            List.of(), List.of(), null);

        String prompt = builder.build(card, brief, "flux");

        assertTrue(prompt.startsWith(card.promptFragments().get("flux")));
        assertFalse(prompt.startsWith(card.promptFragments().get("default")));
    }

    @Test
    @DisplayName("标注词数量或长度超限抛 IllegalArgumentException")
    void rejectsLabelsBeyondCardRules() {
        IllustrationBrief tooMany = new IllustrationBrief("plain-sketch", "锚点", "流程", null,
            List.of(), List.of("一", "二", "三", "四", "五"), null);
        assertThrows(IllegalArgumentException.class, () -> builder.build(card, tooMany, "flux"));

        IllustrationBrief tooLong = new IllustrationBrief("plain-sketch", "锚点", "流程", null,
            List.of(), List.of("超过六个字的标注"), null);
        assertThrows(IllegalArgumentException.class, () -> builder.build(card, tooLong, "flux"));
    }

    @Test
    @DisplayName("超长提示词压缩 elements 并控制在上限内")
    void compressesLongElementsUnderLimit() {
        List<String> elements = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            elements.add("第" + i + "个很长的画面元素描述用于撑大提示词长度" + "x".repeat(40));
        }
        IllustrationBrief brief = new IllustrationBrief("plain-sketch", "锚点", "流程", "隐喻",
            elements, List.of("锚点"), 7L);

        String prompt = builder.build(card, brief, "flux");

        assertTrue(prompt.length() <= IllustrationPromptBuilder.MAX_PROMPT_LENGTH,
            "提示词长度=" + prompt.length());
        assertTrue(prompt.contains("Hard requirements"), "硬约束不能被压缩掉");
        assertFalse(prompt.contains("第59个"), "末尾 elements 应被压缩丢弃");

        IllustrationBrief nulls = new IllustrationBrief("plain-sketch", "锚点", "流程", null, null, null, null);
        assertTrue(nulls.elements().isEmpty(), "null elements 规范化为空列表");
        assertTrue(nulls.labels().isEmpty(), "null labels 规范化为空列表");
    }
}
