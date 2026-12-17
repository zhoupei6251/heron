import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { after, test } from 'node:test';
import sharp from 'sharp';

const HERE = dirname(fileURLToPath(import.meta.url));
const RENDER = resolve(HERE, 'render.mjs');
const ROOT = mkdtempSync(join(tmpdir(), 'heron-visual-test-'));
const STARTED_AT = Date.now();

after(() => {
  rmSync(ROOT, { recursive: true, force: true });
});

function renderSpec(name, spec) {
  const work = join(ROOT, name);
  mkdirSync(work, { recursive: true });
  const specPath = join(work, 'spec.json');
  const outDir = join(work, 'out');
  writeFileSync(specPath, JSON.stringify(spec), 'utf8');
  const result = spawnSync(process.execPath, [RENDER, '--spec', specPath, '--out', outDir], {
    encoding: 'utf8',
    timeout: 30000,
  });
  return { ...result, specPath, outDir };
}

function makeData(count, start = 1) {
  return Array.from({ length: count }, (_, index) => ({
    key: `k${start + index}`,
    label: `指标${start + index}`,
    value: String(100 - index * 7),
    unit: '%',
    ref: `claim-${start + index}`,
  }));
}

const SAMPLES = [
  {
    name: 'chart-plain-16x9',
    spec: {
      kind: 'chart',
      theme: 'plain-sketch',
      aspect: '16:9',
      title: '2026 年新能源装机规模',
      subtitle: '单位：GW，数据来自公开统计',
      data: [
        { key: 'c1', label: '光伏', value: '420', unit: 'GW', ref: 'claim-1' },
        { key: 'c2', label: '风电', value: '310', unit: 'GW', ref: 'claim-2' },
        { key: 'c3', label: '水电', value: '120', unit: 'GW', ref: 'claim-3' },
        { key: 'c4', label: '核电', value: '60', unit: 'GW', ref: 'claim-4' },
      ],
      seed: 42,
    },
    width: 1920,
    height: 1080,
    templateId: 'chart-v1',
  },
  {
    name: 'comparison-flat-4x3',
    spec: {
      kind: 'comparison',
      theme: 'flat-editorial',
      aspect: '4:3',
      title: '两种电池路线对比',
      subtitle: '能量密度差异',
      data: [
        { key: 'c1', label: '三元锂', value: '300', unit: 'Wh/kg', ref: 'claim-1' },
        { key: 'c2', label: '磷酸铁锂', value: '180', unit: 'Wh/kg', ref: 'claim-2' },
      ],
      seed: 7,
    },
    width: 1440,
    height: 1080,
    templateId: 'comparison-v1',
  },
  {
    name: 'process-warm-1x1',
    spec: {
      kind: 'process',
      theme: 'warm-watercolor',
      aspect: '1:1',
      title: '数据发布流程',
      subtitle: '四步完成从取材到发布',
      data: [
        { key: 's1', label: '取材', value: '收集公开数据', unit: '', ref: 'claim-1' },
        { key: 's2', label: '校验', value: '核对引用数值', unit: '', ref: 'claim-2' },
        { key: 's3', label: '成稿', value: '生成图文内容', unit: '', ref: 'claim-3' },
        { key: 's4', label: '发布', value: '人工确认后交付', unit: '', ref: 'claim-4' },
      ],
      seed: 3,
    },
    width: 1080,
    height: 1080,
    templateId: 'process-v1',
  },
  {
    name: 'timeline-ink-9x16',
    spec: {
      kind: 'timeline',
      theme: 'editorial-ink',
      aspect: '9:16',
      title: '工业革命时间轴',
      subtitle: '关键节点回看',
      data: [
        { key: 't1', label: '1769', value: '瓦特改良蒸汽机', unit: '', ref: 'claim-1' },
        { key: 't2', label: '1879', value: '爱迪生发明实用电灯', unit: '', ref: 'claim-2' },
        { key: 't3', label: '1903', value: '莱特兄弟首飞', unit: '', ref: 'claim-3' },
        { key: 't4', label: '1969', value: '人类首次登月', unit: '', ref: 'claim-4' },
      ],
      seed: 9,
    },
    width: 1080,
    height: 1920,
    templateId: 'timeline-v1',
  },
  {
    name: 'diagram-iso-16x9',
    spec: {
      kind: 'diagram',
      theme: 'isometric-diagram',
      aspect: '16:9',
      title: '系统结构示意',
      subtitle: '核心组件与协作关系',
      data: [
        { key: 'n1', label: '采集', value: '输入', unit: '', ref: 'claim-1' },
        { key: 'n2', label: '内核', value: '执行', unit: '', ref: 'claim-2' },
        { key: 'n3', label: '分发', value: '出口', unit: '', ref: 'claim-3' },
        { key: 'n4', label: '资产', value: '存储', unit: '', ref: 'claim-4' },
      ],
      seed: 5,
    },
    width: 1920,
    height: 1080,
    templateId: 'diagram-v1',
  },
  {
    name: 'knowledge-card-warm-4x3',
    spec: {
      kind: 'knowledge_card',
      theme: 'warm-watercolor',
      aspect: '4:3',
      title: '储能知识卡',
      subtitle: '三个必须记住的要点',
      data: [
        { key: 'k1', label: '循环寿命', value: '6000', unit: '次', ref: 'claim-1' },
        { key: 'k2', label: '往返效率', value: '92', unit: '%', ref: 'claim-2' },
        { key: 'k3', label: '度电成本', value: '0.35', unit: '元', ref: 'claim-3' },
      ],
      seed: 11,
    },
    width: 1440,
    height: 1080,
    templateId: 'knowledge_card-v1',
  },
  {
    name: 'concept-ink-1x1',
    spec: {
      kind: 'concept_illustration',
      theme: 'editorial-ink',
      aspect: '1:1',
      title: '清洁能源的未来',
      subtitle: '从一次能源到终端用电',
      data: [
        { key: 'k1', label: '光伏', value: '42', unit: '%', ref: 'claim-1' },
        { key: 'k2', label: '风电', value: '31', unit: '%', ref: 'claim-2' },
        { key: 'k3', label: '水电', value: '18', unit: '%', ref: 'claim-3' },
      ],
      seed: 17,
    },
    width: 1080,
    height: 1080,
    templateId: 'concept_illustration-v1',
  },
  {
    name: 'concept-plain-9x16-empty',
    spec: {
      kind: 'concept_illustration',
      theme: 'plain-sketch',
      aspect: '9:16',
      title: '抽象概念插画',
      subtitle: '无数据标注',
      data: [],
      seed: 23,
    },
    width: 1080,
    height: 1920,
    templateId: 'concept_illustration-v1',
  },
];

