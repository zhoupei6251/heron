#!/usr/bin/env node
// OCR 回读：把成片里真的出现在屏幕上的数字，和数据集里的数字对一遍。
//
// 只回读画面文字，不重新跑模型、不判创意好坏。孤儿数字写 WARN 不拦出片——
// 对齐 11-30 的教训：回读误报率还没统计出来之前，不上硬闸。
//
// 引擎未定（tesseract / PaddleOCR / Windows OCR 各有取舍），所以这里只定接口：
// 外部命令读 PNG 路径、输出 JSON 数组到 stdout。没配就降级成 skipped，不炸。

import { execFileSync } from 'node:child_process';
import { readFileSync, writeFileSync, mkdirSync, readdirSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = resolve(dirname(fileURLToPath(import.meta.url)), '../..');

/** 数值 token：整数、小数、百分数、千分位、年月日；纯序号（1. 2. 3.）不算。 */
const NUMBER = /(?<![\d.])(?:\d{4}[-/年]\d{1,2}(?:[-/月]\d{1,2}日?)?|\d{1,3}(?:,\d{3})+(?:\.\d+)?|\d+(?:\.\d+)?%?)(?![\d.])/g;

/**
 * 从一帧 OCR 文本里抽数值 token。
 * 去掉页码/序号这类纯标号：行首单独的 1. 2. 3. 不参与比对。
 *
 * @param {string[]} lines OCR 识别出的文本行
 * @returns {string[]} 去重后的数值 token
 */
export function extractNumbers(lines) {
    const found = new Set();
    for (const raw of lines || []) {
        const line = String(raw).trim();
        if (!line) {
            continue;
        }
        // 纯序号行（"1." "2、" "03"）跳过：它不是画面数据，是列表标号。
        if (/^\d{1,2}[.、)]?$/.test(line)) {
            continue;
        }
        for (const hit of line.match(NUMBER) || []) {
            // 保留原样（含千分位逗号）：人要能直接读；比对前由 normalize 去分隔符。
            found.add(hit);
        }
    }
    return [...found];
}

/** 把各种写法归一成可比对的数字串：百分号保留，其余去掉单位与分隔符。 */
function normalize(token) {
    return String(token).replace(/[,，\s]/g, '').replace(/年|月|日/g, '-').replace(/-$/, '');
}

/**
 * 纯函数：比对回读数字与数据集数字。
 *
 * @param {{frames: Array<{timeMs: number, text: string[]}>, dataset: unknown}} input
 * @returns {{frames: number, onScreen: string[], matched: string[], orphanNumbers: string[], missing: string[], engine: string}}
 */
export function readback(input) {
    const dataset = input.dataset;
    if (dataset == null) {
        // 没有数据集就没有比对基准：返回降级结果而不是抛错，调用方按 skipped 处理。
        return { frames: (input.frames || []).length, onScreen: [], matched: [], orphanNumbers: [], missing: [], engine: input.engine || 'none', skipped: 'dataset-missing' };
    }
    const known = new Set();
    const walk = value => {
        if (value == null) {
            return;
        }
        if (typeof value === 'number') {
            known.add(normalize(String(value)));
            return;
        }
        if (typeof value === 'string') {
            for (const hit of extractNumbers([value])) {
                known.add(normalize(hit));
            }
            return;
        }
        if (Array.isArray(value)) {
            value.forEach(walk);
            return;
        }
        if (typeof value === 'object') {
            Object.values(value).forEach(walk);
        }
    };
    walk(dataset);
    const onScreen = new Set();
    for (const frame of input.frames || []) {
        extractNumbers(frame.text).forEach(token => onScreen.add(token));
    }
    const matched = [];
    const orphanNumbers = [];
    for (const token of onScreen) {
        if (known.has(normalize(token))) {
            matched.push(token);
        } else {
            orphanNumbers.push(token);
        }
    }
    const seen = new Set([...onScreen].map(normalize));
    const missing = [...known].filter(token => token && !seen.has(token));
    return {
        frames: (input.frames || []).length,
        onScreen: [...onScreen],
        matched,
        orphanNumbers,
        missing,
        engine: input.engine || 'none'
    };
}

/** 抽帧：ffmpeg 每 2 秒一帧，跳过片头 0.5 秒。返回 PNG 路径列表。 */
export function extractFrames(video, outDir) {
    mkdirSync(outDir, { recursive: true });
    execFileSync('ffmpeg', ['-hide_banner', '-loglevel', 'error', '-i', video,
        '-vf', 'fps=1/2,select=gte(t\\,0.5)', '-vsync', 'vfr', resolve(outDir, 'frame-%03d.png')], { stdio: 'inherit' });
    return readdirSync(outDir).filter(name => name.startsWith('frame-') && name.endsWith('.png')).sort()
        .map(name => resolve(outDir, name));
}

/** 调外部 OCR 命令：约定读 PNG 路径、stdout 输出 JSON 字符串数组。未配置返回 null。 */
export function ocrReader() {
    const command = process.env.HERON_OCR_CMD;
    if (!command) {
        return null;
    }
    return pngPath => {
        const out = execFileSync(command, [pngPath], { encoding: 'utf8' });
        const parsed = JSON.parse(out);
        if (!Array.isArray(parsed)) {
            throw new Error(`OCR 输出不是字符串数组：${command}`);
        }
        return parsed.map(String);
    };
}

function main() {
    const args = process.argv.slice(2);
    const video = args.find(arg => !arg.startsWith('-'));
    if (!video) {
        console.error('用法：node data/tools/ocr-readback.mjs <video.mp4> --dataset=<json> [--out=readback.json]');
        console.error('      未设置 HERON_OCR_CMD 时只抽帧、不做识别，输出 engine=none。');
        process.exit(2);
    }
    const option = name => {
        const hit = args.find(arg => arg.startsWith(`--${name}=`));
        return hit ? hit.slice(name.length + 3) : null;
    };
    const read = ocrReader();
    const frameDir = resolve(ROOT, 'tmp-ocr-frames');
    const frames = extractFrames(resolve(video), frameDir).map((path, index) => ({
        timeMs: 500 + index * 2000,
        text: read ? read(path) : []
    }));
    const datasetPath = option('dataset');
    const dataset = datasetPath ? JSON.parse(readFileSync(resolve(datasetPath), 'utf8')) : null;
    const result = readback({ frames, dataset, engine: read ? 'external' : 'none' });
    const json = JSON.stringify(result, null, 2);
    const out = option('out');
    if (out) {
        const target = resolve(ROOT, out);
        mkdirSync(dirname(target), { recursive: true });
        writeFileSync(target, json, 'utf8');
        console.log(`wrote ${out}（frames=${result.frames} orphans=${result.orphanNumbers.length}）`);
        return;
    }
    process.stdout.write(json);
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
    main();
}
