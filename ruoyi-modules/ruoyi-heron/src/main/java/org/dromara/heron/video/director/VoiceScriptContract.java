package org.dromara.heron.video.director;

import org.dromara.heron.domain.creative.CreativeBrief;
import org.dromara.heron.domain.creative.CreativeContracts;
import org.dromara.heron.domain.creative.Fact;
import org.dromara.heron.domain.creative.HookPlan;
import org.dromara.heron.domain.creative.KnowledgeBrief;
import org.dromara.heron.domain.creative.StoryBeat;
import org.dromara.heron.domain.creative.VoiceLine;
import org.dromara.heron.domain.creative.VoiceScript;
import org.dromara.heron.domain.HeronBusinessException;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 讲解稿契约：在配音之前拒掉念不顺、不合事实或接不上叙事的讲解稿，不烧 TTS。
 *
 * <p>每个失败都带错误码、句子 id 和原因；模型重试只看得到这句话，所以原因里写清该改什么。
 * 数值口径与分镜字幕一致：年份、百分数、小数必须原样出现在冻结知识里。
 */
public final class VoiceScriptContract {

    public static final String CODE_SHAPE = "voice_script_shape";
    public static final String CODE_EMPTY_OPENING = "voice_script_empty_opening";
    public static final String CODE_HOOK_MISMATCH = "voice_script_hook_mismatch";
    public static final String CODE_UNFROZEN_CLAIM = "voice_script_unfrozen_claim";
    public static final String CODE_BEAT_UNCOVERED = "voice_script_beat_uncovered";
    public static final String CODE_FACT_REF = "voice_script_fact_ref";
    public static final String CODE_LENGTH = "voice_script_length";

    public static final int MIN_LINES = 8;
    public static final int MAX_LINES = 28;
    public static final int MIN_LINE_CHARS = 4;
    public static final int MAX_LINE_CHARS = 40;
    /** 按 +12% 语速约 4.8 字/秒预检 60–90 秒；真值以配音实测为准。 */
    public static final int MIN_TOTAL_CHARS = 220;
    public static final int MAX_TOTAL_CHARS = 460;
    public static final int MAX_PAUSE_MS = 1200;

    /** 空转开场：去掉它们之后第一句仍要成立。 */
    static final List<String> EMPTY_OPENINGS = List.of("大家好", "你知道吗", "今天我们", "今天来", "哈喽", "嗨");
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_-]{0,31}");
    private static final Pattern LEADING_NOISE = Pattern.compile("^[\\s\\p{Punct}，。！？、“”‘’…—]+");

    private VoiceScriptContract() {
    }

    /**
     * 校验讲解稿。
     *
     * @param knowledge 冻结知识底稿
     * @param brief     叙事方案（取叙事拍与钩子）
     * @param script    模型产出的讲解稿
     * @throws HeronBusinessException 首个不满足的检查，错误码见本类常量
     */
    public static void validate(KnowledgeBrief knowledge, CreativeBrief brief, VoiceScript script) {
        require(script != null && !script.lines().isEmpty(), CODE_SHAPE, "VoiceScript: 讲解稿为空");
        List<VoiceLine> lines = script.lines();
        require(lines.size() >= MIN_LINES && lines.size() <= MAX_LINES, CODE_SHAPE,
            "VoiceScript: 句数 " + lines.size() + " 不在 " + MIN_LINES + "–" + MAX_LINES + " 之间");
        validateOpening(brief.hookPlan(), lines);
        Set<String> beats = brief.storyBeats().stream().map(StoryBeat::id).collect(Collectors.toCollection(LinkedHashSet::new));
        Set<String> facts = knowledge.facts().stream().map(Fact::id).collect(Collectors.toSet());
        Set<String> ids = new HashSet<>();
        Set<String> covered = new HashSet<>();
        boolean cited = false;
        for (VoiceLine line : lines) {
            require(line.id() != null && ID.matcher(line.id()).matches() && ids.add(line.id()), CODE_SHAPE,
                "VoiceScript: 句子 id 缺失、非法或重复：" + line.id());
            String where = "VoiceScript." + line.id();
            String text = line.text() == null ? "" : line.text().strip();
            require(text.length() >= MIN_LINE_CHARS && text.length() <= MAX_LINE_CHARS
                    && text.chars().noneMatch(Character::isISOControl), CODE_SHAPE,
                where + ": 每句 " + MIN_LINE_CHARS + "–" + MAX_LINE_CHARS + " 字且不含控制字符，当前 " + text.length() + " 字");
            require(line.pauseAfterMs() == null || line.pauseAfterMs() >= 0 && line.pauseAfterMs() <= MAX_PAUSE_MS,
                CODE_SHAPE, where + ": pauseAfterMs 必须在 0–" + MAX_PAUSE_MS + "，当前 " + line.pauseAfterMs());
            require(line.beatRef() != null && beats.contains(line.beatRef()), CODE_BEAT_UNCOVERED,
                where + ": beatRef 不是叙事方案里的叙事拍：" + line.beatRef() + "，可用 " + beats);
            covered.add(line.beatRef());
            for (String ref : line.factRefs()) {
                require(facts.contains(ref), CODE_FACT_REF, where + ": factRefs 引用了不存在的事实 " + ref);
            }
            cited |= !line.factRefs().isEmpty();
            List<String> missing = CreativeContracts.unfrozenClaims(knowledge, text);
            require(missing.isEmpty(), CODE_UNFROZEN_CLAIM,
                where + ": 年份或数值 " + missing + " 未出现在冻结知识里，删掉或换成知识里原有的数");
        }
        Set<String> uncovered = new LinkedHashSet<>(beats);
        uncovered.removeAll(covered);
        require(uncovered.isEmpty(), CODE_BEAT_UNCOVERED, "VoiceScript: 叙事拍 " + uncovered + " 没有任何一句讲到");
        int total = script.totalChars();
        require(total >= MIN_TOTAL_CHARS && total <= MAX_TOTAL_CHARS, CODE_LENGTH,
            "VoiceScript: 全稿 " + total + " 字，必须在 " + MIN_TOTAL_CHARS + "–" + MAX_TOTAL_CHARS + " 字之间");
        require(cited, CODE_FACT_REF, "VoiceScript: 全稿没有一句引用事实（factRefs 全空）");
    }

    private static void validateOpening(HookPlan hook, List<VoiceLine> lines) {
        String first = LEADING_NOISE.matcher(lines.getFirst().text().strip()).replaceFirst("");
        require(EMPTY_OPENINGS.stream().noneMatch(first::startsWith), CODE_EMPTY_OPENING,
            "VoiceScript." + lines.getFirst().id() + ": 第一句不能用问候或「你知道吗」空转开场，直接说钩子");
        if (hook == null || hook.hookText() == null || hook.hookText().isBlank()) {
            return;
        }
        // 钩子允许拆成两句说完：主体与数字只要落在前两句里。
        String opening = lines.get(0).text() + " " + (lines.size() > 1 ? lines.get(1).text() : "");
        Set<String> subjects = AttentionContract.keywords(hook.hookText());
        boolean subjectOk = subjects.isEmpty() || subjects.stream().anyMatch(opening::contains);
        require(subjectOk && AttentionContract.numbersConsistent(hook.hookText(), opening), CODE_HOOK_MISMATCH,
            "VoiceScript: 前两句没有说出 hookText 的主体或数字（hookText：" + hook.hookText() + "）");
    }

    private static void require(boolean ok, String code, String message) {
        if (!ok) {
            throw new HeronBusinessException(409, code, message);
        }
    }
}
