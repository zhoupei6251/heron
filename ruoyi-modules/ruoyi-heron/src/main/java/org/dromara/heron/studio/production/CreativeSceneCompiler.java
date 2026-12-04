package org.dromara.heron.studio.production;

import org.dromara.heron.domain.CreativeContracts.ShotPlan;
import org.dromara.heron.domain.CreativeSceneSpec.Entity;
import org.dromara.heron.domain.CreativeSceneSpec.Light;
import org.dromara.heron.domain.CreativeSceneSpec.Motion;
import org.dromara.heron.domain.HeronBusinessException;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/** 把冻结场景编译成单文档 HyperFrames 组合。场景数据只含枚举、安全标识和数值。 */
final class CreativeSceneCompiler {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private CreativeSceneCompiler() { }

    record Compiled(String html, List<String> components) { }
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
        String runtime;
        try {
            runtime = new ClassPathResource("director/creative-scene.js").getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new HeronBusinessException(503, "creative_scene_io", "可执行场景组件未随应用打包", e);
        }
        // 三维实现只随三维镜头打包。二维镜头内联这 15K 用不到的代码，会把返工任务卡顶过
        // 上下文上限（repairSourceLimit），「在上一版上定点修改」就退化成从零重画。
        if (!"3d".equals(scene.depth())) {
            runtime = runtime.replaceAll("(?s)\\n?[ \\t]*// #region 3d.*?// #endregion 3d", "");
        }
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
        return new Compiled(html, components);
    }
}
