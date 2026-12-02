import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { mkdtempSync, mkdirSync, writeFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { test } from 'node:test';

const verifier = fileURLToPath(new URL('./verify-recipes.mjs', import.meta.url));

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
