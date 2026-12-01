/* HeronKit v1：镜头货架（仓库自有，跨片复用）。
 * 外链进每个镜头：<script src="vendor/heron-kit.js"></script>，放在 gsap 之后、镜头内联脚本之前。
 * 契约（每个函数都满足）：
 *   1 时间的纯函数：渲染只看毫秒数，不读时钟、不用随机数、不留上一帧状态。
 *   2 动画只动 transform 与 opacity；count 例外，只在文字变化时写 textContent。
 *   3 单写者：交给 k.motion 的元素从此归 kit 写 transform/opacity，镜头代码只动它里面的内层。
 *   4 颜色只读令牌（--bg / --fg / --accent）。
 *   5 分层固定（HeronKit.Z），装饰层 pointer-events:none。
 *   6 动作幅度下限 10%，不够自动抬到 10% 并返回实际值。
 *   7 不联网、不用模块语法、只写 ES5（版式闸的内联解析器不认新语法）。
 * 用法与已知坑见 reference-cards/heron-kit/*.md。
 */
var HeronKit = (function () {
    "use strict";

    var TAU = Math.PI * 2;
    var MIN_AMOUNT = 0.1;
    /** 分层常量：背景 0、装饰 2、主体 10、特效 14、文字 20。 */
    var Z = { bg: 0, deco: 2, subject: 10, fx: 14, text: 20 };
    /** 主体框占画布的百分比。平台安全区按 hyperframes 的定义是 X 120..780、Y 288..1248（竖屏 1080x1920）；
     * 顶边额外留约 60px：Noto Sans SC 的字形内容区比 line-height:1.1 的行框高，贴顶的大字会探出行框约 24px，只留几像素余量会被判出界。
     * 宽 58%（>=55%）。 */
    var BOX = { left: 12.5, top: 18, width: 58, height: 46 };
    var VERBS = { SHIFT_X: 1, SHIFT_Y: 1, PUSH: 1, PULL: 1, GROW: 1, ROTATE: 1, FADE: 1, FLIP: 1, PULSE: 1, ORBIT: 1 };

    function clamp01(v) {
        return v < 0 ? 0 : (v > 1 ? 1 : v);
    }

    function ease(t) {
        var c = clamp01(t);
        return c * c * (3 - 2 * c);
    }

    function lerp(a, b, t) {
        return a + (b - a) * t;
    }

    function round2(v) {
        return Math.round(v * 100) / 100;
    }

    function parseColor(text) {
        var s = String(text || "").replace(/^\s+|\s+$/g, "");
        var m = /^#([0-9a-f]{3}|[0-9a-f]{6})$/i.exec(s);
        if (m) {
            var h = m[1];
            if (h.length === 3) {
                h = h.charAt(0) + h.charAt(0) + h.charAt(1) + h.charAt(1) + h.charAt(2) + h.charAt(2);
            }
            return [parseInt(h.slice(0, 2), 16), parseInt(h.slice(2, 4), 16), parseInt(h.slice(4, 6), 16)];
        }
        m = /^rgba?\(\s*(\d+)[ ,]+(\d+)[ ,]+(\d+)/i.exec(s);
        return m ? [+m[1], +m[2], +m[3]] : null;
    }

    function mixColor(a, b, t) {
        return [Math.round(lerp(a[0], b[0], t)), Math.round(lerp(a[1], b[1], t)), Math.round(lerp(a[2], b[2], t))];
    }

    function rgb(c) {
        return "rgb(" + c[0] + "," + c[1] + "," + c[2] + ")";
    }

    function rgba(c, alpha) {
        return "rgba(" + c[0] + "," + c[1] + "," + c[2] + "," + alpha + ")";
    }

    function begin(opts) {
        var options = opts || {};
        var root = typeof options.root === "string" ? document.querySelector(options.root)
            : (options.root || document.querySelector("[data-composition-id]"));
        if (!root) {
            throw new Error("HeronKit.begin：找不到根节点 " + options.root);
        }
        var durationMs = +options.durationMs;
        if (!(durationMs > 0)) {
            throw new Error("HeronKit.begin：durationMs 必须是正数毫秒，收到 " + options.durationMs);
        }
        var size = {
            w: parseFloat(root.getAttribute("data-width")) || root.clientWidth || 1080,
            h: parseFloat(root.getAttribute("data-height")) || root.clientHeight || 1920
        };
        if (window.getComputedStyle(root).position === "static") {
            root.style.position = "relative";
        }
        root.style.overflow = "hidden";

        var state = { ms: 0 };
        var items = [];
        var hosts = [];
        var counters = [];
        var sweeps = [];
        var backdrops = [];
        var api = { size: size, durationMs: durationMs };

        function palette() {
            var styles = window.getComputedStyle(root);
            var bg = parseColor(styles.getPropertyValue("--bg"));
            var fg = parseColor(styles.getPropertyValue("--fg"));
            var accent = parseColor(styles.getPropertyValue("--accent")) || fg;
            return bg && fg ? { bg: bg, fg: fg, accent: accent } : null;
        }

        function ownerOf(el) {
            for (var i = 0; i < hosts.length; i++) {
                if (hosts[i].host === el) {
                    return hosts[i].outer;
                }
            }
            return el;
        }

        function slot(el) {
            for (var i = 0; i < items.length; i++) {
                if (items[i].el === el) {
                    return items[i];
                }
            }
            var item = { el: el, actions: [], fades: false, last: "",
                w: el.offsetWidth || size.w * 0.5, h: el.offsetHeight || size.h * 0.3 };
            items.push(item);
            return item;
        }

        /** 一个元素在 ms 时刻的姿态：所有动作从零叠加，没有状态。 */
        function pose(item, ms) {
            var p = { x: 0, y: 0, sx: 1, sy: 1, rot: 0, alpha: 1 };
            for (var i = 0; i < item.actions.length; i++) {
                var a = item.actions[i];
                var t = ease((ms - a.atMs) / a.durMs);
                var v = a.amount * t;
                var s;
                switch (a.verb) {
                    case "SHIFT_X": p.x += item.w * v; break;
                    case "SHIFT_Y": p.y -= item.h * v; break;
                    case "PUSH": p.sx *= 1 + v; p.sy *= 1 + v; break;
                    case "PULL": s = 1 + a.amount * (1 - t); p.sx *= s; p.sy *= s; break;
                    case "GROW":
                        s = Math.max(0.05, 1 + v);
                        p.sx *= s; p.sy *= s;
                        p.y += item.h * 0.5 * (1 - s);
                        break;
                    case "ROTATE": p.rot += 180 * v; break;
                    case "FLIP": p.sx *= 1 - 2 * v; break;
                    case "PULSE":
                        s = 1 + Math.sin(Math.PI * t) * a.amount;
                        p.sx *= s; p.sy *= s;
                        break;
                    case "ORBIT":
                        p.x += Math.sin(TAU * t) * item.w * a.amount;
                        p.y -= (1 - Math.cos(TAU * t)) * item.h * a.amount * 0.5;
                        break;
                    case "FADE": p.alpha *= lerp(a.from, a.to, t); break;
                }
            }
            return p;
        }

        function formatNumber(c, value) {
            var text = value.toFixed(c.decimals);
            if (c.group) {
                var parts = text.split(".");
                parts[0] = parts[0].replace(/\B(?=(\d{3})+(?!\d))/g, ",");
                text = parts.join(".");
            }
            return c.prefix + text + c.suffix;
        }

        function render(ms) {
            var i;
            for (i = 0; i < items.length; i++) {
                var item = items[i];
                var p = pose(item, ms);
                var css = "translate(" + round2(p.x) + "px," + round2(p.y) + "px) rotate(" + round2(p.rot)
                    + "deg) scale(" + round2(p.sx) + "," + round2(p.sy) + ")";
                var key = css + (item.fades ? "|" + round2(p.alpha) : "");
                if (key !== item.last) {
                    item.el.style.transform = css;
                    if (item.fades) {
                        item.el.style.opacity = round2(p.alpha);
                    }
                    item.last = key;
                }
            }
            for (i = 0; i < counters.length; i++) {
                var c = counters[i];
                var text = formatNumber(c, lerp(c.from, c.to, ease((ms - c.atMs) / c.durMs)));
                if (text !== c.last) {
                    c.el.textContent = text;
                    c.last = text;
                }
            }
            for (i = 0; i < sweeps.length; i++) {
                var w = sweeps[i];
                var raw = (ms - w.atMs) / w.durMs;
                var inside = raw > 0 && raw < 1;
                var e = ease(raw);
                w.bar.style.opacity = inside ? round2(Math.sin(Math.PI * e) * w.peak) : 0;
                w.bar.style.transform = "translateX(" + round2(lerp(-w.bw, w.hostW, e)) + "px) skewX(-18deg)";
            }
            for (i = 0; i < backdrops.length; i++) {
                backdrops[i].style.transform = "scale(" + round2(1 + 0.06 * clamp01(ms / durationMs)) + ")";
            }
        }

        /** 分层底：渐变、光晕、静态纹理，全部由令牌派生；整层全程缓慢推近，保证镜头从不静止。 */
        api.backdrop = function (o) {
            var cfg = o || {};
            var pal = palette();
            var layer = document.createElement("div");
            var background = "var(--bg)";
            if (pal) {
                var deep = mixColor(pal.bg, [0, 0, 0], 0.35);
                background = "radial-gradient(70% 45% at 28% 22%," + rgb(mixColor(pal.bg, pal.accent, 0.22)) + ",transparent 70%),"
                    + "radial-gradient(90% 60% at 80% 85%," + rgba(pal.accent, 0.1) + ",transparent 70%),"
                    + "linear-gradient(180deg," + rgb(pal.bg) + "," + rgb(deep) + ")";
                if (cfg.texture !== false) {
                    background = "repeating-linear-gradient(0deg," + rgba(pal.fg, 0.03) + " 0," + rgba(pal.fg, 0.03)
                        + " 2px,transparent 2px,transparent 5px)," + background;
                }
            }
            layer.setAttribute("data-hk", "backdrop");
            layer.style.cssText = "position:absolute;left:-6%;top:-6%;width:112%;height:112%;z-index:" + Z.bg
                + ";pointer-events:none;background:" + background + ";";
            root.insertBefore(layer, root.firstChild);
            backdrops.push(layer);
            return layer;
        };

        /** 安全区主体容器：返回内层 host，kit 持有外层；把本镜主体画进 host 即可。 */
        api.subject = function () {
            var outer = document.createElement("div");
            var host = document.createElement("div");
            outer.setAttribute("data-hk", "subject");
            outer.style.cssText = "position:absolute;left:" + BOX.left + "%;top:" + BOX.top + "%;width:" + BOX.width
                + "%;height:" + BOX.height + "%;z-index:" + Z.subject + ";transform-origin:50% 50%;";
            host.style.cssText = "position:relative;width:100%;height:100%;display:flex;align-items:center;justify-content:center;";
            outer.appendChild(host);
            root.appendChild(outer);
            hosts.push({ host: host, outer: outer });
            return host;
        };

        /** 动作：amount 是主体尺寸的比例，低于 10% 自动抬到 10%；返回实际幅度。 */
        api.motion = function (el, verb, o) {
            var cfg = o || {};
            if (!VERBS[verb]) {
                throw new Error("HeronKit.motion：未知动作 " + verb + "，可用：" + Object.keys(VERBS).join("/"));
            }
            if (!el) {
                throw new Error("HeronKit.motion：元素为空（动作 " + verb + "）");
            }
            var atMs = Math.max(0, +cfg.atMs || 0);
            var durMs = cfg.durMs > 0 ? +cfg.durMs : 600;
            if (atMs + durMs > durationMs) {
                durMs = Math.max(100, durationMs - atMs);
            }
            var action = { verb: verb, atMs: atMs, durMs: durMs, amount: 0, from: 1, to: 0 };
            var target = slot(ownerOf(el));
            var actual;
            if (verb === "FADE") {
                var from = clamp01(cfg.from == null ? 1 : +cfg.from);
                var to = clamp01(cfg.to == null ? 0 : +cfg.to);
                if (Math.abs(to - from) < MIN_AMOUNT) {
                    to = clamp01(from + (to < from ? -MIN_AMOUNT : MIN_AMOUNT));
                }
                action.from = from;
                action.to = to;
                actual = Math.abs(to - from);
                target.fades = true;
            } else {
                var requested = cfg.amount == null ? 0.3 : +cfg.amount;
                actual = (requested < 0 ? -1 : 1) * Math.max(Math.abs(requested), MIN_AMOUNT);
                action.amount = actual;
            }
            target.actions.push(action);
            return actual;
        };

        /** 计数器：时间的纯函数，seek 到任意帧结果一致；数字宽度会变，容器请居中或给定宽度。 */
        api.count = function (el, o) {
            var cfg = o || {};
            var from = +cfg.from;
            var to = +cfg.to;
            if (!el || isNaN(from) || isNaN(to)) {
                throw new Error("HeronKit.count：需要元素与数值 from/to");
            }
            el.style.fontVariantNumeric = "tabular-nums";
            counters.push({ el: el, from: from, to: to, atMs: Math.max(0, +cfg.atMs || 0),
                durMs: cfg.durMs > 0 ? +cfg.durMs : 800, decimals: cfg.decimals | 0, group: !!cfg.group,
                prefix: cfg.prefix || "", suffix: cfg.suffix || "", last: null });
        };

        /** 扫光：一条令牌色光带横扫 host，裁在 host 内；只动 transform 与 opacity。 */
        api.sweep = function (o) {
            var cfg = o || {};
            var host = cfg.host || (hosts.length ? hosts[hosts.length - 1].host : root);
            if (window.getComputedStyle(host).position === "static") {
                host.style.position = "relative";
            }
            if (cfg.clip !== false) {
                host.style.overflow = "hidden";
            }
            var hostW = host.offsetWidth || size.w * BOX.width / 100;
            var bw = Math.round(hostW * (cfg.widthRatio > 0 ? +cfg.widthRatio : 0.22));
            var bar = document.createElement("div");
            bar.setAttribute("data-hk", "sweep");
            bar.style.cssText = "position:absolute;top:0;bottom:0;left:0;width:" + bw + "px;opacity:0;z-index:" + Z.fx
                + ";pointer-events:none;background:linear-gradient(90deg,transparent,var(--accent),transparent);";
            host.appendChild(bar);
            sweeps.push({ bar: bar, bw: bw, hostW: hostW, atMs: Math.max(0, +cfg.atMs || 0),
                durMs: cfg.durMs > 0 ? +cfg.durMs : 1000, peak: cfg.opacity > 0 ? +cfg.opacity : 0.4 });
            return bar;
        };

        /** 把全部渲染挂到同一条暂停时间线：先 render(0) 保证首帧就绪，再随播放头重绘。
         *  首帧确定性：渲染器抓首帧时 seek 到精确 t=0，时长为 0 位置的 tl.add 回调不会执行——
         *  所以 kit 不用 tl.add 放「初始就位」逻辑，元素在创建时就是最终姿态，t=0 无需任何回调。 */
        api.mount = function (tl) {
            if (!tl || typeof tl.to !== "function") {
                throw new Error("HeronKit.mount：需要 gsap.timeline({ paused: true })");
            }
            render(0);
            tl.to(state, { ms: durationMs, duration: durationMs / 1000, ease: "none",
                onUpdate: function () { render(state.ms); } }, 0);
            return tl;
        };

        return api;
    }

    return { begin: begin, Z: Z, MIN_AMOUNT: MIN_AMOUNT, version: "1" };
}());
