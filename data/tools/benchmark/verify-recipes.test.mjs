import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { mkdtempSync, mkdirSync, writeFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { test } from 'node:test';
import { checkCoverage, unfulfilledChecks } from './verify-recipes.mjs';

const verifier = fileURLToPath(new URL('./verify-recipes.mjs', import.meta.url));

test('声明了本卡专属 qualityChecks 却没有 assert.mjs 时暴露为未兑现', () => {
  assert.deepEqual(unfulfilledChecks(['subject_visibility', 'motion_continuity', 'count_reaches_target'], false),
    ['count_reaches_target']);
  const warnings = checkCoverage(['subject_visibility', 'count_reaches_target'], false);
  assert.equal(warnings.length, 1);
  assert.match(warnings[0], /count_reaches_target/);
  assert.match(warnings[0], /仅告警/);
});

test('共享检查不需要本卡断言；有 assert.mjs 时全部兑现', () => {
  assert.deepEqual(unfulfilledChecks(['subject_visibility', 'motion_continuity'], false), []);
  assert.deepEqual(unfulfilledChecks(['subject_visibility', 'count_reaches_target'], true), []);
  assert.deepEqual(checkCoverage(['subject_visibility', 'count_reaches_target'], true), []);
});

test('an incomplete recipe fails instead of being skipped or crashing the scan', () => {
  const root = mkdtempSync(join(tmpdir(), 'heron-recipe-test-'));
  try {
    const pack = join(root, 'incomplete');
    mkdirSync(pack);
    writeFileSync(join(pack, 'recipe.json'), '{}');
    const result = spawnSync(process.execPath, [verifier, '--dir', root], { encoding: 'utf8' });
    assert.equal(result.status, 1);
    assert.match(result.stdout, /FAIL incomplete.*index\.html/);
  } finally {
    rmSync(root, { recursive: true, force: true });
  }
});
