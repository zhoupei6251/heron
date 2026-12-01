// 配方卡复验：把每张卡里第一个 ```html 骨架放进临时 composition，跑 hyperframes check、draft 渲染、measure。
// 为什么需要：卡里的骨架直接调 heron-kit.js 的 API，kit 改了卡就会过期，合并后必须重跑。
// 用法：node verify-recipes.mjs [--kit <heron-kit.js>] [--cli <hyperframes/dist/cli.js>] [--dir <卡片目录>]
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

function run(command, args) {
  return spawnSync(command, args, { encoding: 'utf8', maxBuffer: 1 << 26 });
}

function verifyOne(file, { kit, cli, gsap }) {
  const dir = mkdtempSync(join(tmpdir(), 'heron-recipe-'));
  try {
    mkdirSync(join(dir, 'vendor'));
    mkdirSync(join(dir, 'fonts'));
    copyFileSync(FONT, join(dir, 'fonts', 'NotoSansSC-Regular.otf'));
    copyFileSync(gsap, join(dir, 'vendor', 'gsap.min.js'));
    copyFileSync(kit, join(dir, 'vendor', 'heron-kit.js'));
    writeFileSync(join(dir, 'tokens.css'), TOKENS);
    writeFileSync(join(dir, 'index.html'), skeleton(readFileSync(file, 'utf8')));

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
    const failures = [];
    if (m.meanFrameDiff < MIN_FRAME_DIFF) failures.push(`帧间差 ${m.meanFrameDiff} < ${MIN_FRAME_DIFF}，几乎不动`);
    if (m.longestStillSeconds > MAX_STILL_SECONDS) failures.push(`最长近静止 ${m.longestStillSeconds}s > ${MAX_STILL_SECONDS}s`);
    return { ok: failures.length === 0, why: failures.join('；'), frameDiff: m.meanFrameDiff, still: m.longestStillSeconds, seconds: m.durationSeconds };
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const kit = need(option('kit', resolve(here, '../../creative-knowledge/kit/heron-kit.js')), 'kit');
  const cli = need(option('cli', resolve(here, '../node_modules/hyperframes/dist/cli.js')), 'cli');
  const dir = need(option('dir', resolve(here, '../../creative-knowledge/reference-cards/heron-recipes')), 'dir');
  const gsap = need(resolve(dirname(cli), '../../gsap/dist/gsap.min.js'), 'gsap');
  const kitHash = createHash('sha256').update(readFileSync(kit)).digest('hex').slice(0, 12);
  console.log(`kit ${kit}\nkit sha256:${kitHash}\n`);
  let failed = 0;
  for (const name of readdirSync(dir).filter((n) => n.endsWith('.md')).sort()) {
    let result;
    try {
      result = verifyOne(join(dir, name), { kit, cli, gsap });
    } catch (error) {
      result = { ok: false, why: error.message };
    }
    if (!result.ok) failed++;
    console.log(`${result.ok ? 'PASS' : 'FAIL'} ${name}  ${result.ok ? `帧间差 ${result.frameDiff}  最长近静止 ${result.still}s  ${result.seconds}s` : result.why}`);
  }
  process.exit(failed ? 1 : 0);
}
