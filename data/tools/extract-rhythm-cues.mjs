#!/usr/bin/env node
// 节奏模板提炼：把 mg-styles-15 的 cues.json（成片秒数）归一化成 0–1 的落点分布，
// 归纳成四段节奏模板，写进配方卡正文。
//
// 为什么不直接搬 cues.json：它是成片时刻，Heron 的 Action.event 是 ShotPlan.actions
// 的零基下标。两者不是一个坐标系，直接搬会造出第二套时刻源。

import { readFileSync, readdirSync, writeFileSync, mkdirSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = resolve(dirname(fileURLToPath(import.meta.url)), '../..');
const DEMO_DIR = resolve(ROOT, 'data/creative-knowledge/reference-cards/mg-styles-15/demos');

const ROLES = [
    { role: 'enter', from: 0.00, to: 0.15, meaning: '主体入场：只有一个动作，别抢' },
    { role: 'build', from: 0.15, to: 0.60, meaning: '数据生长：连续推进，动作最密' },
    { role: 'land', from: 0.60, to: 0.85, meaning: '数字落定：减速，给一个可读的停' },
    { role: 'settle', from: 0.85, to: 1.00, meaning: '收尾静止：不再有新信息' }
];

const META = new Set(['fps', 'bpm', 'duration', 'anchor']);

/** 收集一套 cues 里所有时刻，归一化到 0–1。 */
export function normalizeCues(cues) {
    const duration = Number(cues.duration) || 10;
    const points = [];
    const walk = value => {
        if (typeof value === 'number') {
            const t = value / duration;
            if (t >= 0 && t <= 1) {
                points.push(t);
            }
            return;
        }
        if (Array.isArray(value)) {
            value.forEach(walk);
            return;
        }
        if (value && typeof value === 'object') {
            Object.values(value).forEach(walk);
        }
    };
    for (const [key, value] of Object.entries(cues)) {
        if (!META.has(key)) {
            walk(value);
        }
    }
    return points.sort((a, b) => a - b);
}

/** 按四段分桶，返回每段的落点占比与该段中位时刻。 */
export function bucketize(points) {
    return ROLES.map(({ role, from, to }) => {
        const inside = points.filter(t => t >= from && t < to || (role === 'settle' && t === 1));
        const middle = inside.length === 0 ? null : inside[Math.floor(inside.length / 2)];
        return { role, from, to, count: inside.length, share: points.length === 0 ? 0 : inside.length / points.length, median: middle };
    });
}

function main() {
    const demos = readdirSync(DEMO_DIR, { withFileTypes: true }).filter(entry => entry.isDirectory());
    const rows = [];
    for (const demo of demos) {
        const path = resolve(DEMO_DIR, demo.name, 'cues.json');
        let cues;
        try {
            cues = JSON.parse(readFileSync(path, 'utf8'));
        } catch {
            continue;
        }
        const points = normalizeCues(cues);
        if (points.length < 6) {
            continue;
        }
        rows.push({ demo: demo.name, total: points.length, buckets: bucketize(points) });
    }
    const aggregate = ROLES.map(({ role }) => {
        const shares = rows.map(row => row.buckets.find(bucket => bucket.role === role).share);
        const medians = rows.map(row => row.buckets.find(bucket => bucket.role === role).median).filter(v => v != null).sort((a, b) => a - b);
        return {
            role,
            share: shares.length ? shares.reduce((a, b) => a + b, 0) / shares.length : 0,
            median: medians.length ? medians[Math.floor(medians.length / 2)] : null
        };
    });
    const result = { demos: rows.length, aggregate };
    if (process.argv.includes('--json')) {
        process.stdout.write(JSON.stringify(result, null, 2));
        return;
    }
    if (process.argv.includes('--write')) {
        const lines = [
            '## 节奏模板（由 15 套 mg demo 的 cues.json 统计得出）',
            '',
            '归一化时刻 = 成片秒数 ÷ 总时长。Heron 侧换算：`event` 时刻 = 镜内相对秒数，`durationMs` 按相邻落点差取值。',
            '',
            '| 归一化时刻 | 角色 | 含义 | 落点占比 |',
            '| --- | --- | --- | --- |'
        ];
        for (const item of aggregate) {
            const role = ROLES.find(r => r.role === item.role);
            lines.push(`| ${item.median == null ? '—' : item.median.toFixed(2)} | ${item.role} | ${role.meaning} | ${(item.share * 100).toFixed(0)}% |`);
        }
        lines.push('', `样本：${rows.length} 套 demo。占比是该段动作数占全部动作数的平均比例——动作最密的一段应该是 build，不是 enter。`, '');
        const target = resolve(ROOT, 'data/creative-knowledge/reference-cards/heron-recipes/rhythm-templates.md');
        mkdirSync(dirname(target), { recursive: true });
        writeFileSync(target, lines.join('\n'), 'utf8');
        console.log(`wrote ${target}（demos=${rows.length}）`);
        return;
    }
    process.stdout.write(JSON.stringify(result, null, 2));
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
    main();
}
