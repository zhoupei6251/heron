import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { runInNewContext } from 'node:vm';

const runtime = readFileSync(new URL(
  '../../../ruoyi-modules/ruoyi-heron/src/main/resources/director/creative-scene.js', import.meta.url), 'utf8');

function loadScene(actions, timeline) {
  const shape = {
    id: 'story', shape: 'TIMELINE', x: 50, y: 45, width: 85, height: 26,
    tone: 'INK', material: 'MATTE', timeline,
  };
  const spec = { light: 'SIDE', durationMs: 3000, entities: [shape], actions };
  let rings = [];
  const gradient = () => ({ addColorStop() {} });
  const ctx = new Proxy({
    createLinearGradient: gradient,
    createRadialGradient: gradient,
    ellipse: (x, y, rx, ry) => rings.push({ x, y, rx, ry }),
  }, { get: (target, key) => target[key] ?? (() => {}) });
  const canvas = { width: 1080, height: 1920, getContext: () => ctx };
  const colors = { '--bg': '#fbefe3', '--fg': '#3d2b1f', '--accent': '#c23a26' };
  let seek;
  runInNewContext(runtime, {
    document: { getElementById: id => id === 'scene' ? canvas : { textContent: JSON.stringify(spec) } },
    getComputedStyle: () => ({ getPropertyValue: key => colors[key] }),
    gsap: { timeline: () => ({ to(state, timeline) {
      seek = ms => {
        rings = [];
        state.ms = ms;
        timeline.onUpdate();
        return rings;
      };
    } }) },
    window: { __timelines: {} },
  });
  return seek;
}

// 轴上的圆环里半径最大的是当前节点外圈。
const markerX = frame => frame
  .filter(ring => Math.abs(ring.y) < 1e-6)
  .reduce((a, b) => (b.rx > a.rx ? b : a)).x;

const command = (motion, startMs, durationMs, amount) => ({ motion, target: 'story', startMs, durationMs, amount });

test('the timeline marker advances node by node and rewinds deterministically', () => {
  const seek = loadScene([
    command('ADVANCE', 400, 500, 50),
    command('MARK', 1200, 500, 100),
  ], { nodes: 5, current: 0 });

  const start = markerX(seek(0));
  const middle = markerX(seek(1000));
  const end = markerX(seek(2000));
  assert.ok(start < middle && middle < end, '标记按节点向右推进');
  assert.ok(Math.abs(end + start) < 1e-6, '末节点与首节点关于中心对称');
  assert.equal(markerX(seek(0)), start, '反向 seek 一致');
});

test('highlighting a node draws a pulse ring on top of the marker', () => {
  const seek = loadScene([command('HIGHLIGHT', 400, 500, 50)], { nodes: 5, current: 0 });
  const quiet = seek(0).filter(ring => Math.abs(ring.y) < 1e-6);
  const pulsed = seek(650).filter(ring => Math.abs(ring.y) < 1e-6);
  assert.equal(quiet.length, 6, '五个节点加一个标记外圈');
  assert.equal(pulsed.length, 7, '高亮期间多一圈脉冲');
});
