package org.dromara.heron.video.pipeline;

import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.creative.Evidence;
import org.dromara.heron.domain.creative.Fact;
import org.dromara.heron.domain.creative.KnowledgeBrief;
import org.dromara.heron.domain.creative.ShotPlan;
import org.dromara.heron.domain.visual.VisualProvenance;
import org.dromara.heron.domain.visual.VisualRenderResult;
import org.dromara.heron.domain.visual.VisualSpec;
import org.dromara.heron.kernel.visual.VisualGate;
import org.dromara.heron.kernel.visual.VisualRenderer;
import org.dromara.heron.kernel.visual.VisualSpecs;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 视频镜头的按需静态视觉资产：把镜头声明的 {@link VisualSpec} 交给共享 {@link VisualRenderer} 渲染成 PNG/SVG，
 * 经 {@link VisualGate} 校验数字绑定后登记到镜头资产目录与资产清单；任何失败都记 WARN 并回落现有镜头路径。
 */
@Slf4j
final class ShotVisualAssets {

    /** 相对 composition/shots 与镜头候选目录的子目录；HTML 用同目录相对路径引用。 */
    static final String VISUAL_DIR = "assets/visual";
    static final String IMAGE = "image.png";
    static final String SOURCE = "source.svg";
    static final String PROVENANCE = "provenance.json";
    static final String MANIFEST = "manifest.json";
    static final String REF_PREFIX = "visual:";

    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** 冻结文本里的数字（含正负号、千分位与小数）；百分号另做变体，由闸按数值与单位分别比对。 */
    private static final Pattern NUMBERS = Pattern.compile("[-+−]?\\d+(?:,\\d{3})*(?:\\.\\d+)?");
    private static final Pattern DECIMALS = Pattern.compile("[-+−]?\\d+(?:\\.\\d+)?");

    private ShotVisualAssets() {
    }

    /** 已渲染并通过质量闸的镜头静态视觉资产。 */
    record Asset(String shotId, String ref, Path dir, VisualProvenance provenance) {
        /** 镜头 HTML 可用的本地相对路径。 */
        String relativeImage() {
            return VISUAL_DIR + "/" + shotId + "/" + IMAGE;
        }

        /**
         * 把成品复制到镜头候选目录，让候选 HTML 与编译后 composition/shots 使用同一相对路径。
         *
         * @param shotDir 镜头候选目录（staging）
         * @return 复制成功为 true；失败只告警，调用方按无资产回退
         */
        boolean copyTo(Path shotDir) {
            Path target = shotDir.resolve(VISUAL_DIR).resolve(shotId);
            try {
                Files.createDirectories(target);
                for (String file : List.of(IMAGE, SOURCE, PROVENANCE, MANIFEST)) {
                    Path from = dir.resolve(file);
                    if (Files.isRegularFile(from)) {
                        Files.copy(from, target.resolve(file), StandardCopyOption.REPLACE_EXISTING);
                    }
                }
                return true;
            } catch (IOException e) {
                log.warn("静态视觉资产复制到镜头目录失败，回落现有镜头路径 shot={} target={} reason=io_error：{}",
                    shotId, target, e.toString());
                return false;
            }
        }
    }

