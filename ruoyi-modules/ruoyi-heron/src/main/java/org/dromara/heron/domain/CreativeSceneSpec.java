package org.dromara.heron.domain;

import java.util.HashSet;
import java.util.List;

/** 声明式镜头。位置、尺寸和动作强度使用百分比，动作时刻引用已冻结的分镜事件。 */
public record CreativeSceneSpec(Light light, List<Entity> entities, List<Action> actions) {

    public enum Light { SIDE, TOP, BACK }
    public enum Shape { SPHERE, PLANE, RING, BEAM, PARTICLES, FIGURE, ROUTE, SKYLINE }
    /** SURFACE 是「较底色亮一档的中性面」，画纸、桌面、卡面用它，不要拿强调色涂主体。 */
    public enum Tone { INK, ACCENT, GLOW, SURFACE }
    public enum Material { MATTE, GLASS, METAL, PAPER }
    public enum Motion { SHIFT_X, SHIFT_Y, PUSH, PULL, GROW, ROTATE, REVEAL, FADE, FLIP, PULSE, SCAN,
        SCATTER, GATHER, REPLICATE, DRAW, FLOW, ORBIT, FOLD }

    public record Entity(String id, Shape shape, int x, int y, int width, int height, Tone tone, Material material) { }

    /** event 是 ShotPlan.actions 的零基下标。target 是实体 ID 或 camera。 */
    public record Action(Motion motion, String target, int event, int durationMs, int amount) { }

    public CreativeSceneSpec {
        entities = entities == null ? List.of() : List.copyOf(entities);
        actions = actions == null ? List.of() : List.copyOf(actions);
    }

    /**
     * 笔误归一：驼峰 id、越界坐标、拼错的动作目标都是写法问题，不是创作意图。
     *
     * <p>坐标夹到合法区间，id 转成小写连字符并去重，找不到目标的动作直接丢弃；
     * 这样模型的小错不会让整镜退回自由创作。
     */
    public CreativeSceneSpec normalized() {
        var uniques = new java.util.LinkedHashMap<String, String>();
        var renamed = new java.util.ArrayList<Entity>();
        for (Entity entity : entities) {
            String slug = slug(entity.id());
            if (slug.isEmpty()) {
                continue;
            }
            String unique = slug;
            for (int suffix = 2; uniques.containsValue(unique); suffix++) {
                unique = slug + "-" + suffix;
            }
            uniques.putIfAbsent(slug, unique);
            // 先夹到合法区间；主体还要再往画面中段收，那一步在确定主体之后做。
            renamed.add(new Entity(unique, entity.shape(), clamp(entity.x(), 0, 100), clamp(entity.y(), 0, 100),
                clamp(entity.width(), 5, 140), clamp(entity.height(), 5, 140), entity.tone(), entity.material()));
        }
        // 主体是动作指向的实体，不是画面里最大的那个——最大的往往只是装饰。
        // 纸片、硬币这类真实尺寸很小的物体，不夸张就只是画面里的一条细线，审片必然判主体过小。
        var subjects = new java.util.HashSet<String>();
        // 折叠的纸面单独抬高尺寸下限：短边太薄时折起的翻面只有几个像素，审片看不出折痕和叠厚。
        var foldTargets = new java.util.HashSet<String>();
        for (Action action : actions) {
            String target = uniques.get(slug(action.target()));
            if (target != null) {
                subjects.add(target);
                if (action.motion() == Motion.FOLD) {
                    foldTargets.add(target);
                }
            }
        }
        int fallback = -1;
        if (subjects.isEmpty()) {
            int extent = 0;
            for (int i = 0; i < renamed.size(); i++) {
                int size = Math.max(renamed.get(i).width(), renamed.get(i).height());
                if (size > extent) {
                    extent = size;
                    fallback = i;
                }
            }
        }
        for (int i = 0; i < renamed.size(); i++) {
            Entity entity = renamed.get(i);
            if (!subjects.contains(entity.id()) && i != fallback) {
                continue;
            }
            // 主体贴在画面边缘会被判“小物浮在大片空处”：横向和纵向都收进中段。
            int x = clamp(entity.x(), 20, 80);
            int y = clamp(entity.y(), 20, 58);
            int extent = Math.max(entity.width(), entity.height());
            if (extent >= 55) {
                renamed.set(i, new Entity(entity.id(), entity.shape(), x, y, entity.width(), entity.height(),
                    entity.tone(), entity.material()));
                continue;
            }
            double factor = 55.0 / extent;
            int width = clamp((int) Math.round(entity.width() * factor), 5, 140);
            int height = clamp((int) Math.round(entity.height() * factor), 5, 140);
            // 只放大最长边会得到一条 55×3 的细线，审片照样判“主体过小”：
            // 最短边也要占到画面的 18%，主体才是一个面而不是一根线；
            // 折叠的纸面抬到 26，长边补到 60，折痕和叠厚才排得开、看得见。
            int shortSide = Math.min(width, height);
            boolean foldedPaper = foldTargets.contains(entity.id()) && entity.shape() == Shape.PLANE;
            double minimumShort = foldedPaper ? 26.0 : 18.0;
            if (shortSide < minimumShort) {
                double grow = minimumShort / Math.max(1, shortSide);
                width = clamp((int) Math.round(width * grow), 5, 140);
                height = clamp((int) Math.round(height * grow), 5, 140);
            }
            if (foldedPaper && Math.max(width, height) < 60) {
                double grow = 60.0 / Math.max(1, Math.max(width, height));
                width = clamp((int) Math.round(width * grow), 5, 140);
                height = clamp((int) Math.round(height * grow), 5, 140);
            }
            renamed.set(i, new Entity(entity.id(), entity.shape(), x, y, width, height,
                entity.tone(), entity.material()));
        }
        // 非主体也要离开画面上沿与字幕带，否则装饰会把构图压偏。
        for (int i = 0; i < renamed.size(); i++) {
            Entity entity = renamed.get(i);
            if (subjects.contains(entity.id()) || i == fallback) {
                continue;
            }
            renamed.set(i, new Entity(entity.id(), entity.shape(), entity.x(), clamp(entity.y(), 8, 66),
                entity.width(), entity.height(), entity.tone(), entity.material()));
        }
        var kept = new java.util.ArrayList<Action>();
        for (Action action : actions) {
            String target = "camera".equalsIgnoreCase(action.target()) ? "camera" : uniques.get(slug(action.target()));
            if (target != null) {
                kept.add(new Action(action.motion(), target, action.event(), action.durationMs(),
                    clamp(action.amount(), 1, 100)));
            }
        }
        return new CreativeSceneSpec(light, renamed, kept);
    }

