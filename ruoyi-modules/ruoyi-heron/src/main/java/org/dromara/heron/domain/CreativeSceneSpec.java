package org.dromara.heron.domain;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 声明式镜头。位置、尺寸和动作强度使用百分比，动作时刻引用已冻结的分镜事件。 */
public record CreativeSceneSpec(Light light, List<Entity> entities, List<Action> actions) {

    public enum Light { SIDE, TOP, BACK }
    public enum Shape { SPHERE, PLANE, RING, BEAM, PARTICLES, FIGURE, ROUTE, SKYLINE,
        BALANCE, PROPORTION, TIMELINE }
    /** SURFACE 是「较底色亮一档的中性面」，画纸、桌面、卡面用它，不要拿强调色涂主体。 */
    public enum Tone { INK, ACCENT, GLOW, SURFACE }
    public enum Material { MATTE, GLASS, METAL, PAPER }
    public enum Motion { SHIFT_X, SHIFT_Y, PUSH, PULL, GROW, ROTATE, REVEAL, FADE, FLIP, PULSE, SCAN,
        SCATTER, GATHER, REPLICATE, DRAW, FLOW, ORBIT, FOLD,
        LOAD_LEFT, LOAD_RIGHT, UNLOAD_LEFT, UNLOAD_RIGHT, TILT_LEFT, TILT_RIGHT, LEVEL,
        SET, PART_GROW, PART_SHRINK, MARK, ADVANCE, HIGHLIGHT }

    private static final Set<Motion> BALANCE_MOTIONS = Set.of(Motion.LOAD_LEFT, Motion.LOAD_RIGHT,
        Motion.UNLOAD_LEFT, Motion.UNLOAD_RIGHT, Motion.TILT_LEFT, Motion.TILT_RIGHT, Motion.LEVEL);
    private static final Set<Motion> PROPORTION_MOTIONS = Set.of(Motion.SET, Motion.PART_GROW, Motion.PART_SHRINK);
    private static final Set<Motion> TIMELINE_MOTIONS = Set.of(Motion.MARK, Motion.ADVANCE, Motion.HIGHLIGHT);

    /** 组件描述：形状、专属动作与送进提示词的用法约束；guidance 为空会被守护测试拒绝。 */
    public record Component(Shape shape, Set<Motion> motions, String guidance) { }

    /**
     * 组件库：形状 → 组件描述。登记在这里等于同时约束「校验」和「提示词可选项」；
     * 未登记的形状只接受通用动作，避免模型把组件动作误用到普通图形上。
     */
    private static final java.util.Map<Shape, Component> COMPONENTS = java.util.Map.of(
        Shape.BALANCE, new Component(Shape.BALANCE, BALANCE_MOTIONS, """
            双盘天平母题用一个 BALANCE 实体，跨镜保持梁、吊臂、盘和砝码比例。balance 对象给出 leftLoaded、rightLoaded（布尔值）和 tiltDegrees（−25～25 的初始梁角，正值右沉）；其它实体省略 balance。BALANCE 只用 LOAD_LEFT、LOAD_RIGHT、UNLOAD_LEFT、UNLOAD_RIGHT、TILT_LEFT、TILT_RIGHT、LEVEL。LOAD/UNLOAD 自动以对应盘心为落点，落下带盘面微沉回弹；明显下沉用单独的 TILT 定在分镜声明的时刻，amount 1–100 对应目标倾角 0.25–25°，LEVEL 回到水平。不能用通用 ROTATE 让支柱和底座一起倾斜。"""),
        Shape.PROPORTION, new Component(Shape.PROPORTION, PROPORTION_MOTIONS, """
            部分-整体比例条母题用一个 PROPORTION 实体：proportion 对象给出 segments（总段数 1–12）和 filled（初始已填段数 0–segments），其它实体省略 proportion。PROPORTION 只用 SET、PART_GROW、PART_SHRINK。SET 的 amount 1–100 表示填满比例；PART_GROW/PART_SHRINK 的 amount 1–100 按段数比例换算成增减段数（至少一段）。增减越界会被拒。比例条横跨约 0.96×width，段与段之间要留缝，段数必须数得出来。"""),
        Shape.TIMELINE, new Component(Shape.TIMELINE, TIMELINE_MOTIONS, """
            时间线母题用一个 TIMELINE 实体：timeline 对象给出 nodes（节点数 2–8）和 current（初始所在节点，零基 0–nodes−1），其它实体省略 timeline。TIMELINE 只用 MARK、ADVANCE、HIGHLIGHT。MARK 的 amount 1–100 映射到节点位置；ADVANCE 的 amount 1–100 按节点比例换算成前进数（至少一个），越过末节点会被拒；HIGHLIGHT 的 amount 1–100 映射到要闪烁提示的节点。时间轴横跨约 0.92×width，节点要可数。"""));