    /**
     * 渲染并闸检本镜声明的静态视觉资产。
     *
     * @param work      本次运行工作目录（临时渲染目录在这里）
     * @param shotsDir  composition/shots（成品登记目录）
     * @param shot      当前镜头；未声明 visualSpec 时返回 null，不改动旧路径
     * @param knowledge 冻结知识底稿，用于按 ref 查允许数字
     * @param renderer  共享渲染器；未装配时为 null，记 WARN 后回退
     * @return 资产记录；无声明、渲染失败、闸未过或无渲染器时返回 null
     */
    static Asset prepare(Path work, Path shotsDir, ShotPlan shot, KnowledgeBrief knowledge, VisualRenderer renderer) {
        VisualSpec spec = shot.visualSpec();
        if (spec == null) {
            return null;
        }
        String shotId = shot.shotId();
        if (renderer == null) {
            log.warn("静态视觉资产不可用，回落现有镜头路径 shot={} kind={} reason=renderer_unavailable",
                shotId, spec.kind());
            return null;
        }
        Path staging = work.resolve("visual-staging").resolve(shotId);
        try {
            deleteTree(staging);
            Files.createDirectories(staging);
            VisualSpecs.validate(spec);
            VisualRenderResult result = renderer.render(spec, staging);
            if (result == null || result.png() == null || result.png().length == 0 || result.provenance() == null) {
                log.warn("静态视觉资产无渲染产物，回落现有镜头路径 shot={} kind={} reason=visual_render_failed",
                    shotId, spec.kind());
                deleteTreeQuietly(staging);
                return null;
            }
            VisualGate.Result gate = VisualGate.check(spec, result, numbersByRef(knowledge));
            if (gate == null || !gate.pass()) {
                log.warn("静态视觉资产质量闸未过，回落现有镜头路径 shot={} kind={} theme={} reason=visual_gate_failed findings={}",
                    shotId, spec.kind(), spec.theme(), gate == null ? List.of("gate_missing") : gate.findings());
                deleteTreeQuietly(staging);
                return null;
            }
            Path target = shotsDir.resolve(VISUAL_DIR).resolve(shotId);
            Files.createDirectories(target);
            Files.write(target.resolve(IMAGE), result.png());
            writeOptional(target.resolve(SOURCE), result.svg());
            writeOptional(target.resolve(MANIFEST), result.manifest() == null ? null : JSON.writeValueAsString(result.manifest()));
            VisualProvenance provenance = result.provenance();
            writeOptional(target.resolve(PROVENANCE), provenance == null ? null : JSON.writeValueAsString(provenance));
            deleteTreeQuietly(staging);
            log.info("静态视觉资产已渲染 shot={} kind={} theme={} template={} specHash={} refs={}", shotId,
                spec.kind(), spec.theme(), provenance == null ? "" : provenance.template(),
                provenance == null ? "" : provenance.specHash(), provenance == null ? List.of() : provenance.refs());
            return new Asset(shotId, REF_PREFIX + shotId, target, provenance);
        } catch (RuntimeException e) {
            String code = e instanceof HeronBusinessException business ? business.getCode() : e.getClass().getSimpleName();
            log.warn("静态视觉资产渲染失败，回落现有镜头路径 shot={} kind={} theme={} code={} reason={}",
                shotId, spec.kind(), spec.theme(), code, e.getMessage());
            deleteTreeQuietly(staging);
            return null;
        } catch (IOException e) {
            log.warn("静态视觉资产写入失败，回落现有镜头路径 shot={} kind={} reason=io_error：{}",
                shotId, spec.kind(), e.toString());
            deleteTreeQuietly(staging);
            return null;
        }
    }

    /** 注入镜头任务卡的静态资产说明；无资产时调用方不拼接。 */
    static String goalLine(Asset asset, VisualSpec spec) {
        return "；本镜已渲染静态信息图资产（kind=" + spec.kind() + "，theme=" + spec.theme()
            + (spec.title() == null || spec.title().isBlank() ? "" : "，标题=" + spec.title())
            + "）：HTML 可直接用本地相对路径引用 <img src=\"" + asset.relativeImage()
            + "\">（同目录另有 source.svg），不要重复绘制该图已呈现的数据或结构，也不要遮盖它。";
    }

    /**
     * 按冻结知识底稿构建 ref → 允许数字集合；不存在的 ref 返回 null（由共享闸判绑定失败）。
     * 事实 ref 同时合并其关联证据文本；证据 ref 查证据来源与摘录。
     *
     * @param knowledge 冻结知识底稿，可为 null
     * @return 查询函数
     */
    static Function<String, Set<String>> numbersByRef(KnowledgeBrief knowledge) {
        Map<String, Set<String>> map = numbersByRefMap(knowledge);
        return ref -> ref == null || ref.isBlank() ? null : map.get(ref);
    }

