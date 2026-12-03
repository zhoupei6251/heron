import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { runInNewContext } from 'node:vm';

const runtime = readFileSync(new URL(
  '../../../ruoyi-modules/ruoyi-heron/src/main/resources/director/creative-scene.js', import.meta.url), 'utf8');

function loadScene(actions, proportion) {
  const shape = {
    id: 'bar', shape: 'PROPORTION', x: 50, y: 40, width: 80, height: 30,
    tone: 'INK', material: 'MATTE', proportion,
  };
  const spec = { light: 'SIDE', durationMs: 3000, entities: [shape], actions };
  let cells = [];
  const gradient = () => ({ addColorStop() {} });
  const ctx = new Proxy({
    createLinearGradient: gradient,
    createRadialGradient: gradient,
    // 只收比例条的已填段：整幅底色高 1920、噪点高 1–5，都排除。
    fillRect: (x, y, w, h) => { if (h > 100 && h < 800) cells.push({ x, y, w, h }); },
  }, { get: (target, key) => target[key] ?? (() => {}) });
  const canvas = { width: 1080, height: 1920, getContext: () => ctx };
  const colors = { '--bg': '#fbefe3', '--fg': '#3d2b1f', '--accent': '#c23a26' };
  let seek;
  runInNewContext(runtime, {
    document: { getElementById: id => id === 'scene' ? canvas : { textContent: JSON.stringify(spec) } },
    getComputedStyle: () => ({ getPropertyValue: key => colors[key] }),
    gsap: { timeline: () => ({ to(state, timeline) {
      seek = ms => {
        cells = [];
        state.ms = ms;
        timeline.onUpdate();
        return cells;
      };
    } }) },
    window: { __timelines: {} },
  });
  return seek;
}

const command = (motion, startMs, durationMs, amount) => ({ motion, target: 'bar', startMs, durationMs, amount });

test('the proportion bar fills and empties whole segments and can be seeked backwards', () => {
  const seek = loadScene([
    command('PART_GROW', 400, 500, 50),
    command('PART_SHRINK', 1200, 500, 25),
  ], { segments: 4, filled: 1 });

  const initial = seek(0);
  assert.equal(initial.length, 1, '初始只填 1 段');
  assert.equal(seek(650).length, 2, '增长中段跨过整段边界');
  assert.equal(seek(1000).length, 3, '1 + round(0.5×4) = 3 段');
  const shrunk = seek(2600);
  assert.equal(shrunk.length, 2, '减 round(0.25×4) = 1 段后剩 2 段');
  assert.equal(new Set(shrunk.map(cell => cell.x)).size, 2, '每段各自一格');
  assert.deepEqual(seek(0), initial, '反向 seek 结果一致');
  assert.deepEqual(seek(2600), shrunk);
});