    /** 所有组件专属动作的并集，用来拒绝把组件动作挂到普通形状上。 */
    private static final Set<Motion> COMPONENT_MOTIONS = COMPONENTS.values().stream()
        .flatMap(component -> component.motions().stream()).collect(java.util.stream.Collectors.toUnmodifiableSet());

    /** 该形状的专属动作；空集表示只用通用动作。 */
    public static Set<Motion> typedMotions(Shape shape) {
        Component component = shape == null ? null : COMPONENTS.get(shape);
        return component == null ? Set.of() : component.motions();
    }

    /** 已登记的组件（形状 → 组件描述），供文档与提示词核对。 */
    public static java.util.Map<Shape, Component> components() {
        return COMPONENTS;
    }

    /**
     * 组件段落：形状全集与每个组件的用法约束，按枚举顺序生成。
     * 提示词与契约同源——登记即对模型可见，未登记的组件对模型不存在。
     *
     * @return SCENE_PLAN 中描述形状与组件的段落
     */
    public static String componentPrompt() {
        var text = new StringBuilder("shape: ");
        Shape[] shapes = Shape.values();
        for (int i = 0; i < shapes.length; i++) {
            if (i > 0) {
                text.append('、');
            }
            text.append(shapes[i].name());
        }
        text.append('。');
        for (Shape shape : shapes) {
            Component component = COMPONENTS.get(shape);
            if (component != null) {
                text.append('\n').append(component.guidance());
            }
        }
        text.append("\n选型速查：对比/构成优先 PROPORTION，进程/节点优先 TIMELINE，取舍/失衡优先 BALANCE；"
            + "都表达不了再用通用图元组合。");
        return text.toString();
    }

    /** 双盘的初始装载与梁角。正角度为右端下沉。 */
    public record Balance(boolean leftLoaded, boolean rightLoaded, int tiltDegrees) { }

    /** 部分-整体比例条：总段数与初始已填段数。 */
    public record Proportion(int segments, int filled) { }

    /** 时间线：节点数与初始所在节点（零基）。 */
    public record Timeline(int nodes, int current) { }

