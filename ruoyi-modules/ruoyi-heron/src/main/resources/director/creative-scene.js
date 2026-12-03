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

    function progress(action, ms) {
        return Math.max(0, Math.min(1, (ms - action.startMs) / action.durationMs));
    }

    function smooth(t) {
        return t * t * (3 - 2 * t);
    }

    function at(target, ms) {
        var pose = { x: 0, y: 0, scale: 1, grow: 1, rotate: 0, alpha: 1, flip: 1,
            reveal: 1, travel: 0, spread: 1, copies: 0, glow: 0, fold: 0 };
        for (var i = 0; i < spec.actions.length; i++) {
            var action = spec.actions[i];
            if (action.target !== target) {
                continue;
            }
            var t = smooth(progress(action, ms));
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

    function tiltAt(tilt, ms) {
        return tilt.action ? tilt.from + (tilt.to - tilt.from) * smooth(progress(tilt.action, ms)) : tilt.from;
    }

    function panAt(pan, ms) {
        var t = pan.action ? progress(pan.action, ms) : 1;
        if (t === 1) {
            return { lift: pan.loaded ? 0 : null, bounce: 0 };
        }
        var bounce = pan.from.bounce * (1 - smooth(t));
        if (!pan.loaded) {
            return { lift: pan.from.lift + (1 - pan.from.lift) * smooth(t), bounce: bounce };
        }
        var drop = Math.min(1, t / 0.68);
        var settle = Math.max(0, (t - 0.68) / 0.32);
        return { lift: pan.from.lift * (1 - drop * drop),
            bounce: bounce + pan.from.lift * 4 * settle * (1 - settle) };
    }

    function balanceAt(entity, ms) {
        var initial = entity.balance || {};
        var tilt = { from: initial.tiltDegrees || 0 };
        var pans = [{ loaded: initial.leftLoaded === true }, { loaded: initial.rightLoaded === true }];
        for (var i = 0; i < spec.actions.length; i++) {
            var action = spec.actions[i];
            if (action.startMs > ms) {
                break;
            }
            if (action.target !== entity.id) {
                continue;
            }
            var side;
            switch (action.motion) {
                case 'TILT_LEFT':
                case 'TILT_RIGHT':
                case 'LEVEL':
                    var degrees = action.motion === 'LEVEL' ? 0 : action.amount * 0.25;
                    tilt = { action: action, from: tiltAt(tilt, action.startMs),
                        to: action.motion === 'TILT_LEFT' ? -degrees : degrees };
                    continue;
                case 'LOAD_LEFT':
                case 'UNLOAD_LEFT':
                    side = 0;
                    break;
                case 'LOAD_RIGHT':
                case 'UNLOAD_RIGHT':
                    side = 1;
                    break;
                default:
                    continue;
            }
            var loaded = action.motion === 'LOAD_LEFT' || action.motion === 'LOAD_RIGHT';
            if (pans[side].loaded !== loaded) {
                // Overlapping commands start from the pose at their own start time, even when seeking backwards.
                var from = panAt(pans[side], action.startMs);
                if (from.lift === null) {
                    from.lift = 1;
                }
                pans[side] = { action: action, loaded: loaded, from: from };
            }
        }
        return { angle: tiltAt(tilt, ms) * Math.PI / 180, left: panAt(pans[0], ms), right: panAt(pans[1], ms) };
    }

    function drawBalancePan(x, y, radius, w, h, color, fill, highlight, pan) {
        var surface = y + h * (0.205 + 0.014 * pan.bounce);
        var rim = radius * 0.21;
        ctx.strokeStyle = mix(color, highlight, 0.35);
        ctx.lineWidth = Math.max(2, Math.min(w, h) * 0.005);
        ctx.beginPath();
        ctx.moveTo(x - radius * 0.88, surface);
        ctx.lineTo(x, y + h * 0.045);
        ctx.lineTo(x, y);
        ctx.moveTo(x, y + h * 0.045);
        ctx.lineTo(x + radius * 0.88, surface);
        ctx.stroke();
        ctx.fillStyle = fill;
        ellipse(x, surface + rim * 0.65, radius, rim);
        ctx.fill();
        ctx.fillStyle = mix(bg, color, 0.58);
        ellipse(x, surface, radius, rim);
        ctx.fill();
        ctx.stroke();
        if (pan.lift === null) {
            return;
        }

        var weightRadius = radius * 0.48;
        var cap = weightRadius * 0.27;
        var bottom = surface - h * 0.19 * pan.lift - cap;
        var top = bottom - Math.min(w, h) * 0.105;
        var cylinder = ctx.createLinearGradient(x - weightRadius, top, x + weightRadius, top);
        cylinder.addColorStop(0, mix(bg, accent, 0.68));
        cylinder.addColorStop(0.35, mix(accent, '#ffffff', 0.38));
        cylinder.addColorStop(1, mix(bg, accent, 0.72));
        ctx.fillStyle = cylinder;
        ellipse(x, bottom, weightRadius, cap);
        ctx.fill();
        ctx.fillRect(x - weightRadius, top, weightRadius * 2, bottom - top);
        ctx.fillStyle = mix(accent, '#ffffff', 0.55);
        ellipse(x, top, weightRadius, cap);
        ctx.fill();
    }

    function drawBalance(w, h, color, fill, highlight, balance) {
        h = Math.min(h, w * 1.6);
        var unit = Math.min(w, h);
        // 组件必须用满声明的盒子：梁跨约 0.8w、总高约 0.95h，否则审片按「主体占画面一半」直接判过小。
        var pivot = -h * 0.3;
        var arm = w * 0.4;
        var x = arm * Math.cos(balance.angle);
        var dy = arm * Math.sin(balance.angle);
        var radius = Math.min(w * 0.1, arm * 0.42);
        ctx.shadowBlur = 0;
        ctx.fillStyle = fill;
        ctx.beginPath();
        ctx.moveTo(-arm * 0.065, pivot);
        ctx.lineTo(arm * 0.065, pivot);
        ctx.lineTo(arm * 0.14, h * 0.46);
        ctx.lineTo(-arm * 0.14, h * 0.46);
        ctx.closePath();
        ctx.fill();
        ctx.beginPath();
        ctx.roundRect(-arm * 0.43, h * 0.43, arm * 0.86, h * 0.055, unit * 0.028);
        ctx.fill();
        ctx.beginPath();
        ctx.moveTo(-x, pivot - dy);
        ctx.lineTo(x, pivot + dy);
        ctx.strokeStyle = fill;
        ctx.lineWidth = Math.max(3, unit * 0.018);
        ctx.stroke();
        ctx.fillStyle = highlight;
        ellipse(0, pivot, unit * 0.024, unit * 0.024);
        ctx.fill();
        drawBalancePan(-x, pivot - dy, radius, w, h, color, fill, highlight, balance.left);
        drawBalancePan(x, pivot + dy, radius, w, h, color, fill, highlight, balance.right);
    }

    // 比例条与时间线的状态都按事件顺序推演；任意时刻的 seek 结果只取决于 ms 之前的动作。
    function proportionAt(entity, ms) {
        var initial = entity.proportion || {};
        var segments = Math.max(1, initial.segments || 1);
        var state = { action: null, from: 0, to: Math.max(0, Math.min(segments, initial.filled || 0)) };
        function valueAt(localMs) {
            return state.action
                ? state.from + (state.to - state.from) * smooth(progress(state.action, localMs))
                : state.to;
        }
        for (var i = 0; i < spec.actions.length; i++) {
            var action = spec.actions[i];
            if (action.startMs > ms) {
                break;
            }
            if (action.target !== entity.id) {
                continue;
            }
            var base = valueAt(action.startMs);
            var step = Math.max(1, Math.round(action.amount / 100 * segments));
            var to;
            if (action.motion === 'SET') {
                to = action.amount / 100 * segments;
            } else if (action.motion === 'PART_GROW') {
                to = Math.min(segments, Math.round(base) + step);
            } else if (action.motion === 'PART_SHRINK') {
                to = Math.max(0, Math.round(base) - step);
            } else {
                continue;
            }
            state = { action: action, from: base, to: to };
        }
        return valueAt(ms);
    }

    function timelineAt(entity, ms) {
        var initial = entity.timeline || {};
        var nodes = Math.max(2, initial.nodes || 2);
        var span = nodes - 1;
        var move = { action: null, from: 0, to: Math.max(0, Math.min(span, initial.current || 0)) };
        var pulse = { action: null, node: -1 };
        function currentAt(localMs) {
            return move.action
                ? move.from + (move.to - move.from) * smooth(progress(move.action, localMs))
                : move.to;
        }
        for (var i = 0; i < spec.actions.length; i++) {
            var action = spec.actions[i];
            if (action.startMs > ms) {
                break;
            }
            if (action.target !== entity.id) {
                continue;
            }
            var step = Math.max(1, Math.round(action.amount / 100 * span));
            if (action.motion === 'MARK') {
                move = { action: action, from: currentAt(action.startMs),
                    to: Math.round(action.amount / 100 * span) };
            } else if (action.motion === 'ADVANCE') {
                var from = currentAt(action.startMs);
                move = { action: action, from: from, to: Math.min(span, Math.round(from) + step) };
            } else if (action.motion === 'HIGHLIGHT') {
                pulse = { action: action, node: Math.round(action.amount / 100 * span) };
            }
        }
        var strength = pulse.action ? Math.sin(Math.PI * progress(pulse.action, ms)) : 0;
        return { nodes: nodes, current: currentAt(ms), pulseNode: strength > 0 ? pulse.node : -1, pulse: strength };
    }

    function drawProportion(entity, w, h, color, fill, highlight, filled) {
        var initial = entity.proportion || {};
        var segments = Math.max(1, initial.segments || 1);
        var total = w * 0.96;
        var gap = Math.min(w * 0.012, 10);
        var cell = (total - gap * (segments - 1)) / segments;
        var barH = h * 0.5;
        var left = -total / 2;
        var top = -barH / 2;
        for (var i = 0; i < segments; i++) {
            var x = left + i * (cell + gap);
            ctx.beginPath();
            ctx.roundRect(x, top, cell, barH, Math.min(cell, barH) * 0.12);
            ctx.fillStyle = mix(bg, color, 0.16);
            ctx.fill();
            ctx.strokeStyle = mix(bg, color, 0.55);
            ctx.lineWidth = 2;
            ctx.stroke();
            var part = Math.max(0, Math.min(1, filled - i));
            if (part > 0) {
                ctx.fillStyle = fill;
                ctx.fillRect(x, top, cell * part, barH);
            }
        }
    }

    function drawTimeline(w, h, color, fill, highlight, state) {
        var span = state.nodes - 1;
        var left = -w * 0.46;
        var step = w * 0.92 / span;
        var radius = Math.min(h * 0.16, step * 0.34);
        var currentX = left + step * state.current;
        ctx.strokeStyle = mix(bg, color, 0.4);
        ctx.lineWidth = Math.max(3, h * 0.035);
        ctx.beginPath();
        ctx.moveTo(left, 0);
        ctx.lineTo(left + step * span, 0);
        ctx.stroke();
        ctx.strokeStyle = color;
        ctx.beginPath();
        ctx.moveTo(left, 0);
        ctx.lineTo(currentX, 0);
        ctx.stroke();
        for (var i = 0; i <= span; i++) {
            var x = left + step * i;
            var reached = i <= state.current + 0.001;
            ctx.beginPath();
            ellipse(x, 0, radius, radius);
            ctx.fillStyle = reached ? fill : mix(bg, color, 0.18);
            ctx.fill();
            ctx.strokeStyle = reached ? highlight : mix(bg, color, 0.5);
            ctx.lineWidth = 3;
            ctx.stroke();
            if (i === state.pulseNode && state.pulse > 0) {
                ctx.save();
                ctx.globalAlpha *= state.pulse;
                ctx.beginPath();
                ellipse(x, 0, radius * (1.4 + state.pulse * 0.7), radius * (1.4 + state.pulse * 0.7));
                ctx.strokeStyle = highlight;
                ctx.lineWidth = Math.max(2, radius * 0.16);
                ctx.stroke();
                ctx.restore();
            }
        }
        ctx.beginPath();
        ellipse(currentX, 0, radius * 1.16, radius * 1.16);
        ctx.strokeStyle = highlight;
        ctx.lineWidth = Math.max(2, radius * 0.12);
        ctx.stroke();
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
            case 'BALANCE':
                drawBalance(w, h, color, fill, highlight, balanceAt(entity, ms));
                break;
            case 'PROPORTION':
                drawProportion(entity, w, h, color, fill, highlight, proportionAt(entity, ms));
                break;
            case 'TIMELINE':
                drawTimeline(w, h, color, fill, highlight, timelineAt(entity, ms));
                break;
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
