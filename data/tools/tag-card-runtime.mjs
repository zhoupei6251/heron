#!/usr/bin/env node
/**
 * 给参考卡打运行时标签：runtime 与 portability。
 *
 * 为什么要有：reference-cards 下的 223 张卡来自五个互不相关的上游，执行契约不同源。
 * mg-styles-15 用 `window.renderAt(t)` + Three.js/rAF，抄进 Heron 的 composition 会被
 * `requestanimationframe_in_composition` 直接判错。标签让读卡工具能只交出「手法」、扣下「代码」。
 *
 * 用法：
 *   node data/tools/tag-card-runtime.mjs --dry-run          # 只看分布，不写盘
 *   node data/tools/tag-card-runtime.mjs                    # 落盘（幂等，已有字段不动）
 *   node data/tools/tag-card-runtime.mjs <root> --dry-run   # 指定参考卡根目录
 *
 * 规则改了就改 RULES；不确定的卡宁可标 rewrite-required，不要标 direct。
 */
import { readdirSync, readFileSync, writeFileSync } from 'node:fs';
import { join, relative, sep } from 'node:path';

const args = process.argv.slice(2);
const DRY = args.includes('--dry-run');
const ROOT = args.find((arg) => !arg.startsWith('--')) ?? 'data/creative-knowledge/reference-cards';

/** 与 ShotRenderTools.NON_CARDS 同源：这些是声明文件，不是参考卡。 */
const NON_CARDS = new Set(['ATTRIBUTION.md', 'aesthetic-rules.md', 'NOTICE.md', 'ACKNOWLEDGEMENTS.md',
  'upstream-README.md']);

const FIELDS = ['runtime', 'portability'];

/**
 * 顶层目录 → 默认标签。`detect` 用于同一目录内混有带代码与不带代码的卡（huashu）。
 * 判定口径：卡的执行契约与 Heron 的确定性 seek 是否同源。
 */
const RULES = [
  { prefix: 'video-shotcraft', runtime: 'none', portability: 'direct' },
  {
    prefix: 'huashu-art-motion',
    detect: (text) => (/<script\b/i.test(text)
      ? { runtime: 'gsap', portability: 'rewrite-required' }
      : { runtime: 'none', portability: 'direct' }),
  },
  { prefix: 'hyperframes-registry', runtime: 'gsap', portability: 'rewrite-required' },
  { prefix: 'mg-styles-15', runtime: 'three-rAF', portability: 'reference-only' },
  { prefix: 'vibe-knowledge', runtime: 'canvas-seek', portability: 'reference-only' },
  { prefix: 'heron-kit', runtime: 'gsap', portability: 'direct' },
  { prefix: 'heron-recipes', runtime: 'gsap', portability: 'direct' },
  { prefix: 'three-reference', runtime: 'three-rAF', portability: 'reference-only' },
];

function ruleFor(relPath, text) {
  const top = relPath.split('/')[0];
  const rule = RULES.find((item) => item.prefix === top);
  if (!rule) return null;
  return rule.detect ? rule.detect(text) : { runtime: rule.runtime, portability: rule.portability };
}

/** 拆出 frontmatter；没有则返回 null。 */
function splitFrontmatter(text) {
  const match = /^\s*---\s*\r?\n([\s\S]*?)\r?\n---\s*\r?\n/.exec(text);
  if (!match) return null;
  return { head: match[1], body: text.slice(match[0].length) };
}

/** 复刻 ShotRenderTools.cardSummary 的首行兜底口径，保证加 frontmatter 前后摘要不变。 */
function titleOf(text) {
  const first = text.split(/\r?\n/, 1)[0] ?? '';
  if (!first.startsWith('# ')) return null;
  return first.slice(2).trim().replace(/^\S+\s*·\s*/, '');
}

function collect(dir, out) {
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const full = join(dir, entry.name);
    const rel = relative(ROOT, full).split(sep).join('/');
    if (entry.isDirectory()) {
      if (rel.split('/').length < 4) collect(full, out);
      continue;
    }
    const segments = rel.split('/');
    if (!entry.name.endsWith('.md') || segments.length < 2 || NON_CARDS.has(entry.name)) continue;
    if (segments[0] === 'recipes') continue;
    out.push({ full, rel, segments });
  }
}

const cards = [];
collect(ROOT, cards);

const stats = new Map();
const skipped = [];
let created = 0;
let patched = 0;
let untouched = 0;

for (const card of cards.sort((a, b) => a.rel.localeCompare(b.rel))) {
  const raw = readFileSync(card.full, 'utf8');
  const label = ruleFor(card.rel, raw);
  const top = card.segments[0];
  const bucket = stats.get(top) ?? { total: 0, runtime: new Map(), portability: new Map() };
  bucket.total++;
  if (!label) {
    skipped.push(card.rel);
    stats.set(top, bucket);
    continue;
  }
  bucket.runtime.set(label.runtime, (bucket.runtime.get(label.runtime) ?? 0) + 1);
  bucket.portability.set(label.portability, (bucket.portability.get(label.portability) ?? 0) + 1);
  stats.set(top, bucket);

  const front = splitFrontmatter(raw);
  if (front) {
    const lines = front.head.split(/\r?\n/);
    const present = new Set();
    for (const line of lines) {
      const match = /^([\w\u4e00-\u9fa5]+):\s*(.*)$/.exec(line);
      if (match) present.add(match[1]);
    }
    const missing = FIELDS.filter((field) => !present.has(field));
    if (missing.length === 0) {
      untouched++;
      continue;
    }
    const extra = missing.map((field) => `${field}: ${label[field]}`).join('\n');
    const next = `---\n${front.head.replace(/\s*$/, '')}\n${extra}\n---\n${front.body}`;
    if (!DRY) writeFileSync(card.full, next, 'utf8');
    patched++;
    continue;
  }

  const title = titleOf(raw);
  if (!title) {
    skipped.push(`${card.rel}（无 frontmatter 且首行不是 # 标题）`);
    continue;
  }
  const next = `---\n一句话: ${title}\nruntime: ${label.runtime}\nportability: ${label.portability}\n---\n\n${raw}`;
  if (!DRY) writeFileSync(card.full, next, 'utf8');
  created++;
}

const mode = DRY ? 'DRY-RUN（未写盘）' : '已落盘';
console.log(`tag-card-runtime · ${mode} · root=${ROOT}`);
console.log(`cards=${cards.length} 新增frontmatter=${created} 补字段=${patched} 已完整=${untouched} 跳过=${skipped.length}`);
for (const [top, bucket] of [...stats.entries()].sort((a, b) => a[0].localeCompare(b[0]))) {
  const runtime = [...bucket.runtime.entries()].map(([key, value]) => `${key}×${value}`).join(' ');
  const portability = [...bucket.portability.entries()].map(([key, value]) => `${key}×${value}`).join(' ');
  console.log(`  ${top.padEnd(24)} total=${String(bucket.total).padEnd(4)} runtime[${runtime}]  portability[${portability}]`);
}
if (skipped.length > 0) {
  console.log('跳过的文件：');
  for (const item of skipped) console.log(`  - ${item}`);
}
