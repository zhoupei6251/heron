#!/usr/bin/env node
// 风格令牌编译：语义槽 + 基础 tokens.css → 单文件 tokens.css。
//
// 为什么编译期合成而不是 @import：ProfileRegistry.load() 只认 profile 目录下的
// 四个文件，@import 会把令牌分散到目录外，校验与指纹都覆盖不到。
//
// 为什么永不输出 --accent：它由 HyperFrames 从 composition 的 color 变量注入，
// 手写同名变量会与之冲突（tokens.css 第 3-4 行注释）。

import { readFileSync, writeFileSync, mkdirSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = resolve(dirname(fileURLToPath(import.meta.url)), '../..');
const STYLE_DIR = resolve(ROOT, 'data/profiles/_shared/styles');
const DEFAULT_BASE = resolve(ROOT, 'data/profiles/data-board/tokens.css');

const FORBIDDEN = /^\s*--accent\s*:/m;

function escapeRegExp(text) {
    return text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
}

/**
 * 纯函数：把一套风格的语义槽合进基础令牌表。
 * 已存在的槽原位替换，缺失的槽补在 :root 末尾；全程不产生 --accent。
 *
 * @param {string} baseCss 基础 tokens.css 全文
 * @param {{slots: Record<string,string>, typography?: {fontBody?: string, fontNum?: string}}} style
 * @returns {string} 合成后的 tokens.css
 */
export function composeTokens(baseCss, style) {
    if (!style || typeof style !== 'object' || !style.slots || typeof style.slots !== 'object') {
        throw new Error('style.slots 缺失，无法合成');
    }
    let css = baseCss;
    const appended = [];
    for (const [key, value] of Object.entries(style.slots)) {
        if (key.replace(/^--/, '') === 'accent') {
            throw new Error('--accent 由 HyperFrames 注入，编译器不得输出');
        }
        const name = key.startsWith('--') ? key : `--${key}`;
        const pattern = new RegExp(`(${escapeRegExp(name)}\\s*:\\s*)[^;]+;`);
        if (pattern.test(css)) {
            css = css.replace(pattern, `$1${value};`);
        } else {
            appended.push(`${name}: ${value};`);
        }
    }
    if (appended.length > 0) {
        css = css.replace(/\n}\s*$/, `\n${appended.map(line => `  ${line}`).join('\n')}\n}`);
    }
    const typography = style.typography || {};
    if (typography.fontBody) {
        css = css.replace(/(--font-body\s*:\s*)[^;]+;/, `$1"${typography.fontBody}", sans-serif;`);
    }
    if (typography.fontNum) {
        css = css.replace(/(--font-num\s*:\s*)[^;]+;/, `$1"${typography.fontNum}", sans-serif;`);
    }
    if (FORBIDDEN.test(css)) {
        throw new Error('合成结果包含 --accent 定义，已中止');
    }
    return css;
}

/** 读一套风格定义。 */
export function loadStyle(styleId) {
    const path = resolve(STYLE_DIR, `${styleId}.json`);
    return { path, style: JSON.parse(readFileSync(path, 'utf8')) };
}

function main() {
    const args = process.argv.slice(2);
    const styleId = args.find(arg => !arg.startsWith('-'));
    if (!styleId) {
        console.error('用法：node data/tools/compose-tokens.mjs <styleId> [--base=<tokens.css>] [--out=<path>] [--write]');
        process.exit(2);
    }
    const option = name => {
        const hit = args.find(arg => arg.startsWith(`--${name}=`));
        return hit ? hit.slice(name.length + 3) : null;
    };
    const { style } = loadStyle(styleId);
    const basePath = option('base') ? resolve(ROOT, option('base')) : DEFAULT_BASE;
    const css = composeTokens(readFileSync(basePath, 'utf8'), style);
    const out = option('out');
    if (args.includes('--write') && out) {
        const target = resolve(ROOT, out);
        mkdirSync(dirname(target), { recursive: true });
        writeFileSync(target, css, 'utf8');
        console.log(`wrote ${out} (${css.length} bytes, style=${styleId})`);
        return;
    }
    process.stdout.write(css);
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
    main();
}
