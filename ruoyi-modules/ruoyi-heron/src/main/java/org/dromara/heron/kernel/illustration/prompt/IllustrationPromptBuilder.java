package org.dromara.heron.kernel.illustration.prompt;

import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.kernel.illustration.IllustrationBrief;
import org.dromara.heron.kernel.illustration.StyleCard;
import org.dromara.heron.kernel.illustration.StyleCard.LabelRules;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 插画提示词组装：把风格卡片段与简报文语义拼成模型可用的单条提示词。
 *
 * <p>提示词明确要求画面不出现任何文字、字母、数字、标题或气泡字，纯白底、手绘黑色细线、
 * 大量留白、16:9 横向构图；标注词只做数量与长度校验，不写入提示词（由系统叠加）。提示词长度控制在
 * {@link #MAX_PROMPT_LENGTH} 字符以内（Schnell 上限 2048）：超长时从末尾压缩 elements，
 * 仍超长则硬截断，并输出 WARN 日志。</p>
 */
@Slf4j
@Component
public class IllustrationPromptBuilder {

    /** 提示词长度上限；Schnell 模型上限 2048，预留余量。 */
    public static final int MAX_PROMPT_LENGTH = 2000;

    /** 所有风格共用的硬约束，防止风格卡片段漏写时模型在画面里写字。 */
    static final String HARD_REQUIREMENTS = "Hard requirements: absolutely no text, no letters, no numbers, "
        + "no title, no captions, no speech bubbles and no signatures anywhere in the image. "
        + "Pure white background. Hand-drawn thin black line art. Generous white space. "
        + "Leave clean blank white space beside the main objects for labels overlaid later, "
        + "but do not draw label boxes or letters. 16:9 landscape composition. "
        + "Express exactly one structure or idea per image.";

    /**
     * 组装提示词。
     *
     * @param card        风格卡，不能为 null
     * @param brief       插画简报，不能为 null
     * @param modelFamily 模型族（如 {@code flux}）；片段缺失时回退到 {@code default}
     * @return 不超过 {@link #MAX_PROMPT_LENGTH} 字符的提示词
     * @throws IllegalArgumentException 标注词数量超过 {@code maxLabels} 或单词长度超过 {@code maxCharsPerLabel}
     */
    public String build(StyleCard card, IllustrationBrief brief, String modelFamily) {
        if (card == null) {
            throw new IllegalArgumentException("风格卡不能为 null");
        }
        if (brief == null) {
            throw new IllegalArgumentException("插画简报不能为 null");
        }
        validateLabels(card, brief.labels());
        String family = modelFamily == null ? "" : modelFamily.strip();
        String fragment = selectFragment(card, family);

        List<String> elements = new ArrayList<>(brief.elements());
        String prompt = assemble(fragment, brief, elements);
        int originalLength = prompt.length();
        int droppedElements = 0;
        while (prompt.length() > MAX_PROMPT_LENGTH && !elements.isEmpty()) {
            elements.remove(elements.size() - 1);
            droppedElements++;
            prompt = assemble(fragment, brief, elements);
        }
        if (prompt.length() > MAX_PROMPT_LENGTH) {
            prompt = prompt.substring(0, MAX_PROMPT_LENGTH);
        }
        if (originalLength > MAX_PROMPT_LENGTH) {
            log.warn("插画提示词超长已压缩：cardId={} modelFamily={} original={} final={} droppedElements={}",
                card.id(), family, originalLength, prompt.length(), droppedElements);
        }
        return prompt;
    }

    private static void validateLabels(StyleCard card, List<String> labels) {
        LabelRules rules = card.labels();
        if (rules == null) {
            throw new IllegalStateException("插画风格卡缺少标注规则：" + card.id());
        }
        if (labels.size() > rules.maxLabels()) {
            throw new IllegalArgumentException("标注词数量 " + labels.size()
                + " 超过风格卡上限 " + rules.maxLabels() + "：" + card.id());
        }
        for (String label : labels) {
            if (label == null) {
                throw new IllegalArgumentException("标注词不能为 null");
            }
            if (label.length() > rules.maxCharsPerLabel()) {
                throw new IllegalArgumentException("标注词超长（上限 " + rules.maxCharsPerLabel()
                    + " 字）：" + label);
            }
        }
    }

    private static String selectFragment(StyleCard card, String modelFamily) {
        Map<String, String> fragments = card.promptFragments();
        String fragment = fragments.get(modelFamily);
        if (fragment == null || fragment.isBlank()) {
            fragment = fragments.get("default");
        }
        if (fragment == null || fragment.isBlank()) {
            throw new IllegalStateException("插画风格卡缺少可用提示词片段：" + card.id());
        }
        return fragment;
    }

    private static String assemble(String fragment, IllustrationBrief brief, List<String> elements) {
        StringBuilder prompt = new StringBuilder(fragment.length() + HARD_REQUIREMENTS.length() + 256);
        prompt.append(fragment).append("\n\n").append(HARD_REQUIREMENTS);
        appendLine(prompt, "Anchor", brief.anchor());
        appendLine(prompt, "Structure type", brief.structureType());
        appendLine(prompt, "Metaphor", brief.metaphor());
        if (!elements.isEmpty()) {
            prompt.append("\nElements to draw: ").append(String.join("; ", elements)).append('.');
        }
        // 标注词不发给模型：M0 校准发现 FLUX.1 schnell 见到中文会画伪汉字，标注由系统后期叠加。
        if (brief.seed() != null) {
            prompt.append("\nSeed hint: ").append(brief.seed()).append('.');
        }
        return prompt.toString();
    }

    private static void appendLine(StringBuilder prompt, String label, String value) {
        if (value == null || value.isBlank()) {
            return;
        }
        prompt.append('\n').append(label).append(": ").append(value.strip());
    }
}
