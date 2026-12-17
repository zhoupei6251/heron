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

/** 每秒平均帧间差曲线（长度 = ceil(durationSeconds)，末尾不足 1 秒也占一格）。 */
export function motionCurve(frames, durationSeconds) {
  const fps = frames.length / durationSeconds;
  const buckets = Math.max(1, Math.ceil(durationSeconds));
  const sums = new Array(buckets).fill(0);
  const counts = new Array(buckets).fill(0);
  for (let i = 1; i < frames.length; i++) {
    const sec = Math.min(buckets - 1, Math.floor(i / fps));
    sums[sec] += frames[i].diff;
    counts[sec] += 1;
  }
  return sums.map((sum, i) => (counts[i] ? +(sum / counts[i]).toFixed(3) : 0));
}

/** 寻峰：比相邻秒高、且高于近静止线的局部峰，取最高的前 max 个（秒索引 + 数值）。 */
export function motionPeaks(curve, max = 3) {
  const peaks = [];
  for (let i = 0; i < curve.length; i++) {
    const left = i > 0 ? curve[i - 1] : -1;
    const right = i + 1 < curve.length ? curve[i + 1] : -1;
    if (curve[i] > left && curve[i] >= right && curve[i] > STILL_DIFF) peaks.push({ sec: i, diff: curve[i] });
  }
  return peaks.sort((a, b) => b.diff - a.diff || a.sec - b.sec).slice(0, max);
}

/** 画面太平的秒数：每秒平均帧间差低于近静止线的格数。 */
export function tallyFlatSeconds(curve) {
  return curve.filter((value) => value < STILL_DIFF).length;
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
  const curve = motionCurve(frames, durationSeconds);
  return {
    frames: frames.length,
    meanLuma: +mean(frames.map((f) => f.luma)).toFixed(2),
    meanFrameDiff: +mean(diffs).toFixed(3),
    longestStillSeconds: +(longest / fps).toFixed(2),
    motionCurve: curve,
    motionPeaks: motionPeaks(curve),
    flatSeconds: tallyFlatSeconds(curve),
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

/**
 * 基准判定：返回未达标的中文原因，空数组即达标。缺音频也算不达标。
 * lufs 可覆盖：Java 混音按 −16±1 交付，平台基准是 −14±1；两套口径都要能单独判定。
 */
export function gate(report, lufs = BENCHMARK.lufs, lufsTolerance = BENCHMARK.lufsTolerance) {
  const failures = [];
  if (report.meanFrameDiff < BENCHMARK.minFrameDiff) failures.push(`帧间差 ${report.meanFrameDiff} 低于 ${BENCHMARK.minFrameDiff}，画面太静`);
  if (report.longestStillSeconds > BENCHMARK.maxStillSeconds) failures.push(`最长近静止 ${report.longestStillSeconds} 秒，超过 ${BENCHMARK.maxStillSeconds} 秒`);
  if (report.lufs === null) failures.push('没有音频轨或响度读不出');
  else if (Math.abs(report.lufs - lufs) > lufsTolerance) failures.push(`响度 ${report.lufs} LUFS，偏离 ${lufs}±${lufsTolerance}`);
  return failures;
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const args = process.argv.slice(2);
  const lufsArg = args.find((arg) => arg.startsWith('--lufs='));
  const file = args.find((arg) => !arg.startsWith('--'));
  const flag = args.find((arg) => arg === '--gate');
  if (!file) {
    console.error('用法：node measure.mjs <视频> [--gate] [--lufs=-16] [--lufs-tolerance=1]');
    process.exit(2);
  }
  const lufs = lufsArg ? Number(lufsArg.slice('--lufs='.length)) : BENCHMARK.lufs;
  const toleranceArg = args.find((arg) => arg.startsWith('--lufs-tolerance='));
  const lufsTolerance = toleranceArg ? Number(toleranceArg.slice('--lufs-tolerance='.length)) : BENCHMARK.lufsTolerance;
  const report = measure(file);
  console.log(JSON.stringify(report, null, 2));
  if (flag) {
    const failures = gate(report, lufs, lufsTolerance);
    failures.forEach((reason) => console.error(`未达标：${reason}`));
    process.exit(failures.length ? 1 : 0);
  }
}