test('7 个模板、5 套主题与 4 个画幅抽样实际渲染', async (t) => {
  for (const sample of SAMPLES) {
    await t.test(sample.name, async () => {
      const result = renderSpec(sample.name, sample.spec);
      assert.equal(result.status, 0, `渲染失败：${result.stderr || result.stdout}`);
      for (const file of ['image.png', 'source.svg', 'manifest.json']) {
        assert.ok(existsSync(join(result.outDir, file)), `缺少产物 ${file}`);
      }
      const manifest = JSON.parse(readFileSync(join(result.outDir, 'manifest.json'), 'utf8'));
      assert.equal(manifest.templateId, sample.templateId);
      assert.equal(manifest.rendererVersion, 'visual-renderer/1');
      assert.equal(manifest.theme, sample.spec.theme);
      assert.equal(manifest.width, sample.width);
      assert.equal(manifest.height, sample.height);
      assert.equal(manifest.overflow, false, `overflow 应通过：${JSON.stringify(manifest.issues)}`);
      assert.equal(manifest.clipped, false, `clipped 应通过：${JSON.stringify(manifest.issues)}`);
      const svg = readFileSync(join(result.outDir, 'source.svg'), 'utf8');
      assert.match(svg, /<svg[^>]+width="\d+"[^>]+height="\d+"/);
      assert.ok(svg.includes('font-family="NotoSansSC"'), 'SVG 应引用仓库中文字体');
      assert.ok(svg.includes('<tspan'), 'SVG 应包含文字排版');

      // PNG 解码、尺寸与非空白检查（不新增依赖，复用 hyperframes 带入的 sharp）。
      const imagePath = join(result.outDir, 'image.png');
      const meta = await sharp(imagePath).metadata();
      assert.equal(meta.format, 'png');
      assert.equal(meta.width, sample.width);
      assert.equal(meta.height, sample.height);
      const { data, info } = await sharp(imagePath).raw().toBuffer({ resolveWithObject: true });
      assert.ok(data.length > 0, 'PNG 解码内容为空');
      assert.equal(info.width, sample.width);
      assert.equal(info.height, sample.height);
      let nonBackground = 0;
      const baseR = data[0];
      const baseG = data[1];
      const baseB = data[2];
      for (let i = 0; i + info.channels <= data.length; i += info.channels) {
        if (
          Math.abs(data[i] - baseR) > 8 ||
          Math.abs(data[i + 1] - baseG) > 8 ||
          Math.abs(data[i + 2] - baseB) > 8
        ) {
          nonBackground++;
        }
      }
      assert.ok(nonBackground > 500, `PNG 内容接近空白（非背景像素 ${nonBackground}）`);
    });
  }
});

