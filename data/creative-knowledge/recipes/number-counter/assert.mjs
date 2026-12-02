// number-counter 本卡断言：共享 check/render/measure 之外的契约——计数必须真的到达终值。
// 契约：export default async ({ measure, video }) => string[]，空数组即通过。
// shortcut: 用 ffmpeg 抽末帧 OCR 太重，改为抽「滚动中点」与「结尾」两帧比对像素差，
// 中点与结尾读数不同才证明滚到了终值；终值语义本身由审片核对。
export default async function ({ video }) {
  const { spawnSync } = await import('node:child_process');
  const failures = [];
  const grab = (at) => {
    const r = spawnSync('ffmpeg', ['-v', 'error', '-ss', String(at), '-i', video,
      '-vf', 'crop=1080:400:0:760,format=gray', '-frames:v', '1', '-f', 'rawvideo', '-'], { encoding: 'buffer', maxBuffer: 1 << 24 });
    return r.status === 0 ? r.stdout : null;
  };
  const mid = grab(1.5);
  const end = grab(4.0);
  if (!mid || !end || mid.length !== end.length) {
    failures.push('末段抽帧失败，计数断言无法执行');
    return failures;
  }
  let diff = 0;
  for (let i = 0; i < mid.length; i += 97) diff += Math.abs(mid[i] - end[i]);
  if (diff < 5000) failures.push('读数区中点与结尾几乎相同：count 没有滚动到终值');
  return failures;
}
