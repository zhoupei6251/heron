import assert from 'node:assert/strict';
import { mkdtempSync, mkdirSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import test from 'node:test';
import { collectDecisions } from './collect-decisions.mjs';

const artifact = (type, body) => ({
  id: 'a1', schemaVersion: 1, type, inputHash: 'in', outputHash: 'out', parentArtifactIds: [], body,
});

function writeRun(files) {
  const root = mkdtempSync(join(tmpdir(), 'heron-decisions-'));
  for (const [relative, value] of Object.entries(files)) {
    const target = join(root, relative);
    mkdirSync(dirname(target), { recursive: true });
    writeFileSync(target, JSON.stringify(value));
  }
  return root;
}

const story = (id, scene) => ({ shotId: id, startMs: 0, endMs: 3000, caption: `字幕${id}`, world: 'w1',
  visualMethod: '并排比', scene });

test('declared and fallback shots are counted with their review state', () => {
  const root = writeRun({
    'composition/storyboard.json': artifact('Storyboard', { shots: [
      story('s1', { light: 'SIDE', entities: [], actions: [] }), story('s2', null),
    ] }),
    'composition/shots/s1.manifest.json': artifact('SceneManifest', {
      shotId: 's1', implementationType: 'SCENE_SPEC', componentIds: ['balance', 'load_right'], attempt: 2,
    }),
    'composition/shots/s1.review.json': artifact('QualityReport', {
      targetId: 's1', verdict: 'PASS', score: 85, dimensions: { composition: 85, visualEvent: 88 },
      findings: [], repairTargets: [],
    }),
    'composition/shots/s2.manifest.json': artifact('SceneManifest', {
      shotId: 's2', implementationType: 'HTML', componentIds: [], attempt: 4,
    }),
    'composition/shots/s2.review.json': artifact('QualityReport', {
      targetId: 's2', verdict: 'REPAIR', score: 70, dimensions: { visualEvent: 70 },
      findings: [{ code: 'too_small', description: '主体过小' }], repairTargets: ['s2'],
    }),
    'composition/scene-gaps.json': [{ shotId: 's2', reason: 'no_scene', feedback: '主体过小' }],
  });
  try {
    const report = collectDecisions(root);
    assert.equal(report.film.shots, 2);
    assert.equal(report.film.declared, 1);
    assert.equal(report.film.html, 1);
    assert.equal(report.film.fallbackRate, '1/2');
    assert.equal(report.film.declaredShare, '1/2');
    assert.equal(report.film.gapsAvailable, true);
    assert.deepEqual(report.film.verdicts, { PASS: 1, REPAIR: 1 });
    assert.deepEqual(report.film.components, { balance: 1, load_right: 1 });
    const s1 = report.shots.find(shot => shot.shotId === 's1');
    assert.equal(s1.declared, true);
    assert.equal(s1.startMs, 0);
    assert.equal(s1.gap, null);
    const s2 = report.shots.find(shot => shot.shotId === 's2');
    assert.equal(s2.implementation, 'HTML');
    assert.deepEqual(s2.failedDimensions, ['visualEvent']);
    assert.equal(s2.gap.reason, 'no_scene');
  } finally {
    rmSync(root, { recursive: true, force: true });
  }
});

test('repair_failed gaps keep their reason and last review feedback', () => {
  const root = writeRun({
    'composition/shots/s3.manifest.json': artifact('SceneManifest', {
      shotId: 's3', implementationType: 'HTML', componentIds: [], attempt: 3,
    }),
    'composition/shots/s3.review.json': artifact('QualityReport', {
      targetId: 's3', verdict: 'REPAIR', score: 60, dimensions: { continuity: 60 },
      findings: [{ code: 'motif_drift', description: '母题漂移' }], repairTargets: ['s3'],
    }),
    'composition/scene-gaps.json': [{ shotId: 's3', reason: 'repair_failed', feedback: '母题漂移' }],
  });
  try {
    const report = collectDecisions(root);
    assert.equal(report.film.shots, 1);
    assert.equal(report.film.fallbackRate, '1/1');
    assert.equal(report.shots[0].gap.reason, 'repair_failed');
    assert.equal(report.shots[0].findings[0].code, 'motif_drift');
  } finally {
    rmSync(root, { recursive: true, force: true });
  }
});

test('missing artifacts degrade to unknown instead of failing the report', () => {
  const root = writeRun({
    'composition/shots/s4.manifest.json': artifact('SceneManifest', {
      shotId: 's4', implementationType: 'SCENE_SPEC', componentIds: [], attempt: 1,
    }),
  });
  try {
    const report = collectDecisions(root);
    assert.equal(report.film.shots, 1);
    assert.equal(report.shots[0].verdict, 'unknown');
    assert.equal(report.shots[0].caption, null);
    assert.equal(report.shots[0].gap, null);
    assert.equal(report.film.gapsAvailable, false, '没有缺口台账时报告必须如实标注');
  } finally {
    rmSync(root, { recursive: true, force: true });
  }
});

test('an empty directory produces an empty report', () => {
  const root = mkdtempSync(join(tmpdir(), 'heron-decisions-'));
  try {
    const report = collectDecisions(root);
    assert.equal(report.film.shots, 0);
    assert.equal(report.film.fallbackRate, '0/0');
    assert.deepEqual(report.shots, []);
  } finally {
    rmSync(root, { recursive: true, force: true });
  }
});
