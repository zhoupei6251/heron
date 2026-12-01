// 成片可量指标：平均亮度、帧间差、硬切点、最长近静止段、响度。
// 口径与 docs/architecture/visual-benchmark.md 同步。黑场与冻结已有 VideoSignalCheck，这里不重复。
// 用法：node measure.mjs <视频> [--gate]    --gate 不达标时退出码 1。
// 没有依赖，只需要 PATH 里有 ffmpeg 与 ffprobe。
import { spawnSync } from 'node:child_process';
import { pathToFileURL } from 'node:url';

/** 基准阈值：帧间差下限、响度目标与容差、最长近静止上限。 */
export const BENCHMARK = { minFrameDiff: 0.6, lufs: -14, lufsTolerance: 1, maxStillSeconds: 3 };
/** 帧间差低于此值算「几乎一样」（0–255 亮度刻度）。shortcut: 经验值，等收够真片数据再校。 */
const STILL_DIFF = 0.05;
const CUT_SCENE = 0.25;

function ffmpeg(args) {
  const run = spawnSync('ffmpeg', ['-hide_banner', '-nostats', ...args], { encoding: 'utf8', maxBuffer: 1 << 28 });
  if (run.error) throw new Error(`ffmpeg 跑不起来：${run.error.message}`);
  return run;
}

function probe(args) {
  const run = spawnSync('ffprobe', ['-v', 'error', ...args], { encoding: 'utf8' });
  if (run.error || run.status !== 0) throw new Error(`ffprobe 失败：${run.error?.message ?? run.stderr}`);
  return run.stdout.trim();
}

/** 从 signalstats 的 metadata 打印里取逐帧 YAVG 与 YDIF。第一帧没有前帧，YDIF 不计。 */
export function parseFrames(stdout) {
  const frames = [];
  for (const line of stdout.split(/\r?\n/)) {
    if (line.startsWith('frame:')) frames.push({});
    const luma = line.match(/^lavfi\.signalstats\.YAVG=(\S+)/);
    if (luma && frames.length) frames.at(-1).luma = Number(luma[1]);
    const diff = line.match(/^lavfi\.signalstats\.YDIF=(\S+)/);
    if (diff && frames.length) frames.at(-1).diff = Number(diff[1]);
  }
  return frames.filter((f) => Number.isFinite(f.luma) && Number.isFinite(f.diff));
}

export function summarize(frames, durationSeconds) {
  const diffs = frames.slice(1).map((f) => f.diff);
  const mean = (xs) => (xs.length ? xs.reduce((a, b) => a + b, 0) / xs.length : 0);
  const fps = frames.length / durationSeconds;
  let run = 0;
  let longest = 0;
  for (const d of diffs) {
    run = d < STILL_DIFF ? run + 1 : 0;
    longest = Math.max(longest, run);
  }
  return {
    frames: frames.length,
    meanLuma: +mean(frames.map((f) => f.luma)).toFixed(2),
    meanFrameDiff: +mean(diffs).toFixed(3),
    longestStillSeconds: +(longest / fps).toFixed(2),
  };
}

/** 测一条视频，返回可直接写进报告的 JSON。没有音频轨时 lufs 为 null。 */
export function measure(file) {
  const durationSeconds = Number(probe(['-show_entries', 'format=duration', '-of', 'csv=p=0', file]));
  if (!(durationSeconds > 0)) throw new Error(`读不到时长：${file}`);

  // 缩到 270 宽再算：帧间差是平均绝对差，缩放几乎不改它，但能快几倍。
  const stats = ffmpeg(['-i', file, '-an', '-vf', 'scale=270:-2,signalstats,metadata=print:file=-', '-f', 'null', '-']);
  if (stats.status !== 0) throw new Error(`signalstats 失败：${stats.stderr.slice(-300)}`);
  const result = { file, durationSeconds: +durationSeconds.toFixed(2), ...summarize(parseFrames(stats.stdout), durationSeconds) };

  const cuts = ffmpeg(['-i', file, '-an', '-vf', `scale=270:-2,select='gt(scene,${CUT_SCENE})',showinfo`, '-f', 'null', '-']);
  const times = [...cuts.stderr.matchAll(/pts_time:([0-9.]+)/g)].map((m) => +Number(m[1]).toFixed(2));
  Object.assign(result, { hardCuts: times.length, cutTimes: times });

  const hasAudio = probe(['-select_streams', 'a', '-show_entries', 'stream=index', '-of', 'csv=p=0', file]) !== '';
  let lufs = null;
  if (hasAudio) {
    const loud = ffmpeg(['-i', file, '-vn', '-af', 'ebur128=framelog=quiet', '-f', 'null', '-']);
    const last = [...loud.stderr.matchAll(/I:\s+(-?[0-9.]+)\s+LUFS/g)].at(-1);
    lufs = last ? Number(last[1]) : null;
  }
  return { ...result, lufs };
}

/** 基准判定：返回未达标的中文原因，空数组即达标。缺音频也算不达标。 */
export function gate(report) {
  const failures = [];
  if (report.meanFrameDiff < BENCHMARK.minFrameDiff) failures.push(`帧间差 ${report.meanFrameDiff} 低于 ${BENCHMARK.minFrameDiff}，画面太静`);
  if (report.longestStillSeconds > BENCHMARK.maxStillSeconds) failures.push(`最长近静止 ${report.longestStillSeconds} 秒，超过 ${BENCHMARK.maxStillSeconds} 秒`);
  if (report.lufs === null) failures.push('没有音频轨或响度读不出');
  else if (Math.abs(report.lufs - BENCHMARK.lufs) > BENCHMARK.lufsTolerance) failures.push(`响度 ${report.lufs} LUFS，偏离 ${BENCHMARK.lufs}±${BENCHMARK.lufsTolerance}`);
  return failures;
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const [file, flag] = process.argv.slice(2);
  if (!file) {
    console.error('用法：node measure.mjs <视频> [--gate]');
    process.exit(2);
  }
  const report = measure(file);
  console.log(JSON.stringify(report, null, 2));
  if (flag === '--gate') {
    const failures = gate(report);
    failures.forEach((reason) => console.error(`未达标：${reason}`));
    process.exit(failures.length ? 1 : 0);
  }
}