    static Map<String, Set<String>> numbersByRefMap(KnowledgeBrief knowledge) {
        Map<String, Set<String>> map = new LinkedHashMap<>();
        if (knowledge == null) {
            return map;
        }
        Map<String, List<String>> evidenceTexts = new LinkedHashMap<>();
        if (knowledge.evidence() != null) {
            for (Evidence item : knowledge.evidence()) {
                if (item == null || item.id() == null) {
                    continue;
                }
                evidenceTexts.put(item.id(), List.of(nullToEmpty(item.source()), nullToEmpty(item.excerpt())));
            }
        }
        if (knowledge.facts() != null) {
            for (Fact fact : knowledge.facts()) {
                if (fact == null || fact.id() == null) {
                    continue;
                }
                var texts = new ArrayList<String>();
                texts.add(nullToEmpty(fact.statement()));
                if (fact.evidenceIds() != null) {
                    for (String evidenceId : fact.evidenceIds()) {
                        List<String> linked = evidenceTexts.get(evidenceId);
                        if (linked != null) {
                            texts.addAll(linked);
                        }
                    }
                }
                map.put(fact.id(), numbers(String.join("\n", texts)));
            }
        }
        evidenceTexts.forEach((id, texts) -> map.put(id, numbers(String.join("\n", texts))));
        return map;
    }

    /** 从冻结文本抽取数字：保留原文形态与去千分位形态，适配闸的数值比对。 */
    static Set<String> numbers(String text) {
        var found = new LinkedHashSet<String>();
        if (text == null || text.isBlank()) {
            return found;
        }
        Matcher matcher = NUMBERS.matcher(text);
        while (matcher.find()) {
            String raw = matcher.group();
            addNumberVariants(found, raw);
            String plain = raw.replace(",", "").replace('−', '-');
            if (!plain.equals(raw)) {
                addNumberVariants(found, plain);
            }
            int after = matcher.end();
            while (after < text.length() && Character.isWhitespace(text.charAt(after))) {
                after++;
            }
            if (after < text.length() && (text.charAt(after) == '%' || text.charAt(after) == '％')) {
                addNumberVariants(found, plain + "%");
            }
        }
        return found;
    }

    /**
     * 资产清单的 {@code visualAssets} 条目：扫描 composition/shots/assets/visual 下的溯源文件。
     *
     * @param composition 合成产物目录
     * @return 按 shotId 排序的清单；没有资产时为空
     */
    static List<Map<String, Object>> manifestEntries(Path composition) {
        List<Map<String, Object>> entries = new ArrayList<>();
        if (composition == null) {
            return entries;
        }
        Path root = composition.resolve("shots").resolve(VISUAL_DIR);
        if (!Files.isDirectory(root)) {
            return entries;
        }
        try (var dirs = Files.list(root)) {
            for (Path dir : dirs.filter(Files::isDirectory).sorted().toList()) {
                Path provenance = dir.resolve(PROVENANCE);
                if (!Files.isRegularFile(provenance)) {
                    continue;
                }
                String shotId = dir.getFileName().toString();
                String relativeDir = "shots/" + VISUAL_DIR + "/" + shotId;
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("shotId", shotId);
                entry.put("ref", REF_PREFIX + shotId);
                entry.put("dir", relativeDir);
                entry.put("image", Files.isRegularFile(dir.resolve(IMAGE)) ? relativeDir + "/" + IMAGE : "");
                entry.put("source", Files.isRegularFile(dir.resolve(SOURCE)) ? relativeDir + "/" + SOURCE : "");
                try {
                    entry.put("provenance", JSON.readTree(Files.readString(provenance, StandardCharsets.UTF_8)));
                } catch (RuntimeException e) {
                    log.warn("静态视觉资产溯源不可读 shot={} file={}：{}", shotId, provenance, e.toString());
                    entry.put("provenance", JSON.createObjectNode());
                }
                entries.add(entry);
            }
        } catch (IOException e) {
            log.warn("静态视觉资产清单扫描失败 dir={}：{}", root, e.toString());
        }
        return entries;
    }

    private static void addNumberVariants(Set<String> found, String token) {
        found.add(token);
        Matcher decimals = DECIMALS.matcher(token);
        while (decimals.find()) {
            found.add(decimals.group());
        }
    }

    private static String nullToEmpty(String text) {
        return text == null ? "" : text;
    }

    private static void writeOptional(Path file, String content) throws IOException {
        if (content == null || content.isBlank()) {
            Files.deleteIfExists(file);
        } else {
            Files.writeString(file, content, StandardCharsets.UTF_8);
        }
    }

    private static void deleteTree(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        try (var walk = Files.walk(dir)) {
            for (Path path : walk.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    private static void deleteTreeQuietly(Path dir) {
        try {
            deleteTree(dir);
        } catch (IOException e) {
            log.warn("静态视觉资产临时目录清理失败 dir={}：{}", dir, e.toString());
        }
    }
}