    public record Entity(String id, Shape shape, int x, int y, int width, int height, Tone tone, Material material,
                         @JsonInclude(JsonInclude.Include.NON_NULL) Balance balance,
                         @JsonInclude(JsonInclude.Include.NON_NULL) Proportion proportion,
                         @JsonInclude(JsonInclude.Include.NON_NULL) Timeline timeline) {
        public Entity(String id, Shape shape, int x, int y, int width, int height, Tone tone, Material material) {
            this(id, shape, x, y, width, height, tone, material, null, null, null);
        }

        public Entity(String id, Shape shape, int x, int y, int width, int height, Tone tone, Material material,
                      Balance balance) {
            this(id, shape, x, y, width, height, tone, material, balance, null, null);
        }
    }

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
                clamp(entity.width(), 5, 140), clamp(entity.height(), 5, 140), entity.tone(), entity.material(),
                entity.balance(), entity.proportion(), entity.timeline()));
        }
        // 主体是动作指向的实体，不是画面里最大的那个——最大的往往只是装饰。
        // 纸片、硬币这类真实尺寸很小的物体，不夸张就只是画面里的一条细线，审片必然判主体过小。
        var subjects = new java.util.HashSet<String>();
        // 只被 REVEAL/FADE/PULSE 点名的实体是标签、卡片、装饰，不是承载变化的那个主体：
        // 把它们也拉到 55% 会把选项卡放大到出画，或者把天平挤掉。
        var stateTargets = new java.util.HashSet<String>();
        // 折叠的纸面单独抬高尺寸下限：短边太薄时折起的翻面只有几个像素，审片看不出折痕和叠厚。
        var foldTargets = new java.util.HashSet<String>();
        for (Action action : actions) {
            String target = uniques.get(slug(action.target()));
            if (target != null) {
                subjects.add(target);
                if (action.motion() != Motion.REVEAL && action.motion() != Motion.FADE
                    && action.motion() != Motion.PULSE) {
                    stateTargets.add(target);
                }
                if (action.motion() == Motion.FOLD) {
                    foldTargets.add(target);
                }
            }
        }
        // 整镜只有显现/闪烁类动作时，显现对象本身就是主体。
        if (stateTargets.isEmpty()) {
            stateTargets.addAll(subjects);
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
        // 多个主体同框（长短条对照、层叠比高）时按同一倍率放大，保住它们之间的相对大小：
        // 各自拉到 55 会把「长条是短条两倍」拉成等长，而比例本身就是这一镜要说的意思。
        double commonFactor = 1.0;
        int stateCount = (int) renamed.stream().filter(entity -> stateTargets.contains(entity.id())).count();
        int stateExtent = renamed.stream().filter(entity -> stateTargets.contains(entity.id()))
            .mapToInt(entity -> Math.max(entity.width(), entity.height())).max().orElse(0);
        if (stateCount > 1 && stateExtent > 0 && stateExtent < 55) {
            commonFactor = 55.0 / stateExtent;
        }
        for (int i = 0; i < renamed.size(); i++) {
            Entity entity = renamed.get(i);
            if (!subjects.contains(entity.id()) && i != fallback) {
                continue;
            }
            // 主体贴在画面边缘会被判“小物浮在大片空处”：横向和纵向都收进中段。
            // 多主体同框时保留各自的相对位置，否则两条对照条会被压到同一高度。
            boolean alone = subjects.size() <= 1;
            int x = alone ? clamp(entity.x(), 20, 80) : entity.x();
            int y = alone ? clamp(entity.y(), 20, 58) : entity.y();
            int extent = Math.max(entity.width(), entity.height());
            boolean enlarge = stateTargets.contains(entity.id()) || i == fallback;
            if (!enlarge || extent >= 55) {
                renamed.set(i, new Entity(entity.id(), entity.shape(), x, y, entity.width(), entity.height(),
                    entity.tone(), entity.material(), entity.balance(), entity.proportion(), entity.timeline()));
                continue;
            }
            double factor = commonFactor > 1.0 ? commonFactor : 55.0 / Math.max(1, extent);
            int width = clamp((int) Math.round(entity.width() * factor), 5, 140);
            int height = clamp((int) Math.round(entity.height() * factor), 5, 140);
            // 只放大最长边会得到一条 55×3 的细线，审片照样判“主体过小”：
            // 最短边也要占到画面的 18%，主体才是一个面而不是一根线；
            // 折叠的纸面抬到 26，长边补到 60，折痕和叠厚才排得开、看得见。
            int shortSide = Math.min(width, height);
            boolean foldedPaper = foldTargets.contains(entity.id()) && entity.shape() == Shape.PLANE;
            double minimumShort = foldedPaper ? 26.0 : 18.0;
            boolean singleScaled = stateCount <= 1;
            // 多主体同框时不做短边下限：对照条本来就细，抬厚会互相压住；放大后左缘对齐即可。
            if (singleScaled && shortSide < minimumShort) {
                if (width <= height) {
                    width = (int) minimumShort;
                } else {
                    height = (int) minimumShort;
                }
            }
            if (singleScaled && foldedPaper && Math.max(width, height) < 60) {
                double grow = 60.0 / Math.max(1, Math.max(width, height));
                width = clamp((int) Math.round(width * grow), 5, 140);
                height = clamp((int) Math.round(height * grow), 5, 140);
            }
            if (!singleScaled) {
                // 共左端的对照条按左缘放大，长条变长时左端不错位。
                x = clamp(entity.x() - entity.width() / 2 + width / 2, 0, 100);
            }
            if (width <= 96) {
                // 放大后整盒留在画内：选项卡贴着右边时不能让它长到出画。
                x = clamp(x, width / 2 + 2, 98 - width / 2);
            }
            renamed.set(i, new Entity(entity.id(), entity.shape(), x, y, width, height,
                entity.tone(), entity.material(), entity.balance(), entity.proportion(), entity.timeline()));
        }
        // 非主体也要离开画面上沿与字幕带，否则装饰会把构图压偏。
        for (int i = 0; i < renamed.size(); i++) {
            Entity entity = renamed.get(i);
            if (subjects.contains(entity.id()) || i == fallback) {
                continue;
            }
            renamed.set(i, new Entity(entity.id(), entity.shape(), entity.x(), clamp(entity.y(), 8, 66),
                entity.width(), entity.height(), entity.tone(), entity.material(),
                entity.balance(), entity.proportion(), entity.timeline()));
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
     * 动作必须落在本镜时间窗内，开场主体动作还须在预览截止前完成。
     * 模型写得过长时裁到剩余时长；时间窗已不足以排下动作时丢弃。
     */
    public CreativeSceneSpec fitted(CreativeContracts.ShotPlan shot) {
        var kept = new java.util.ArrayList<Action>();
        for (Action action : actions) {
            if (action.event() < 0 || action.event() >= shot.actions().size()) {
                continue;
            }
            var event = shot.actions().get(action.event());
            int start = event.timeMs();
            int end = shot.startMs() < CreativeContracts.OPENING_MS && !CreativeContracts.isHoldAction(event)
                ? Math.min(shot.endMs(), CreativeContracts.OPENING_MS) : shot.endMs();
            int remaining = end - start;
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
        var shapes = new java.util.HashMap<String, Shape>();
        for (Entity entity : entities) {
            require(shot, entity.id() != null && entity.id().matches("[a-z][a-z0-9-]{0,31}")
                && !"camera".equals(entity.id()) && ids.add(entity.id()), "实体 ID 非法或重复：" + entity.id());
            require(shot, entity.shape() != null && entity.tone() != null && entity.material() != null
                && between(entity.x(), 0, 100) && between(entity.y(), 0, 100)
                && between(entity.width(), 5, 140) && between(entity.height(), 5, 140), "实体参数越界：" + entity.id());
            shapes.put(entity.id(), entity.shape());
            switch (entity.shape()) {
                case BALANCE -> require(shot, entity.balance() != null && between(entity.balance().tiltDegrees(), -25, 25)
                    && entity.proportion() == null && entity.timeline() == null,
                    "天平需要初始装载状态与 −25～25° 的梁角：" + entity.id());
                case PROPORTION -> require(shot, entity.proportion() != null
                    && between(entity.proportion().segments(), 1, 12)
                    && between(entity.proportion().filled(), 0, entity.proportion().segments())
                    && entity.balance() == null && entity.timeline() == null,
                    "比例条需要 1–12 段与 0–段数的初始已填段数：" + entity.id());
                case TIMELINE -> require(shot, entity.timeline() != null
                    && between(entity.timeline().nodes(), 2, 8)
                    && between(entity.timeline().current(), 0, entity.timeline().nodes() - 1)
                    && entity.balance() == null && entity.proportion() == null,
                    "时间线需要 2–8 个节点与合法的初始节点：" + entity.id());
                default -> require(shot, entity.balance() == null && entity.proportion() == null
                    && entity.timeline() == null, "只有组件实体支持专属参数：" + entity.id());
            }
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
            // camera 不是实体，形状为 null；Map.of 的 getOrDefault 不接受 null key。
            Shape shape = shapes.get(action.target());
            Set<Motion> typed = shape == null ? Set.of() : typedMotions(shape);
            if (COMPONENT_MOTIONS.contains(motion)) {
                require(shot, typed.contains(motion), "组件动作只能挂在对应组件上：" + action.target() + " / " + motion);
            } else {
                require(shot, typed.isEmpty(), "组件只接受专属动作：" + action.target() + " / " + motion);
            }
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
        // 空盘卸载是静默无效动作：画面不动、也不报错，审片只会说「没有动作」。按事件顺序推演装载状态直接拒。
        var balanceState = new java.util.HashMap<String, Balance>();
        entities.stream().filter(entity -> entity.shape() == Shape.BALANCE)
            .forEach(entity -> balanceState.put(entity.id(), entity.balance()));
        actions.stream().filter(action -> action.motion() == Motion.LOAD_LEFT || action.motion() == Motion.LOAD_RIGHT
                || action.motion() == Motion.UNLOAD_LEFT || action.motion() == Motion.UNLOAD_RIGHT)
            .sorted(java.util.Comparator.comparingInt(action -> shot.actions().get(action.event()).timeMs()))
            .forEach(action -> {
                Balance state = balanceState.get(action.target());
                boolean left = action.motion() == Motion.LOAD_LEFT || action.motion() == Motion.UNLOAD_LEFT;
                boolean load = action.motion() == Motion.LOAD_LEFT || action.motion() == Motion.LOAD_RIGHT;
                boolean loaded = left ? state.leftLoaded() : state.rightLoaded();
                require(shot, loaded != load, "天平" + (load ? "装载" : "卸载") + "与盘内状态矛盾："
                    + action.target() + " 的" + (left ? "左" : "右") + "盘当前" + (loaded ? "有" : "无") + "砝码");
                balanceState.put(action.target(), left ? new Balance(load, state.rightLoaded(), state.tiltDegrees())
                    : new Balance(state.leftLoaded(), load, state.tiltDegrees()));
            });
        // 比例条与时间线的越界增减在画面上是静默夹紧：画面不动、也不报错，按事件顺序推演直接拒。
        var proportionState = new java.util.HashMap<String, Proportion>();
        entities.stream().filter(entity -> entity.shape() == Shape.PROPORTION)
            .forEach(entity -> proportionState.put(entity.id(), entity.proportion()));
        var timelineState = new java.util.HashMap<String, Timeline>();
        entities.stream().filter(entity -> entity.shape() == Shape.TIMELINE)
            .forEach(entity -> timelineState.put(entity.id(), entity.timeline()));
        actions.stream()
            .filter(action -> action.motion() == Motion.PART_GROW || action.motion() == Motion.PART_SHRINK
                || action.motion() == Motion.ADVANCE)
            .sorted(java.util.Comparator.comparingInt(action -> shot.actions().get(action.event()).timeMs()))
            .forEach(action -> {
                if (action.motion() == Motion.ADVANCE) {
                    Timeline state = timelineState.get(action.target());
                    int parts = Math.max(1, (int) Math.round(action.amount() / 100.0 * (state.nodes() - 1)));
                    require(shot, state.current() + parts <= state.nodes() - 1,
                        "时间线前进越过末节点：" + action.target() + " 当前第 " + state.current() + " 个，共 " + state.nodes() + " 个");
                    timelineState.put(action.target(), new Timeline(state.nodes(), state.current() + parts));
                    return;
                }
                Proportion state = proportionState.get(action.target());
                int parts = Math.max(1, (int) Math.round(action.amount() / 100.0 * state.segments()));
                int filled = action.motion() == Motion.PART_GROW ? state.filled() + parts : state.filled() - parts;
                require(shot, between(filled, 0, state.segments()),
                    "比例条越界增减：" + action.target() + " 当前已填 " + state.filled() + "/" + state.segments()
                        + "，动作 " + (action.motion() == Motion.PART_GROW ? "增加" : "减少") + " " + parts + " 段");
                proportionState.put(action.target(), new Proportion(state.segments(), filled));
            });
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