    /**
     * 动作必须落在本镜时间窗内。模型常把 duration 写成整段镜头长度，
     * 超出就裁到剩余时长；起点已过镜尾的动作才丢弃。
     */
    public CreativeSceneSpec fitted(CreativeContracts.ShotPlan shot) {
        var kept = new java.util.ArrayList<Action>();
        for (Action action : actions) {
            if (action.event() < 0 || action.event() >= shot.actions().size()) {
                continue;
            }
            int start = shot.actions().get(action.event()).timeMs();
            int remaining = shot.endMs() - start;
            if (start < shot.startMs() || remaining < 100) {
                continue;
            }
            kept.add(new Action(action.motion(), action.target(), action.event(),
                Math.min(action.durationMs(), remaining), action.amount()));
        }
        return new CreativeSceneSpec(light, entities, kept);
    }

    private static String slug(String value) {
        if (value == null) {
            return "";
        }
        String slug = value.trim().toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]+", "-")
            .replaceAll("^-+|-+$", "");
        if (slug.isEmpty()) {
            return "";
        }
        if (!Character.isLetter(slug.charAt(0))) {
            slug = "e-" + slug;
        }
        if (slug.length() > 32) {
            slug = slug.substring(0, 32).replaceAll("-+$", "");
        }
        return slug;
    }

    private static int clamp(int value, int minimum, int maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }

    /** 在调用渲染器之前检查引用、参数和时间窗。 */
    public void validate(CreativeContracts.ShotPlan shot) {
        require(shot, light != null && !entities.isEmpty() && entities.size() <= 8
            && !actions.isEmpty() && actions.size() <= 12, "缺少光源、实体或动作，或超出场景预算");
        var ids = new HashSet<String>();
        for (Entity entity : entities) {
            require(shot, entity.id() != null && entity.id().matches("[a-z][a-z0-9-]{0,31}")
                && !"camera".equals(entity.id()) && ids.add(entity.id()), "实体 ID 非法或重复：" + entity.id());
            require(shot, entity.shape() != null && entity.tone() != null && entity.material() != null
                && between(entity.x(), 0, 100) && between(entity.y(), 0, 100)
                && between(entity.width(), 5, 140) && between(entity.height(), 5, 140), "实体参数越界：" + entity.id());
        }
        // 审片把“横或竖都没占到画面一半”判成主体过小；纸片剖面这类语义上就该很薄的物体，
        // 必须在画面上夸张成大面积，否则这一镜注定被打回。
        require(shot, entities.stream().anyMatch(entity -> Math.max(entity.width(), entity.height()) >= 50),
            "缺少大主体：至少一个实体的一边要占到画面 50% 以上");
        for (Action action : actions) {
            Motion motion = action.motion();
            boolean camera = "camera".equals(action.target());
            require(shot, motion != null && (camera ? cameraMotion(motion) : ids.contains(action.target()))
                && between(action.event(), 0, shot.actions().size() - 1)
                && between(action.amount(), 1, 100) && action.durationMs() >= 100, "动作或目标无效：" + action.target());
            if (motion == Motion.FOLD) {
                require(shot, entities.stream().anyMatch(entity -> entity.id().equals(action.target())
                    && entity.shape() == Shape.PLANE), "折叠动作需要纸面实体：" + action.target());
                // 纸面太薄时折起的翻面只有几个像素，折痕和叠厚都读不出来。
                require(shot, entities.stream().anyMatch(entity -> entity.id().equals(action.target())
                    && entity.shape() == Shape.PLANE && Math.min(entity.width(), entity.height()) >= 26),
                    "折叠的纸面短边不足 26：" + action.target());
            }
            int start = shot.actions().get(action.event()).timeMs();
            require(shot, start >= shot.startMs() && start < shot.endMs()
                && action.durationMs() <= shot.endMs() - start, "动作超出本镜时间窗：" + motion);
        }
    }

    private static boolean cameraMotion(Motion motion) {
        return switch (motion) {
            case PUSH, PULL, SHIFT_X, SHIFT_Y, ROTATE -> true;
            default -> false;
        };
    }

    private static boolean between(int value, int minimum, int maximum) {
        return value >= minimum && value <= maximum;
    }

    private static void require(CreativeContracts.ShotPlan shot, boolean condition, String error) {
        if (!condition) {
            throw new HeronBusinessException(409, "creative_contract_invalid", "SceneSpec." + shot.shotId() + "：" + error);
        }
    }
}
