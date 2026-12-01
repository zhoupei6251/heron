// 给成片抽 5 个关键时刻出横排对比图：0s 首帧、5.3s 第一块、10.7s 读数高位、15.3s 揭晓、18.5s 收束。
// 用法：node snapshots.mjs <video> <outdir>
import { spawnSync } from 'node:child_process';
import { mkdirSync } from 'node:fs';
import { join } from 'node:path';

const video = process.argv[2];
const out = process.argv[3] || 'shots';
const times = [0, 5.3, 10.7, 15.3, 18.5];
mkdirSync(out, { recursive: true });
for (const t of times) {
  const file = join(out, `t${String(t).replace('.', '_')}.jpg`);
  const r = spawnSync('ffmpeg', ['-y', '-ss', String(t), '-i', video, '-frames:v', '1',
    '-vf', 'scale=540:-1', '-q:v', '3', file], { encoding: 'utf8' });
  if (r.status !== 0) { console.error(`帧 ${t}s 抽取失败：${r.stderr.slice(-200)}`); process.exit(1); }
  console.log(file);
}
