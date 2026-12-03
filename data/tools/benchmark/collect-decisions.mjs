import { existsSync, mkdirSync, readdirSync, readFileSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { pathToFileURL } from 'node:url';

/** CreativeReview 的 PASS 下限；低于它的维度记为失败维度。 */
const PASS_MIN = 80;

function readJson(path) {
  if (!path || !existsSync(path)) return null;
  try {
    return JSON.parse(readFileSync(path, 'utf8'));
  } catch {
    return null;
  }
}

/** 验收产物是 Artifact 包装：内容在 body，老文件也可能直接是裸对象。 */
function unwrap(value) {
  return value && typeof value === 'object' && value.body && typeof value.body === 'object' ? value.body : value;
}

function shotIdsFrom(dir, suffix) {
  if (!existsSync(dir)) return [];
  return readdirSync(dir).filter(name => name.endsWith(suffix))
    .map(name => name.slice(0, -suffix.length));
}

/**
 * 从验收产物目录生成镜头决策审计：只读 storyboard、manifest、review、scene-gaps。
 *
 * @param {string} root 运行目录或 composition 目录
 * @returns {{film: object, shots: object[]}}
 */
export function collectDecisions(root) {
  const composition = existsSync(join(root, 'composition')) ? join(root, 'composition') : root;
  const shotsDir = join(composition, 'shots');
  const storyboard = unwrap(readJson(join(composition, 'storyboard.json'))
    ?? readJson(join(root, 'acceptance-plan', 'storyboard.json'))
    ?? readJson(join(dirname(composition), 'acceptance-plan', 'storyboard.json')));
  const storyShots = Array.isArray(storyboard?.shots) ? storyboard.shots : [];
  const gapsAvailable = existsSync(join(composition, 'scene-gaps.json'));
  const gaps = readJson(join(composition, 'scene-gaps.json'));
  const gapById = new Map((Array.isArray(gaps) ? gaps : []).map(gap => [gap.shotId, gap]));

  const ids = new Set(storyShots.map(shot => shot.shotId));
  for (const id of shotIdsFrom(shotsDir, '.manifest.json')) ids.add(id);
  for (const id of shotIdsFrom(shotsDir, '.review.json')) ids.add(id);

  const shots = [...ids].sort().map(shotId => {
    const story = storyShots.find(item => item.shotId === shotId) ?? {};
    const manifest = unwrap(readJson(join(shotsDir, `${shotId}.manifest.json`)));
    const review = unwrap(readJson(join(shotsDir, `${shotId}.review.json`)));
    const dimensions = review?.dimensions && typeof review.dimensions === 'object' ? review.dimensions : {};
    return {
      shotId,
      startMs: story.startMs ?? null,
      endMs: story.endMs ?? null,
      caption: story.caption ?? null,
      world: story.world ?? null,
      visualMethod: story.visualMethod ?? null,
      declared: manifest?.implementationType === 'SCENE_SPEC',
      implementation: manifest?.implementationType ?? 'unknown',
      components: Array.isArray(manifest?.componentIds) ? manifest.componentIds : [],
      attempt: manifest?.attempt ?? null,
      verdict: review?.verdict ?? 'unknown',
      score: review?.score ?? null,
      dimensions,
      failedDimensions: Object.entries(dimensions)
        .filter(([, value]) => typeof value === 'number' && value < PASS_MIN).map(([key]) => key),
      findings: Array.isArray(review?.findings) ? review.findings : [],
      repairTargets: Array.isArray(review?.repairTargets) ? review.repairTargets : [],
      gap: gapById.get(shotId) ?? null,
    };
  });

  const declarations = { SCENE_SPEC: 0, HTML: 0, unknown: 0 };
  const verdicts = {};
  const components = {};
  let fallback = 0;
  for (const shot of shots) {
    declarations[shot.implementation] = (declarations[shot.implementation] ?? 0) + 1;
    verdicts[shot.verdict] = (verdicts[shot.verdict] ?? 0) + 1;
    for (const component of shot.components) components[component] = (components[component] ?? 0) + 1;
    if (shot.gap) fallback += 1;
  }

  const total = shots.length;
  return {
    film: {
      shots: total,
      declared: declarations.SCENE_SPEC,
      html: declarations.HTML,
      unknown: declarations.unknown,
      fallback,
      declaredShare: `${declarations.SCENE_SPEC}/${total}`,
      fallbackRate: `${fallback}/${total}`,
      gapsAvailable,
      verdicts,
      components,
    },
    shots,
  };
}

if (import.meta.url === pathToFileURL(process.argv[1] ?? '').href) {
  const root = process.argv[2];
  if (!root) {
    console.error('用法: node collect-decisions.mjs <运行目录|composition目录>');
    process.exit(2);
  }
  const composition = existsSync(join(root, 'composition')) ? join(root, 'composition') : root;
  const report = collectDecisions(root);
  mkdirSync(composition, { recursive: true });
  writeFileSync(join(composition, 'shot-decisions.json'), `${JSON.stringify(report, null, 2)}\n`);
  console.log(`shots=${report.film.shots} declared=${report.film.declared} html=${report.film.html} `
    + `fallback=${report.film.fallbackRate} verdicts=${JSON.stringify(report.film.verdicts)}`);
}