test('坏 spec 非零退出并输出可读原因', async (t) => {
  const base = {
    kind: 'chart',
    theme: 'plain-sketch',
    aspect: '16:9',
    title: '标题',
    subtitle: '',
    data: [{ key: 'c1', label: '指标', value: '1', unit: '', ref: 'claim-1' }],
    seed: 1,
  };
  const badCases = [
    { name: 'bad-kind', spec: { ...base, kind: 'scene_photo' }, expect: /kind/ },
    { name: 'bad-theme', spec: { ...base, theme: 'unknown-theme' }, expect: /theme/ },
    { name: 'bad-aspect', spec: { ...base, aspect: '21:9' }, expect: /aspect/ },
    { name: 'empty-title', spec: { ...base, title: '   ' }, expect: /title/ },
    {
      name: 'missing-ref',
      spec: { ...base, data: [{ key: 'c1', label: '指标', value: '1', unit: '', ref: '' }] },
      expect: /ref/,
    },
    { name: 'empty-data', spec: { ...base, data: [] }, expect: /data/ },
    {
      name: 'concept-too-many',
      spec: {
        kind: 'concept_illustration',
        theme: 'plain-sketch',
        aspect: '16:9',
        title: '标题',
        subtitle: '',
        data: makeData(13),
        seed: 1,
      },
      expect: /data/,
    },
  ];
  for (const badCase of badCases) {
    await t.test(badCase.name, () => {
      const result = renderSpec(badCase.name, badCase.spec);
      assert.notEqual(result.status, 0, '坏 spec 应以非零状态退出');
      assert.match(result.stderr, badCase.expect);
    });
  }
  await t.test('malformed-json', () => {
    const work = join(ROOT, 'bad-json');
    mkdirSync(work, { recursive: true });
    const specPath = join(work, 'spec.json');
    writeFileSync(specPath, '{ not json', 'utf8');
    const result = spawnSync(process.execPath, [RENDER, '--spec', specPath, '--out', join(work, 'out')], {
      encoding: 'utf8',
      timeout: 15000,
    });
    assert.notEqual(result.status, 0);
    assert.match(result.stderr, /spec|JSON/);
  });
});

test('同 spec + seed 两次渲染确定（PNG/SVG/manifest 一致）', () => {
  const spec = {
    kind: 'concept_illustration',
    theme: 'isometric-diagram',
    aspect: '16:9',
    title: '确定性校验',
    subtitle: '同一份 spec 应得到同一张图',
    data: [
      { key: 'd1', label: '维度一', value: '12', unit: '%', ref: 'claim-1' },
      { key: 'd2', label: '维度二', value: '34', unit: '%', ref: 'claim-2' },
    ],
    seed: 1234,
  };
  const first = renderSpec('determinism-a', spec);
  const second = renderSpec('determinism-b', spec);
  assert.equal(first.status, 0, first.stderr);
  assert.equal(second.status, 0, second.stderr);
  const sha = (path) => createHash('sha256').update(readFileSync(path)).digest('hex');
  for (const file of ['image.png', 'source.svg', 'manifest.json']) {
    assert.equal(sha(join(first.outDir, file)), sha(join(second.outDir, file)), `${file} 两次渲染不一致`);
  }
  const manifestA = JSON.parse(readFileSync(join(first.outDir, 'manifest.json'), 'utf8'));
  const manifestB = JSON.parse(readFileSync(join(second.outDir, 'manifest.json'), 'utf8'));
  assert.deepEqual(manifestA, manifestB);
  assert.equal(manifestA.seed, 1234);
});

test('整套抽样渲染耗时保持合理（<60s）', (t) => {
  const elapsed = Date.now() - STARTED_AT;
  t.diagnostic(`elapsed=${elapsed}ms`);
  assert.ok(elapsed < 60000, `渲染自检耗时过长：${elapsed}ms`);
});
