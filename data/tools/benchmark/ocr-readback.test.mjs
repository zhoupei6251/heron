import assert from 'node:assert/strict';
import test from 'node:test';
import { extractNumbers, readback } from '../ocr-readback.mjs';

test('numbers, percentages and thousands separators are extracted', () => {
    const found = extractNumbers(['营收 1,234.5 万元', '同比增长 12.8%', '2026-11-30']);
    assert.deepEqual(found.sort(), ['1,234.5', '12.8%', '2026-11-30'].sort());
});

test('bare list numbering is not mistaken for data', () => {
    assert.deepEqual(extractNumbers(['1.', '2、', '03']), []);
    assert.deepEqual(extractNumbers(['第 3 名 87.5%']), ['3', '87.5%']);
});

test('a missing dataset degrades to skipped instead of throwing', () => {
    const result = readback({ frames: [{ timeMs: 500, text: ['12.8%'] }], dataset: null });
    assert.equal(result.skipped, 'dataset-missing');
    assert.equal(result.frames, 1);
    assert.deepEqual(result.orphanNumbers, []);
});

test('numbers on screen that the dataset does not contain become orphans', () => {
    const result = readback({
        frames: [
            { timeMs: 500, text: ['营收 1,234.5 万元'] },
            { timeMs: 2500, text: ['覆盖率 87.5%'] }
        ],
        dataset: { revenue: 1234.5, region: '华东' }
    });
    assert.deepEqual(result.matched, ['1,234.5']);
    assert.deepEqual(result.orphanNumbers, ['87.5%']);
    assert.equal(result.frames, 2);
});
