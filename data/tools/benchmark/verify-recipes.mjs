// 配方复验：把目录式配方或旧卡的 HTML 骨架放进临时 composition，跑 check、draft 渲染与量化检查。
// 用法：node verify-recipes.mjs [--kit <heron-kit.js>] [--cli <hyperframes/dist/cli.js>] [--dir <配方目录>]
// 默认路径都相对本脚本（data/tools/benchmark/）；缺任何一个就直接报错，不静默跳过。
import { spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { copyFileSync, existsSync, mkdirSync, mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { measure } from './measure.mjs';
const here = dirname(fileURLToPath(import.meta.url));
/** 每个骨架的帧间差下限：骨架比整片短且主体占画面一部分，此值只用来抓「完全不动」。shortcut: 经验值，收到真跑数据再校。 */
const MIN_FRAME_DIFF = 0.15;
const MAX_STILL_SECONDS = 1.5;
/** 验证用世界：与真实管线一样由三个令牌驱动，骨架不写死色值。@font-face 与 CreativeScenes 注入的那段一致。 */
const TOKENS = ':root{--bg:#0b1626;--fg:#e9e3d3;--accent:#f2c55c;--font-body:"Noto Sans SC",sans-serif}\n'
  + '@font-face{font-family:"Noto Sans SC";src:url("fonts/NotoSansSC-Regular.otf") format("opentype");font-weight:100 900;font-style:normal;}\n';
/** 仓库里唯一的思源黑体来源；管线每镜把它复制进 stage，这里同样复制，别另找一份。 */
const FONT = resolve(here, '../../profiles/_shared/fonts/NotoSansSC-Regular.otf');

function option(name, fallback) {
  const i = process.argv.indexOf(`--${name}`);
  return i > 0 ? resolve(process.argv[i + 1]) : fallback;
}

function need(path, what) {
  if (!existsSync(path)) throw new Error(`找不到${what}：${path}（用 --${what === 'kit' ? 'kit' : what === 'cli' ? 'cli' : 'dir'} 指定）`);
  return path;
}

/** 取卡里第一个 html 围栏块；没有就报错。 */
export function skeleton(markdown) {
  const match = markdown.match(/```html\r?\n([\s\S]*?)\r?\n```/);
  if (!match) throw new Error('卡里没有 ```html 骨架');
  return match[1];
}

/** 声明了 qualityChecks 就必须有本卡断言来兑现：否则只是写在卡上的空话。 */
const SHARED_CHECKS = new Set(['subject_visibility', 'motion_continuity']);

export function unfulfilledChecks(qualityChecks, hasAssert) {
  if (!Array.isArray(qualityChecks)) return [];
  return qualityChecks.filter((check) => !SHARED_CHECKS.has(check) && !hasAssert);
}

/** 未兑现只告警不判失败：现有 7 张卡都还没写断言，判失败会把整套闸从全绿变全红。 */
export function checkCoverage(qualityChecks, hasAssert) {
  const missing = unfulfilledChecks(qualityChecks, hasAssert);
  return missing.length ? [`qualityChecks 未兑现（仅告警）：${missing.join('、')}——没有 assert.mjs 执行它`] : [];
}

/** 目录式五件套的输入解析：recipe.json + index.html + 可选 assert.mjs；不满足就报错，不静默回退。 */
function loadRecipe(entry) {
  if (!entry.isDirectory) {
    return { html: skeleton(readFileSync(entry.path, 'utf8')) };
  }
  const htmlPath = join(entry.path, 'index.html');
  const notesPath = join(entry.path, 'NOTES.md');
  for (const path of [htmlPath, notesPath]) {
    if (!existsSync(path)) throw new Error(`缺少 ${path}`);
  }
  const meta = JSON.parse(readFileSync(join(entry.path, 'recipe.json'), 'utf8'));
  if (meta.recipeId !== entry.name || !Number.isInteger(meta.version) || meta.version < 1
      || meta.runtime !== 'hyperframes' || meta.deterministic !== true
      || !meta.summary?.trim() || !meta.category?.trim()
      || !Array.isArray(meta.supportedWorlds) || !meta.supportedWorlds.length
      || !Array.isArray(meta.qualityChecks) || !meta.qualityChecks.length
      || !meta.inputSchema || typeof meta.inputSchema !== 'object' || Array.isArray(meta.inputSchema)) {
    throw new Error('recipe.json 标识、版本或必填元数据非法');
  }
  const assertPath = join(entry.path, 'assert.mjs');
  return { html: readFileSync(htmlPath, 'utf8'), assertPath: existsSync(assertPath) ? assertPath : null,
    qualityChecks: meta.qualityChecks };
}

function run(command, args) {
  return spawnSync(command, args, { encoding: 'utf8', maxBuffer: 1 << 26 });
}

async function verifyOne(entry, { kit, cli, gsap }) {
  const recipe = loadRecipe(entry);
  const dir = mkdtempSync(join(tmpdir(), 'heron-recipe-'));
  try {
    mkdirSync(join(dir, 'vendor'));
    mkdirSync(join(dir, 'fonts'));
    copyFileSync(FONT, join(dir, 'fonts', 'NotoSansSC-Regular.otf'));
    copyFileSync(gsap, join(dir, 'vendor', 'gsap.min.js'));
    copyFileSync(kit, join(dir, 'vendor', 'heron-kit.js'));
    writeFileSync(join(dir, 'tokens.css'), TOKENS);
    writeFileSync(join(dir, 'index.html'), recipe.html);

    const check = run('node', [cli, 'check', dir, '--no-cache', '--json']);
    const jsonStart = check.stdout.indexOf('{');
    if (jsonStart < 0) return { ok: false, why: `check 没有输出 JSON：${check.stderr.slice(-200)}` };
    const report = JSON.parse(check.stdout.slice(jsonStart));
    const errors = ['lint', 'runtime', 'layout'].flatMap((part) =>
      (report[part]?.findings ?? []).filter((f) => f.severity === 'error').map((f) => `${part}:${f.code} ${f.message}`));
    if (!report.ok || errors.length) return { ok: false, why: `check 不过：${errors.slice(0, 3).join(' | ') || 'ok=false'}` };

    const out = join(dir, 'out.mp4');
    const render = run('node', [cli, 'render', dir, '--quality', 'draft', '--fps', '30', '--workers', '1', '--quiet', '--output', out]);
    if (render.status !== 0 || !existsSync(out)) return { ok: false, why: `render 失败：${(render.stderr || render.stdout).slice(-300)}` };

    const m = measure(out);
    const warnings = checkCoverage(recipe.qualityChecks, Boolean(recipe.assertPath));
    const failures = [];
    if (m.meanFrameDiff < MIN_FRAME_DIFF) failures.push(`帧间差 ${m.meanFrameDiff} < ${MIN_FRAME_DIFF}，几乎不动`);
    if (m.longestStillSeconds > MAX_STILL_SECONDS) failures.push(`最长近静止 ${m.longestStillSeconds}s > ${MAX_STILL_SECONDS}s`);
    if (recipe.assertPath) failures.push(...await runAsserts(recipe.assertPath, out));
    if (!failures.length && entry.isDirectory) {
      const preview = join(dir, 'preview.png');
      const frame = run('ffmpeg', ['-v', 'error', '-ss', Math.min(1.5, m.durationSeconds / 2).toFixed(2), '-i', out,
        '-frames:v', '1', '-vf', 'scale=360:-2', '-threads', '1', preview]);
      if (frame.status !== 0 || !existsSync(preview)) failures.push(`preview.png 抽帧失败：${frame.stderr}`);
      else copyFileSync(preview, join(entry.path, 'preview.png'));
    }
    return { ok: failures.length === 0, why: failures.join('；'), warnings, frameDiff: m.meanFrameDiff, still: m.longestStillSeconds, seconds: m.durationSeconds };
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
}

/** 断言脚本契约：export default async ({ measure }) => string[]，返回失败清单；空数组即通过。 */
async function runAsserts(assertPath, out) {
  const mod = await import(pathToFileURL(assertPath).href);
  if (typeof mod.default !== 'function') throw new Error('assert.mjs 必须默认导出 async 函数');
  const failures = await mod.default({ measure, video: out });
  if (!Array.isArray(failures)) throw new Error('assert.mjs 必须返回失败清单数组');
  return failures;
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const kit = need(option('kit', resolve(here, '../../creative-knowledge/kit/heron-kit.js')), 'kit');
  const cli = need(option('cli', resolve(here, '../node_modules/hyperframes/dist/cli.js')), 'cli');
  const dir = need(option('dir', resolve(here, '../../creative-knowledge/recipes')), 'dir');
  const gsap = need(resolve(dirname(cli), '../../gsap/dist/gsap.min.js'), 'gsap');
  const kitHash = createHash('sha256').update(readFileSync(kit)).digest('hex').slice(0, 12);
  console.log(`kit ${kit}\nkit sha256:${kitHash}\n`);
  // 目录条目与 .md 卡并存：目录=五件套（recipe.json+index.html），.md=旧单文件卡。
  const entries = readdirSync(dir, { withFileTypes: true })
    .filter((e) => e.isDirectory() || (e.isFile() && e.name.endsWith('.md')))
    .map((e) => ({ isDirectory: e.isDirectory(), name: e.name, path: join(dir, e.name) }))
    .sort((a, b) => a.name.localeCompare(b.name));
  let failed = entries.length === 0 ? 1 : 0;
  if (failed) console.error(`没有配方：${dir}`);
  for (const entry of entries) {
    let result;
    try {
      result = await verifyOne(entry, { kit, cli, gsap });
    } catch (error) {
      result = { ok: false, why: error.message };
    }
    if (!result.ok) failed++;
    if (result.warnings?.length) console.log(`WARN ${entry.name}  ${result.warnings.join('；')}`);
    console.log(`${result.ok ? 'PASS' : 'FAIL'} ${entry.name}  ${result.ok ? `帧间差 ${result.frameDiff}  最长近静止 ${result.still}s  ${result.seconds}s` : result.why}`);
  }
  process.exit(failed ? 1 : 0);
}
