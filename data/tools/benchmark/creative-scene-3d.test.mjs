import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { runInNewContext } from 'node:vm';

const runtime = readFileSync(new URL(
    '../../../ruoyi-modules/ruoyi-heron/src/main/resources/director/creative-scene.js', import.meta.url), 'utf8');

/**
 * 3D 场景的测试壳：拦截 arc / moveTo 记录每次绘制的坐标与当时的 globalAlpha。
 * ctx 上的 save/restore 是空操作，所以 paint 里设置的 globalAlpha 会留在 proxy 上，
 * 正好用来断言「正面点比背面点亮」。
 */
function load3D(entity, actions, durationMs = 2600) {
    const spec = { light: 'SIDE', depth: '3d', durationMs, entities: [entity], actions };
    const arcs = [];
    const lines = [];
    const gradient = () => ({ addColorStop() {} });
    const ctx = new Proxy({
        createLinearGradient: gradient,
        createRadialGradient: gradient,
        arc: (x, y, r) => arcs.push({ x, y, r, alpha: ctx.globalAlpha }),
        moveTo: (x, y) => lines.push({ x, y }),
        lineTo: (x, y) => lines.push({ x, y })
    }, { get: (target, key) => key in target ? target[key] : () => {} });
    const canvas = { width: 1080, height: 1920, getContext: () => ctx };
    const colors = { '--bg': '#0c1417', '--fg': '#f3f0e8', '--accent': '#18b7c9' };
    let seek;
    runInNewContext(runtime, {
        document: { getElementById: id => id === 'scene' ? canvas : { textContent: JSON.stringify(spec) } },
        getComputedStyle: () => ({ getPropertyValue: key => colors[key] }),
        gsap: { timeline: () => ({ to(state, timeline) {
            seek = ms => {
                arcs.length = 0;
                lines.length = 0;
                state.ms = ms;
                timeline.onUpdate();
                return { arcs: [...arcs], lines: [...lines] };
            };
        } }) },
        window: { __timelines: {} }
    });
    return seek;
}

const globe = {
    id: 'globe', shape: 'GLOBE', x: 50, y: 46, width: 70, height: 70,
    tone: 'INK', material: 'MATTE',
    globe: { points: [{ lat: 31, lon: 121, value: 90 }, { lat: -23, lon: -46, value: 40 }] }
};

const axis = {
    id: 'bars', shape: 'AXIS_3D', x: 50, y: 52, width: 70, height: 55,
    tone: 'INK', material: 'MATTE',
    axis: { values: [30, 62, 88, 45, 71, 54], max: 100 }
};

const layer = {
    id: 'stack', shape: 'LAYER_3D', x: 50, y: 52, width: 65, height: 55,
    tone: 'INK', material: 'MATTE',
    layer: { weights: [12, 20, 8, 16] }
};

test('the globe keeps drawing while it spins, and the same moment twice is pixel-identical', () => {
    const seek = load3D(globe, [{ motion: 'SPIN', target: 'globe', startMs: 0, durationMs: 2600, amount: 100 }]);
    const start = seek(0);
    const middle = seek(1300);
    assert.ok(start.arcs.length > 0, '球面必须画出数据点');
    assert.ok(start.lines.length > 40, '经纬网格必须有足够线段');
    assert.notDeepEqual(middle.arcs.map(p => Math.round(p.x)), start.arcs.map(p => Math.round(p.x)));
    // 反向 seek 再回同一点，结果必须逐点一致：深度排序依赖稳定排序，不能有隐藏状态。
    seek(2600);
    assert.deepEqual(seek(1300), middle);
});

test('front-facing globe dots stay brighter than the ones behind the sphere', () => {
    const seek = load3D(globe, [{ motion: 'SPIN', target: 'globe', startMs: 0, durationMs: 2600, amount: 100 }]);
    const frame = seek(900);
    const alphas = frame.arcs.map(point => point.alpha);
    assert.ok(Math.max(...alphas) > 0.4, '正面点必须接近实心');
    assert.ok(Math.min(...alphas) < 0.35, '背面点必须压暗，否则球读成平面');
});

test('the bar field extends: taller bars mean higher projected tops', () => {
    const seek = load3D(axis, [{ motion: 'EXTEND', target: 'bars', startMs: 0, durationMs: 2000, amount: 80 }]);
    const early = seek(0);
    const late = seek(2000);
    const top = frame => Math.min(...frame.lines.map(point => point.y));
    assert.ok(top(late) < top(early) - 20,
        `EXTEND 必须让柱阵明显长高：early=${top(early)} late=${top(late)} lines=${early.lines.length}/${late.lines.length}`);
    assert.ok(late.lines.length >= early.lines.length);
});

test('the layer stack explodes: gaps widen instead of fading', () => {
    const seek = load3D(layer, [{ motion: 'EXPLODE', target: 'stack', startMs: 0, durationMs: 1800, amount: 90 }]);
    const spread = frame => {
        const ys = frame.lines.map(point => point.y);
        return Math.max(...ys) - Math.min(...ys);
    };
    const closed = seek(0);
    const open = seek(1800);
    assert.ok(spread(open) > spread(closed) * 1.15, 'EXPLODE 必须拉开层间距');
});
