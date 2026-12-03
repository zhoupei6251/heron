import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { runInNewContext } from 'node:vm';

const runtime = readFileSync(new URL(
  '../../../ruoyi-modules/ruoyi-heron/src/main/resources/director/creative-scene.js', import.meta.url), 'utf8');

function loadScene(actions) {
  const shape = {
    id: 'scale', shape: 'BALANCE', x: 50, y: 40, width: 70, height: 45,
    tone: 'INK', material: 'METAL', balance: { leftLoaded: false, rightLoaded: false, tiltDegrees: 0 },
  };
  const spec = { light: 'SIDE', durationMs: 2600, entities: [shape], actions };
  let ellipses = [];
  const gradient = () => ({ addColorStop() {} });
  const ctx = new Proxy({
    createLinearGradient: gradient,
    createRadialGradient: gradient,
    ellipse: (x, y, rx, ry) => ellipses.push({ x, y, rx, ry }),
  }, { get: (target, key) => target[key] ?? (() => {}) });
  const canvas = { width: 1080, height: 1920, getContext: () => ctx };
  const colors = { '--bg': '#fbefe3', '--fg': '#3d2b1f', '--accent': '#c23a26' };
  let seek;
  runInNewContext(runtime, {
    document: { getElementById: id => id === 'scene' ? canvas : { textContent: JSON.stringify(spec) } },
    getComputedStyle: () => ({ getPropertyValue: key => colors[key] }),
    gsap: { timeline: () => ({ to(state, timeline) {
      seek = ms => {
        ellipses = [];
        state.ms = ms;
        timeline.onUpdate();
        return ellipses;
      };
    } }) },
    window: { __timelines: {} },
  });
  return seek;
}

const command = (motion, startMs, durationMs, amount = 50) => ({ motion, target: 'scale', startMs, durationMs, amount });
const side = (frame, sign) => frame.filter(({ x }) => Math.sign(x) === sign);

test('the weight lands in the pan, lifts clear, and the attached pan follows the independent beam tilt', () => {
  const seek = loadScene([
    command('LOAD_RIGHT', 400, 500),
    command('UNLOAD_RIGHT', 1100, 360),
    command('TILT_RIGHT', 1550, 400, 60),
  ]);
  const initial = seek(0);
  const [, emptyPan] = side(initial, 1);
  assert.equal(side(initial, 1).length, 2);
  const [, bouncingPan, seatedWeight] = side(seek(825), 1);
  assert.ok(bouncingPan.y > emptyPan.y);
  assert.equal(seatedWeight.x, bouncingPan.x);
  assert.ok(Math.abs(seatedWeight.y + seatedWeight.ry - bouncingPan.y) < 1e-6);
  const [, pan, liftingWeight] = side(seek(1250), 1);
  assert.ok(liftingWeight.y + liftingWeight.ry < pan.y - 20);

  const lowered = seek(2100);
  const [, rightPan] = side(lowered, 1);
  const [, leftPan] = side(lowered, -1);
  assert.ok(rightPan.y > emptyPan.y && rightPan.y > leftPan.y);
  assert.equal(side(lowered, 1).length, 2);
  assert.deepEqual(lowered.find(({ x }) => x === 0), initial.find(({ x }) => x === 0));
  assert.deepEqual(seek(0), initial);
  assert.deepEqual(seek(2100), lowered);
});
