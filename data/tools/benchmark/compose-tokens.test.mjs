import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { composeTokens, loadStyle } from '../compose-tokens.mjs';

const base = readFileSync(new URL('../../profiles/data-board/tokens.css', import.meta.url), 'utf8');

test('the compiled tokens never define --accent', () => {
    const { style } = loadStyle('editorial-forest');
    const css = composeTokens(base, style);
    assert.ok(!/^\s*--accent\s*:/m.test(css), '--accent 必须留给 HyperFrames 注入');
    assert.match(css, /--accent-glow:/, '其余槽位照常输出');
});

test('the same style compiles to identical bytes', () => {
    const { style } = loadStyle('blue-professional');
    assert.equal(composeTokens(base, style), composeTokens(base, style));
});

test('existing slots are replaced in place, not appended twice', () => {
    const { style } = loadStyle('code-editorial');
    const css = composeTokens(base, style);
    assert.match(css, /--bg:\s*#12110f;/);
    assert.equal((css.match(/--bg\s*:/g) || []).length, 1);
});

test('a style that tries to own --accent is rejected', () => {
    assert.throws(() => composeTokens(base, { slots: { accent: '#fff' } }), /HyperFrames/);
    assert.throws(() => composeTokens(base, {}), /style\.slots/);
});
