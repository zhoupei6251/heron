import assert from 'node:assert/strict';
import test from 'node:test';
import { deliver } from './publish.mjs';

const job = { attemptId: '101', account: 'test-account', bundleSha256: 'f'.repeat(64), title: '一篇公开资料解读' };

function fake(overrides = {}) {
  const calls = [];
  return { calls,
    async verifyAccount() { calls.push('account'); return true; },
    async inspect() { calls.push('inspect'); return null; },
    async prepare() { calls.push('prepare'); },
    async verifyReady() { calls.push('ready'); },
    async submit() { calls.push('submit'); },
    async confirmOutcome() { calls.push('verify'); return {status: 'published', url: 'https://www.toutiao.com/article/12345678/'}; },
    ...overrides };
}

test('only a verified public link yields a published receipt', async () => {
  const ui = fake();
  const r = await deliver(ui, job);
  assert.equal(r.status, 'published');
  assert.equal(r.bundleSha256, job.bundleSha256);
  assert.deepEqual(ui.calls, ['account','inspect','prepare','ready','submit','verify']);
});

test('account mismatch and an existing title stop before preparing', async () => {
  const wrong = fake({verifyAccount: async () => false});
  assert.equal((await deliver(wrong, job)).status, 'need_reauth');
  assert.deepEqual(wrong.calls, []);
  const duplicate = fake({inspect: async () => ({ status: 'published' })});
  assert.equal((await deliver(duplicate, job)).status, 'failed');
  assert.deepEqual(duplicate.calls, ['account']);
});

test('timeout after clicking is unknown, the worker does not click twice', async () => {
  const ui = fake({confirmOutcome: async () => { throw new Error('timeout'); }});
  assert.equal((await deliver(ui, job)).status, 'unknown');
  assert.equal(ui.calls.filter(c => c === 'submit').length, 1);
});

test('pending review is submitted only, untrusted result link is unknown', async () => {
  assert.equal((await deliver(fake({confirmOutcome: async () => ({status:'submitted'})}), job)).status, 'submitted');
  assert.equal((await deliver(fake({confirmOutcome: async () => ({status:'published', url:'https://toutiao.com.evil.test/article/12345678/'})}), job)).status, 'unknown');
});

test('missing cover or declaration never submits', async () => {
  const ui = fake({verifyReady: async () => { throw new Error('not ready'); }});
  assert.equal((await deliver(ui, job)).status, 'failed');
  assert.equal(ui.calls.includes('submit'), false);
});
