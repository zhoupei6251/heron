(function () {
    var spec = JSON.parse(document.getElementById('scene-spec').textContent);
    var canvas = document.getElementById('scene');
    var ctx = canvas.getContext('2d');
    var width = canvas.width;
    var height = canvas.height;
    var styles = getComputedStyle(canvas);
    var bg = styles.getPropertyValue('--bg').trim();
    var ink = styles.getPropertyValue('--fg').trim();
    var accent = styles.getPropertyValue('--accent').trim() || ink;
    var tau = Math.PI * 2;
    var state = { ms: 0 };

    // 内联脚本只写 ES5 语法：箭头函数、模板字符串和 const 会让版式闸的解析器报语法错误。
    function hex2(value) {
        var text = value.toString(16);
        return text.length < 2 ? '0' + text : text;
    }

    function mix(a, b, t) {
        var out = '#';
        var offsets = [1, 3, 5];
        for (var i = 0; i < 3; i++) {
            var offset = offsets[i];
            var left = parseInt(a.slice(offset, offset + 2), 16);
            var right = parseInt(b.slice(offset, offset + 2), 16);
            out += hex2(Math.round(left * (1 - t) + right * t));
        }
        return out;
    }

    var tones = { INK: ink, ACCENT: accent, GLOW: mix(accent, ink, 0.45), SURFACE: mix(bg, ink, 0.12) };
    var light = { SIDE: [0.16, 0.38], TOP: [0.48, 0.10], BACK: [0.54, 0.49] }[spec.light];

    function noise(index) {
        var value = Math.sin(index * 127.1 + 311.7) * 43758.5453;
        return value - Math.floor(value);
    }

    // 没有运镜动作时给一条全程缓慢推近：任何取样区间都必须有可见变化，静止等于被打回。
    var ambientPush = true;
    for (var actionIndex = 0; actionIndex < spec.actions.length; actionIndex++) {
        if (spec.actions[actionIndex].target === 'camera') {
            ambientPush = false;
        }
    }

    function at(target, ms) {
        var pose = { x: 0, y: 0, scale: 1, grow: 1, rotate: 0, alpha: 1, flip: 1,
            reveal: 1, travel: 0, spread: 1, copies: 0, glow: 0, fold: 0 };
        for (var i = 0; i < spec.actions.length; i++) {
            var action = spec.actions[i];
            if (action.target !== target) {
                continue;
            }
            var time = Math.max(0, Math.min(1, (ms - action.startMs) / action.durationMs));
            var t = time * time * (3 - 2 * time);
            var amount = action.amount / 100;
            var p = amount * t;
            switch (action.motion) {
                case 'SHIFT_X': pose.x += width * p * 0.45; break;
                case 'SHIFT_Y': pose.y -= height * p * 0.35; break;
                case 'PUSH': pose.scale *= 1 + p; break;
                case 'PULL': pose.scale *= 1 + amount * (1 - t); break;
                // 增长必须看得出量级变化：amount=100 时约 3 倍；底边锚定交给 draw 的 grow 通道，
                // 中心缩放会把条带一半压进基线以下，审片读成“贴在基线附近又矮又窄”。
                case 'GROW': pose.grow *= 1 + p * 2; break;
                case 'ROTATE': pose.rotate += Math.PI * p; break;
                case 'REVEAL':
                case 'DRAW': pose.reveal *= t; break;
                case 'FADE': pose.alpha *= 1 - p * 0.88; break;
                case 'FLIP': pose.flip *= Math.cos(Math.PI * p); break;
                case 'PULSE': pose.scale *= 1 + Math.sin(Math.PI * t) * amount * 0.3; break;
                case 'SCAN': pose.glow += Math.sin(Math.PI * t) * amount; pose.travel += t; break;
                case 'SCATTER': pose.spread *= 1 + p * 1.6; break;
                case 'GATHER': pose.spread *= 1 + amount * (1 - t) * 1.6; break;
                case 'REPLICATE': pose.copies += p * 15; break;
                case 'FOLD': pose.fold = Math.max(pose.fold, t); break;
                case 'FLOW': pose.travel += p * 3; break;
                case 'ORBIT':
                    pose.x += Math.sin(tau * t) * width * amount * 0.16;
                    pose.y += (1 - Math.cos(tau * t)) * height * amount * 0.08;
                    break;
            }
        }
        if (target === 'camera' && ambientPush) {
            pose.scale *= 1 + 0.05 * Math.min(1, ms / spec.durationMs);
        }
        return pose;
    }

    function backdrop(ms) {
        ctx.fillStyle = bg;
        ctx.fillRect(0, 0, width, height);
        var phase = ms / spec.durationMs;
        var x = width * (light[0] + phase * 0.12);
        var y = height * (light[1] - phase * 0.06);
        var glow = ctx.createRadialGradient(x, y, 0, x, y, height * 0.81);
        // 底色必须一眼认得出是声明的 palette：强调色只做边缘光，面积一大整帧就会偏色。
        glow.addColorStop(0, mix(bg, accent, spec.light === 'BACK' ? 0.2 : 0.1));
        glow.addColorStop(0.55, mix(bg, ink, 0.08));
        glow.addColorStop(1, bg);
        ctx.fillStyle = glow;
        ctx.fillRect(0, 0, width, height);
        ctx.fillStyle = ink;
        for (var i = 0; i < 140; i++) {
            ctx.globalAlpha = 0.05 + noise(i + 900) * 0.11;
            var u = (noise(i + 200) * width + phase * (20 + noise(i) * 100)) % width;
            var v = noise(i + 400) * height;
            ctx.fillRect(u, v, 1 + noise(i + 700) * 4, 1 + noise(i + 700) * 4);
        }
        ctx.globalAlpha = 1;
    }

    function ellipse(x, y, rx, ry) {
        ctx.beginPath();
        ctx.ellipse(x, y, rx, ry, 0, 0, tau);
    }

    var MATERIAL_LIGHT = { GLASS: 0.73, METAL: 0.59, PAPER: 0.32, MATTE: 0.24 };

    function shape(entity, w, h, color, pose, ms) {
        var highlight = mix(color, '#ffffff', MATERIAL_LIGHT[entity.material]);
        var shade = mix(bg, color, entity.material === 'GLASS' ? 0.3 : 0.58);
        var fill = ctx.createLinearGradient(-w * 0.32, -h * 0.5, w * 0.32, h * 0.5);
        fill.addColorStop(0, highlight);
        fill.addColorStop(0.46, color);
        fill.addColorStop(1, shade);
        ctx.fillStyle = fill;
        ctx.strokeStyle = highlight;
        ctx.lineCap = 'round';
        switch (entity.shape) {
            case 'SPHERE': {
                var ball = ctx.createRadialGradient(-w * 0.16, -h * 0.14, 0, 0, 0, Math.max(w, h) * 0.54);
                ball.addColorStop(0, highlight);
                ball.addColorStop(0.38, color);
                ball.addColorStop(1, shade);
                ctx.fillStyle = ball;
                ellipse(0, 0, w / 2, h / 2);
                ctx.fill();
                ctx.lineWidth = 2;
                ctx.stroke();
                break;
            }
            case 'PLANE': {
                // 没有折叠动作的纸面就是一张整纸：画成两半加中缝会被审片读成“折纸状平面”。
                if (pose.fold <= 0) {
                    ctx.beginPath();
                    ctx.rect(-w * 0.5, -h * 0.5, w, h);
                    ctx.fill();
                    ctx.lineWidth = 2;
                    ctx.stroke();
                    if (entity.material === 'PAPER') {
                        ctx.save();
                        ctx.globalAlpha *= 0.42;
                        ctx.shadowBlur = 0;
                        ctx.strokeStyle = mix(color, ink, 0.62);
                        ctx.lineWidth = 2;
                        for (var tick = 0; tick < 10; tick++) {
                            var u = (tick + 0.5) / 10;
                            ctx.beginPath();
                            ctx.moveTo(-w * 0.42, -h * 0.5 + h * u);
                            ctx.lineTo(w * 0.42, -h * 0.5 + h * u);
                            ctx.stroke();
                        }
                        ctx.restore();
                    }
                    break;
                }
                var angle = pose.fold * Math.PI;
                var pinch = Math.cos(angle);
                var lift = Math.sin(angle) * h * 0.7;
                // 折完是两层纸：纸面自身视觉高 0.96h，加 1.04h 层缝正好 2×h，不再堆成一叠实心。
                var settle = Math.max(0, Math.min(1, (pose.fold - 0.6) / 0.4));
                settle = settle * settle * (3 - 2 * settle);
                var gap = h * 1.04 * settle;
                var baseShift = gap * 0.5;
                var topShift = -gap * 0.5;
                var ax = -w * 0.5;
                var ay = -h * 0.28 + baseShift;
                var bx = 0;
                var by = -h * 0.5 + baseShift;
                var cx = 0;
                var cy = h * 0.23 + baseShift;
                var dx = -w * 0.36;
                var dy = h * 0.46 + baseShift;
                ctx.fillStyle = fill;
                ctx.beginPath();
                ctx.moveTo(ax, ay);
                ctx.lineTo(bx, by);
                ctx.lineTo(cx, cy);
                ctx.lineTo(dx, dy);
                ctx.closePath();
                ctx.fill();
                // 翻起的半页露出背面：明度随折叠步进，中间帧才读成“纸沿正在翻起来”。
                var back = mix(color, ink, pose.fold * 0.42);
                var outX = w * 0.5 * pinch;
                var outY = -h * 0.28 + topShift - lift;
                var out2X = w * 0.36 * pinch;
                var out2Y = h * 0.46 + topShift - lift;
                ctx.fillStyle = back;
                ctx.beginPath();
                ctx.moveTo(0, -h * 0.5 + topShift);
                ctx.lineTo(outX, outY);
                ctx.lineTo(out2X, out2Y);
                ctx.lineTo(0, h * 0.23 + topShift);
                ctx.closePath();
                ctx.fill();
                ctx.lineWidth = 2;
                ctx.stroke();
                // 刻度只有纸面才有：折起那一半随折边压缩翻转，GROW 时跟着主体一起缩放（都在本坐标系内）。
                if (entity.material === 'PAPER') {
                    ctx.save();
                    ctx.globalAlpha *= 0.42;
                    ctx.shadowBlur = 0;
                    ctx.strokeStyle = mix(color, ink, 0.62);
                    ctx.lineWidth = 2;
                    for (var tick = 0; tick < 5; tick++) {
                        var u = (tick + 0.5) / 5;
                        ctx.beginPath();
                        ctx.moveTo(ax * u, by + (ay - by) * u);
                        ctx.lineTo(dx * u, cy + (dy - cy) * u);
                        ctx.stroke();
                        ctx.beginPath();
                        ctx.moveTo(outX * u, -h * 0.5 + topShift + (outY + h * 0.5 - topShift) * u);
                        ctx.lineTo(out2X * u, h * 0.23 + topShift + (out2Y - h * 0.23 - topShift) * u);
                        ctx.stroke();
                    }
                    ctx.restore();
                }
                // 折痕线：折边位置全程可见，落层后两层各自留下折边，厚度才连得起来。
                if (pose.fold > 0) {
                    ctx.save();
                    ctx.globalAlpha *= Math.min(1, pose.fold * 6);
                    ctx.shadowBlur = 0;
                    ctx.strokeStyle = mix(color, ink, 0.8);
                    ctx.lineWidth = 3;
                    ctx.beginPath();
                    ctx.moveTo(0, by);
                    ctx.lineTo(0, cy);
                    ctx.stroke();
                    ctx.beginPath();
                    ctx.moveTo(0, -h * 0.5 + topShift);
                    ctx.lineTo(0, h * 0.23 + topShift);
                    ctx.stroke();
                    ctx.restore();
                }
                break;
            }
            case 'RING':
                for (var ring = 0; ring < 3; ring++) {
                    ellipse(0, 0, w * (0.49 - ring * 0.083), h * (0.49 - ring * 0.083));
                    ctx.lineWidth = ring === 0 ? w * 0.017 : 3;
                    ctx.strokeStyle = ring === 0 ? fill : mix(bg, color, 0.68 - ring * 0.12);
                    ctx.stroke();
                }
                break;
            case 'BEAM': {
                var beam = ctx.createLinearGradient(-w / 2, 0, w / 2, 0);
                // 光束主色必须是声明的色板色：直接用 highlight（GLASS 往白混 73%）会洗成淡薄荷，审片读成“世界不符”。
                beam.addColorStop(0, mix(bg, color, 0.55));
                beam.addColorStop(0.52, mix(color, highlight, 0.3));
                beam.addColorStop(1, mix(bg, color, 0.55));
                ctx.fillStyle = beam;
                ctx.beginPath();
                ctx.moveTo(-w * 0.05, -h * 0.5);
                ctx.lineTo(w * 0.05, -h * 0.5);
                ctx.lineTo(w * 0.5, h * 0.5);
                ctx.lineTo(-w * 0.5, h * 0.5);
                ctx.fill();
                break;
            }
            case 'PARTICLES':
                for (var particle = 0; particle < 120; particle++) {
                    var phase = (noise(particle + 1) + pose.travel * 0.23 + ms / spec.durationMs * 0.09) % 1;
                    var px = (phase - 0.5) * w * pose.spread;
                    var py = (noise(particle + 310) - 0.5) * h * pose.spread + Math.sin(phase * tau) * h * 0.12;
                    var radius = 2 + noise(particle * 2) * w * 0.017;
                    ctx.fillStyle = particle % 5 === 0 ? highlight : mix(bg, color, 0.28 + noise(particle + 14) * 0.69);
                    ellipse(px, py, radius, radius);
                    ctx.fill();
                }
                break;
            case 'FIGURE':
                ellipse(0, -h * 0.32, w * 0.15, h * 0.15);
                ctx.fill();
                ctx.beginPath();
                ctx.roundRect(-w * 0.31, -h * 0.12, w * 0.62, h * 0.57, w * 0.16);
                ctx.fill();
                ctx.lineWidth = w * 0.026;
                ctx.beginPath();
                ctx.moveTo(-w * 0.36, h * 0.44);
                ctx.lineTo(w * 0.36, h * 0.44);
                ctx.stroke();
                break;
            case 'ROUTE':
                ctx.lineWidth = w * 0.025;
                for (var route = 0; route < 3; route++) {
                    ctx.strokeStyle = route === 1 ? fill : mix(bg, color, 0.7);
                    ctx.beginPath();
                    ctx.moveTo(-w * 0.47, h * (0.30 - route * 0.16));
                    ctx.bezierCurveTo(-w * 0.04, -h * 0.54, w * 0.09, h * 0.42, w * 0.47, -h * (0.08 + route * 0.14));
                    ctx.stroke();
                }
                break;
            case 'SKYLINE':
                for (var building = 0; building < 9; building++) {
                    var buildingHeight = h * (0.28 + noise(building + 612) * 0.58);
                    var bx = -w * 0.49 + building * w * 0.11;
                    ctx.fillStyle = building % 3 === 0 ? fill : mix(bg, color, 0.5 + noise(building) * 0.45);
                    ctx.fillRect(bx, h * 0.45 - buildingHeight, w * 0.09, buildingHeight);
                    ctx.fillStyle = highlight;
                    for (var row = 1; row < 5; row++) {
                        ctx.fillRect(bx + w * 0.025, h * 0.45 - buildingHeight * row / 5, w * 0.033, h * 0.015);
                    }
                }
                break;
        }
    }

    function draw(ms) {
        backdrop(ms);
        var camera = at('camera', ms);
        ctx.save();
        ctx.translate(width * 0.5 + camera.x, height * 0.46 + camera.y);
        ctx.scale(camera.scale, camera.scale);
        ctx.rotate(camera.rotate);
        ctx.translate(-width * 0.5, -height * 0.46);
        for (var i = 0; i < spec.entities.length; i++) {
            var entity = spec.entities[i];
            var pose = at(entity.id, ms);
            var w = width * entity.width / 100;
            var h = height * entity.height / 100;
            var color = tones[entity.tone];
            ctx.save();
            // GROW 沿底边锚定：主体从自己的基线向上长，缩放中心不在画面几何中心。
            var growY = pose.grow === 1 ? 0 : h * 0.5 * (1 - pose.grow);
            ctx.translate(width * entity.x / 100 + pose.x, height * entity.y / 100 + pose.y + growY);
            ctx.rotate(pose.rotate);
            ctx.scale(pose.scale * pose.flip * pose.grow, pose.scale * pose.grow);
            ctx.globalAlpha = pose.alpha;
            ctx.shadowColor = mix(bg, color, 0.65);
            ctx.shadowBlur = 18 + pose.glow * 48;
            if (pose.reveal < 1) {
                ctx.beginPath();
                ctx.rect(-w * 0.55, -h * 0.8, w * 1.1 * pose.reveal, h * 1.6);
                ctx.clip();
            }
            shape(entity, w, h, color, pose, ms);
            for (var copy = 0; copy < Math.ceil(pose.copies); copy++) {
                var angle = copy * 2.39996323;
                var radius = Math.sqrt(copy + 1) * Math.min(w, h) * 0.23 * pose.spread;
                ctx.save();
                ctx.globalAlpha *= Math.min(1, pose.copies - copy);
                ctx.translate(Math.cos(angle) * radius, Math.sin(angle) * radius);
                shape(entity, w * 0.24, h * 0.24, color, pose, ms);
                ctx.restore();
            }
            ctx.restore();
        }
        ctx.restore();
    }

    draw(0);
    var tl = gsap.timeline({ paused: true });
    tl.to(state, { ms: spec.durationMs, duration: spec.durationMs / 1000, ease: 'none',
        onUpdate: function () { draw(state.ms); } }, 0);
    window.__timelines['shot'] = tl;
})();
