// measure.mjs 自检：纯函数不需要 ffmpeg；合成片用例没有 ffmpeg 就跳过。运行：node --test data/tools/benchmark/
import test from 'node:test';
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { BENCHMARK, gate, measure, parseFrames, summarize } from './measure.mjs';

const hasFfmpeg = spawnSync('ffmpeg', ['-version']).status === 0;

test('parseFrames 只收亮度与帧间差都完整的帧', () => {
  const out = [
    'frame:0    pts:0       pts_time:0',
    'lavfi.signalstats.YAVG=100',
    'lavfi.signalstats.YDIF=0',
    'frame:1    pts:1       pts_time:0.04',
    'lavfi.signalstats.YAVG=110',
    'lavfi.signalstats.YDIF=2.5',
    'frame:2    pts:2       pts_time:0.08',
    'lavfi.signalstats.YAVG=120',
  ].join('\n');
  assert.deepEqual(parseFrames(out), [{ luma: 100, diff: 0 }, { luma: 110, diff: 2.5 }]);
});

test('summarize 算最长近静止段，且忽略第一帧的假帧间差', () => {
  // 30fps，第 2–6 帧静止（连续 5 帧低于阈值），其余在动。
  const diffs = [0, 3, 0.01, 0.01, 0.01, 0.01, 0.01, 3, 3, 3];
  const frames = diffs.map((diff) => ({ luma: 50, diff }));
  const summary = summarize(frames, 10 / 30);
  assert.equal(summary.longestStillSeconds, +(5 / 30).toFixed(2));
  assert.equal(summary.frames, 10);
});

test('gate 的响度目标可以覆盖：Java 混音按 −16±1 交付，平台基准仍是 −14±1', () => {
  const report = { meanFrameDiff: 3, longestStillSeconds: 0.5, lufs: -16.2 };
  assert.equal(gate(report).length, 1, '默认 −14 口径下 −16.2 仍偏离');
  assert.deepEqual(gate(report, -16, 1), [], '按交付口径 −16±1 达标');
  assert.equal(gate({ ...report, lufs: -14.2 }).length, 0);
});

test('gate 对静、长静止、响度偏离、无音频各给原因', () => {
  const good = { meanFrameDiff: BENCHMARK.minFrameDiff + 0.1, longestStillSeconds: 1, lufs: BENCHMARK.lufs };
  assert.deepEqual(gate(good), []);
  assert.equal(gate({ ...good, meanFrameDiff: 0.1 }).length, 1);
  assert.equal(gate({ ...good, longestStillSeconds: BENCHMARK.maxStillSeconds + 1 }).length, 1);
  assert.equal(gate({ ...good, lufs: -20 }).length, 1);
  assert.equal(gate({ ...good, lufs: null }).length, 1);
});

test('合成片：全静止被抓出，有运动的没有近静止', { skip: !hasFfmpeg }, () => {
  const dir = mkdtempSync(join(tmpdir(), 'heron-measure-'));
  try {
    const still = join(dir, 'still.mp4');
    const moving = join(dir, 'moving.mp4');
    const make = (out, source) => spawnSync('ffmpeg', ['-v', 'error', '-y', '-f', 'lavfi', '-i', source,
      '-f', 'lavfi', '-i', 'sine=frequency=440:duration=4', '-t', '4', '-shortest', '-pix_fmt', 'yuv420p', out]);
    assert.equal(make(still, 'color=c=gray:s=360x640:r=30').status, 0);
    assert.equal(make(moving, 'testsrc2=s=360x640:r=30').status, 0);

    const stillReport = measure(still);
    assert.ok(stillReport.meanFrameDiff < 0.05, `静止片帧间差 ${stillReport.meanFrameDiff}`);
    assert.ok(stillReport.longestStillSeconds >= 3.5, `静止片最长静止 ${stillReport.longestStillSeconds}`);
    assert.ok(gate(stillReport).some((reason) => reason.includes('太静')));

    const movingReport = measure(moving);
    assert.ok(movingReport.meanFrameDiff > 0.3, `动态片帧间差 ${movingReport.meanFrameDiff}`);
    assert.ok(movingReport.longestStillSeconds < 0.5);
    assert.equal(typeof movingReport.lufs, 'number');
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});

test('summarize 给出每秒运动曲线、寻峰与平秒数', () => {
  // 30fps 两秒：第 1 秒几乎不动（0.01），第 2 秒持续运动（1.0）。
  const frames = [{ luma: 50, diff: 0 }];
  for (let i = 1; i < 60; i++) frames.push({ luma: 50, diff: i < 30 ? 0.01 : 1.0 });
  const summary = summarize(frames, 2);
  assert.equal(summary.motionCurve.length, 2);
  assert.ok(Math.abs(summary.motionCurve[0] - 0.01) < 0.001, JSON.stringify(summary.motionCurve));
  assert.ok(Math.abs(summary.motionCurve[1] - 1) < 0.001, JSON.stringify(summary.motionCurve));
  assert.equal(summary.flatSeconds, 1);
  assert.deepEqual(summary.motionPeaks.map((peak) => peak.sec), [1]);
});
