// 只验可机械判定的部分：单镜连续、时长对。纸感与节奏由审片维度看。
export default async ({ measure, video }) => {
  const m = measure(video);
  const failures = [];
  if (Math.abs(m.durationSeconds - 4.2) > 0.2) failures.push(`时长 ${m.durationSeconds}s，应为 4.2±0.2s`);
  if (m.hardCuts > 0) failures.push(`出现 ${m.hardCuts} 次硬切（cutTimes ${m.cutTimes.join(',')}）`);
  return failures;
};
