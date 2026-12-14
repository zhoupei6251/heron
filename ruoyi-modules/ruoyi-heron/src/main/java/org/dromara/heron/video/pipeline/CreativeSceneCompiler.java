package org.dromara.heron.video.pipeline;

import org.dromara.heron.domain.creative.ShotPlan;
import org.dromara.heron.domain.creative.CreativeSceneSpec.Entity;
import org.dromara.heron.domain.creative.CreativeSceneSpec.Light;
import org.dromara.heron.domain.creative.CreativeSceneSpec.Motion;
import org.dromara.heron.domain.HeronBusinessException;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

/** 把冻结场景编译成单文档 HyperFrames 组合。场景数据只含枚举、安全标识和数值。 */
final class CreativeSceneCompiler {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String THREE_D = "3d";
    /**
     * 裁剪后的运行时，按 depth 缓存。返工预算每轮都要问一次体积，重复读 44K 资源没有意义；
     * 体积也只有这里能算准——调用方拿到的 HTML 已经混进了模板和声明，反推不出运行时占多少。
     */
    private static final Map<String, String> RUNTIMES = new ConcurrentHashMap<>();

    private CreativeSceneCompiler() { }

    /**
     * 编译产物及其谱系。返工上下文按 {@code provenance} 选载体，不再嗅探 HTML 里的
     * {@code "depth":"3d"} 或 {@code id="scene-spec"}：字符串形态会随序列化配置变，账本是结构化事实。
     */
    record Compiled(String html, List<String> components, Provenance provenance) { }

    /**
     * 一份产物的自述：谁产的、各段多长、编译时的声明原文。
     *
     * <p>{@code scene} 是喂给运行时的场景声明，比 HTML 小一个数量级，又是 HTML 的源；
     * 返工要改声明时直接送它，比回灌 45K 产物便宜且落在源上。手写稿没有声明，只有 HTML 本体。
     */
    record Provenance(String producer, String depth, int htmlChars, int runtimeChars, int sceneChars, String scene) {
        /** 编译器产物：有声明可回灌。 */
        static final String COMPILER = "compiler";
        /** 镜头 Agent 手写产物：只有 HTML 本身。 */
        static final String AGENT = "agent";

        /** 手写稿的账本：没有运行时与声明可分，体积全是 HTML。 */
        static Provenance agent(String html) {
            return new Provenance(AGENT, null, html.length(), 0, 0, null);
        }
    }

    record TimedAction(Motion motion, String target, int startMs, int durationMs, int amount) { }
    private record RuntimeScene(int durationMs, String depth, Light light, List<Entity> entities, List<TimedAction> actions) { }

    static Compiled compile(ShotPlan shot) {
        var scene = shot.scene();
        scene.validate(shot);
        var actions = scene.actions().stream().map(action -> new TimedAction(action.motion(), action.target(),
                shot.actions().get(action.event()).timeMs() - shot.startMs(), action.durationMs(), action.amount()))
            .sorted(java.util.Comparator.comparingInt(TimedAction::startMs)).toList();
        int durationMs = shot.endMs() - shot.startMs();
        String input = JSON.writeValueAsString(new RuntimeScene(durationMs, scene.depth(), scene.light(),
            scene.entities(), actions));
        String runtime = runtime(scene.depth());
        String html = """
            <!doctype html><html lang="zh-CN"><head><meta charset="utf-8"><title>Heron</title>
            <link rel="stylesheet" href="tokens.css"><script src="vendor/gsap.min.js"></script>
            <style>html,body,#stage{margin:0;width:100%%;height:100%%;overflow:hidden}canvas{display:block;width:100%%;height:100%%}</style>
            </head><body><div id="stage" data-composition-id="shot" data-width="1080" data-height="1920" data-duration="%s">
            <canvas id="scene" width="1080" height="1920"></canvas></div>
            <script id="scene-spec" type="application/json">%s</script><script>%s</script></body></html>
            """.formatted(String.format(Locale.ROOT, "%.3f", durationMs / 1000.0), input, runtime);
        var components = Stream.concat(scene.entities().stream().map(entity -> entity.shape().name()),
            actions.stream().map(action -> action.motion().name())).map(name -> name.toLowerCase(Locale.ROOT)).distinct().toList();
        var provenance = new Provenance(Provenance.COMPILER, scene.depth(), html.length(), runtime.length(),
            input.length(), input);
        return new Compiled(html, components, provenance);
    }

    /** 裁剪后的运行时字符数，只作排版与日志参考；预算判定用 {@link #runtimeTokens}。 */
    static int runtimeChars(String depth) {
        return runtime(depth).length();
    }

    /** 运行时占的估算 token：三维比二维多 3.8K，返工预算按它加，不写第二档常量。 */
    static int runtimeTokens(String depth) {
        return RepairBudget.tokens(runtime(depth));
    }

    /**
     * 三维实现只随三维镜头打包。二维镜头内联这 14K 用不到的代码，会把返工任务卡顶过
     * 上下文上限，「在上一版上定点修改」就退化成从零重画。
     *
     * <p>{@code \r?\n?}：资源在 Windows 检出下是 CRLF，只认 {@code \n} 会在裁剪处留下孤立 {@code \r}。
     */
    private static String runtime(String depth) {
        return RUNTIMES.computeIfAbsent(depth == null ? "2d" : depth, key -> {
            String source;
            try {
                source = new ClassPathResource("director/creative-scene.js").getContentAsString(StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new HeronBusinessException(503, "creative_scene_io", "可执行场景组件未随应用打包", e);
            }
            return THREE_D.equals(key) ? source
                : source.replaceAll("(?s)\r?\n?[ \t]*// #region 3d.*?// #endregion 3d", "");
        });
    }
}
