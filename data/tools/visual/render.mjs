#!/usr/bin/env node
/**
 * Heron 共享程序化绘图渲染器（P3a）。
 *
 * 输入：`--spec <spec.json> --out <dir>`，spec 字段与 Java 侧 VisualSpec JSON 一致。
 * 输出：`image.png`、`source.svg`、`manifest.json`。
 *
 * 渲染链路：Node 用仓库字体 NotoSansSC 计算文字宽度与换行 -> 生成单一 SVG 源 ->
 * 无头浏览器（puppeteer-core + 本机 Chrome/Edge）载入同源 HTML + 字体 -> 校验文字是否
 * 越出元素框/画布 -> 截图为 PNG。同 spec + seed 的输出确定（不含时间、随机数）。
 */
import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
import http from 'node:http';
import * as fontkit from 'fontkit';
import puppeteer from 'puppeteer-core';

const HERE = dirname(fileURLToPath(import.meta.url));
const FONT_PATH = resolve(HERE, '../../fonts/NotoSansSC-Regular.otf');
const THEMES_DIR = resolve(HERE, 'themes');
const RENDERER_VERSION = 'visual-renderer/1';
const FONT_FAMILY = 'NotoSansSC';
const FONT_URL_TOKEN = '__HERON_FONT_URL__';

const DIMENSIONS = {
  '16:9': [1920, 1080],
  '4:3': [1440, 1080],
  '1:1': [1080, 1080],
  '9:16': [1080, 1920],
};
const KINDS = ['chart', 'comparison', 'process', 'timeline', 'diagram', 'knowledge_card', 'concept_illustration'];
const THEME_IDS = ['plain-sketch', 'flat-editorial', 'editorial-ink', 'warm-watercolor', 'isometric-diagram'];
const STRUCTURED_KINDS = new Set(['chart', 'comparison', 'process', 'timeline', 'diagram', 'knowledge_card']);

if (!existsSync(FONT_PATH)) {
  throw new Error(`中文字体缺失：${FONT_PATH}`);
}
const FONT_DATA = readFileSync(FONT_PATH);
const FONT = fontkit.create(FONT_DATA);
const WIDTH_CACHE = new Map();

function fmt(value) {
  if (!Number.isFinite(value)) return '0';
  const rounded = Math.round(value * 100) / 100;
  return String(Object.is(rounded, -0) ? 0 : rounded);
}

function esc(value) {
  return String(value ?? '')
    .replaceAll('&', '&amp;')
    .replaceAll('<', '&lt;')
    .replaceAll('>', '&gt;')
    .replaceAll('"', '&quot;')
    .replaceAll("'", '&apos;');
}

function isWideChar(ch) {
  if (!ch) return false;
  const cp = ch.codePointAt(0);
  return (
    (cp >= 0x2e80 && cp <= 0x9fff) ||
    (cp >= 0xf900 && cp <= 0xfaff) ||
    (cp >= 0xff00 && cp <= 0xffef) ||
    cp >= 0x1f300
  );
}

function measureWidth(text, size, weight = 400) {
  const raw = String(text ?? '');
  if (!raw) return 0;
  const key = `${weight}|${size}|${raw}`;
  const cached = WIDTH_CACHE.get(key);
  if (cached !== undefined) return cached;
  let advance = 0;
  try {
    const run = FONT.layout(raw);
    for (const glyph of run.glyphs) advance += glyph.advanceWidth || 0;
  } catch {
    for (const ch of raw) advance += isWideChar(ch) ? FONT.unitsPerEm : FONT.unitsPerEm * 0.56;
  }
  let width = (advance / FONT.unitsPerEm) * size;
  // 仓库只有 Regular 字体文件，粗体由浏览器合成，字宽约 +1.3%，这里留 3% 余量。
  if (weight >= 600) width *= 1.03;
  WIDTH_CACHE.set(key, width);
  return width;
}

function tokenize(text) {
  const tokens = [];
  let buffer = '';
  const flush = () => {
    if (buffer) {
      tokens.push(buffer);
      buffer = '';
    }
  };
  for (const ch of String(text ?? '')) {
    if (ch === '\n') {
      flush();
      tokens.push('\n');
    } else if (/\s/.test(ch)) {
      flush();
      tokens.push(' ');
    } else if (isWideChar(ch)) {
      flush();
      tokens.push(ch);
    } else {
      buffer += ch;
    }
  }
  flush();
  return tokens;
}

function wrapLineText(text, maxWidth, size, weight) {
  const limit = Math.max(size * 0.5, maxWidth);
  const lines = [];
  let line = '';
  const pushLine = () => {
    lines.push(line.replace(/\s+$/u, '').replace(/^\s+/u, ''));
    line = '';
  };
  for (const token of tokenize(text)) {
    if (token === '\n') {
      pushLine();
      continue;
    }
    if (token === ' ') {
      if (line && !line.endsWith(' ')) line += ' ';
      continue;
    }
    if (measureWidth(line + token, size, weight) <= limit) {
      line += token;
      continue;
    }
    if (line.trim()) pushLine();
    if (measureWidth(token, size, weight) > limit) {
      for (const ch of token) {
        if (line && measureWidth(line + ch, size, weight) > limit) {
          pushLine();
          line = ch;
        } else {
          line += ch;
        }
      }
    } else {
      line = token;
    }
  }
  pushLine();
  if (lines.length === 0) lines.push('');
  return lines;
}

/**
 * 生成一个随 y 定位的文字块（<text> + <tspan>），并把预期元素框写入 data-box，
 * 供无头浏览器用 getBBox() 复查是否真的放得下。
 */
function makeText(text, opts) {
  const raw = String(text ?? '');
  const width = Math.max(1, opts.width);
  const size = opts.size;
  const weight = opts.weight ?? 400;
  const lineHeight = opts.lineHeight ?? 1.42;
  const align = opts.align ?? 'left';
  const lines = raw ? wrapLineText(raw, width * 0.94, size, weight) : [''];
  const lh = size * lineHeight;
  const height = 1.44 * size + Math.max(0, lines.length - 1) * lh + 0.04 * size;
  const svgAt = (y, xOverride) => {
    const x = xOverride ?? opts.x;
    let anchorX = x;
    let anchor = 'start';
    if (align === 'center') {
      anchorX = x + width / 2;
      anchor = 'middle';
    } else if (align === 'right') {
      anchorX = x + width;
      anchor = 'end';
    }
    const baseline = y + 1.16 * size;
    const spans = lines
      .map((line, index) => {
        if (index === 0) {
          return `<tspan x="${fmt(anchorX)}" y="${fmt(baseline)}">${esc(line)}</tspan>`;
        }
        return `<tspan x="${fmt(anchorX)}" dy="${fmt(lh)}">${esc(line)}</tspan>`;
      })
      .join('');
    const opacityAttr =
      opts.opacity != null && opts.opacity < 1 ? ` fill-opacity="${fmt(opts.opacity)}"` : '';
    return (
      `<text data-box="${fmt(x)},${fmt(y)},${fmt(width)},${fmt(height)}" x="${fmt(anchorX)}" y="${fmt(baseline)}" ` +
      `font-family="${FONT_FAMILY}" font-size="${fmt(size)}" font-weight="${weight}" ` +
      `fill="${esc(opts.color ?? '#000000')}" text-anchor="${anchor}"${opacityAttr}>${spans}</text>`
    );
  };
  return {
    lines,
    height,
    lh,
    size,
    width,
    widthUsed: Math.max(0, ...lines.map((line) => measureWidth(line, size, weight))),
    svg: svgAt,
  };
}

function displayValue(datum) {
  const value = String(datum.value ?? '').trim();
  const unit = String(datum.unit ?? '').trim();
  if (!value && !unit) return '';
  if (!unit) return value;
  if (!value) return unit;
  if (unit.startsWith('%') || unit.startsWith('‰') || isWideChar(unit[0])) return `${value}${unit}`;
  return `${value} ${unit}`;
}

function parseNumberText(value) {
  if (value == null) return null;
  let s = String(value).trim();
  if (!s) return null;
  if (s.endsWith('%')) s = s.slice(0, -1);
  s = s.replaceAll(',', '').trim();
  if (!s) return null;
  const num = Number(s);
  return Number.isFinite(num) ? num : null;
}

function mulberry32(seed) {
  let a = Number(seed) >>> 0;
  return function next() {
    a = (a + 0x6d2b79f5) | 0;
    let t = Math.imul(a ^ (a >>> 15), 1 | a);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

function arcPath(cx, cy, radius, startRad, endRad) {
  const x1 = cx + radius * Math.cos(startRad);
  const y1 = cy + radius * Math.sin(startRad);
  const x2 = cx + radius * Math.cos(endRad);
  const y2 = cy + radius * Math.sin(endRad);
  const large = Math.abs(endRad - startRad) > Math.PI ? 1 : 0;
  const sweep = endRad >= startRad ? 1 : 0;
  return `M ${fmt(x1)} ${fmt(y1)} A ${fmt(radius)} ${fmt(radius)} 0 ${large} ${sweep} ${fmt(x2)} ${fmt(y2)}`;
}

function createContext(spec, theme, W, H) {
  const shortSide = Math.min(W, H);
  const scale = shortSide / 1080;
  const margin = Math.round(shortSide * (theme.layout.margin ?? 0.065));
  const fit = {
    overflow: false,
    clipped: false,
    issues: [],
    mark(message) {
      this.overflow = true;
      this.clipped = true;
      if (this.issues.length < 24) this.issues.push(String(message));
    },
    addIssue(message) {
      if (this.issues.length < 24) this.issues.push(String(message));
    },
  };
  const parts = [];
  return {
    spec,
    theme,
    W,
    H,
    shortSide,
    scale,
    margin,
    contentW: W - margin * 2,
    fit,
    parts,
    headerBottom: margin,
    add(svg) {
      if (svg) parts.push(svg);
    },
    bodySize: Math.max(12, Math.round(26 * scale * (theme.layout.bodyScale ?? 1))),
    smallSize: Math.max(10, Math.round(19 * scale)),
    valueSize: Math.max(14, Math.round(38 * scale * (theme.layout.valueScale ?? 1))),
  };
}

function drawBackground(ctx) {
  const { W, H, theme, scale } = ctx;
  const c = theme.colors;
  const gridOp = theme.shape.gridOpacity ?? 0.4;
  ctx.add(`<rect x="0" y="0" width="${W}" height="${H}" fill="${esc(c.background)}"/>`);
  const pattern = theme.decor.pattern;
  if (pattern === 'hatch') {
    ctx.add(
      `<defs><pattern id="factoryHatch" width="18" height="18" patternUnits="userSpaceOnUse" patternTransform="rotate(35)">` +
        `<line x1="0" y1="0" x2="0" y2="18" stroke="${esc(c.grid)}" stroke-width="2" opacity="${fmt(gridOp)}"/></pattern></defs>`
    );
    ctx.add(`<rect x="0" y="0" width="${fmt(W * 0.24)}" height="${fmt(H * 0.16)}" fill="url(#factoryHatch)" opacity="0.55"/>`);
    ctx.add(
      `<rect x="${fmt(W * 0.86)}" y="${fmt(H * 0.88)}" width="${fmt(W * 0.14)}" height="${fmt(H * 0.12)}" fill="url(#factoryHatch)" opacity="0.45"/>`
    );
    ctx.add(
      `<rect x="${fmt(W * 0.022)}" y="${fmt(H * 0.028)}" width="${fmt(W * 0.956)}" height="${fmt(H * 0.944)}" ` +
        `fill="none" stroke="${esc(c.grid)}" stroke-width="2" stroke-dasharray="12 9" opacity="0.65"/>`
    );
  } else if (pattern === 'blocks') {
    ctx.add(`<rect x="0" y="0" width="${W}" height="${fmt(H * 0.018)}" fill="${esc(c.accent)}"/>`);
    ctx.add(`<rect x="${fmt(W * 0.76)}" y="0" width="${fmt(W * 0.24)}" height="${fmt(H * 0.3)}" fill="${esc(c.backgroundAlt)}"/>`);
    ctx.add(
      `<rect x="${fmt(W * 0.855)}" y="${fmt(H * 0.055)}" width="${fmt(W * 0.055)}" height="${fmt(W * 0.055)}" fill="${esc(c.accent2)}" opacity="0.85"/>`
    );
    ctx.add(`<rect x="${fmt(W * 0.05)}" y="${fmt(H * 0.92)}" width="${fmt(W * 0.2)}" height="${fmt(H * 0.012)}" fill="${esc(c.accent)}" opacity="0.55"/>`);
  } else if (pattern === 'lines') {
    const step = Math.max(64, Math.round(84 * scale));
    ctx.add(`<g opacity="${fmt(gridOp)}">`);
    for (let yy = step; yy < H; yy += step) {
      ctx.add(`<line x1="0" y1="${yy}" x2="${W}" y2="${yy}" stroke="${esc(c.grid)}" stroke-width="1"/>`);
    }
    ctx.add('</g>');
    ctx.add(`<rect x="0" y="0" width="${fmt(W * 0.022)}" height="${H}" fill="${esc(c.backgroundAlt)}"/>`);
    ctx.add(`<rect x="${fmt(W * 0.022 - 2)}" y="0" width="4" height="${H}" fill="${esc(c.accent)}" opacity="0.85"/>`);
    ctx.add(
      `<rect x="${fmt(W * 0.9)}" y="${fmt(H * 0.055)}" width="${fmt(W * 0.045)}" height="${fmt(W * 0.045)}" ` +
        `fill="none" stroke="${esc(c.accent2)}" stroke-width="${fmt(3 * scale)}"/>`
    );
  } else if (pattern === 'wash') {
    ctx.add(`<ellipse cx="${fmt(W * 0.14)}" cy="${fmt(H * 0.18)}" rx="${fmt(W * 0.22)}" ry="${fmt(H * 0.24)}" fill="${esc(c.accent2)}" opacity="0.15"/>`);
    ctx.add(`<ellipse cx="${fmt(W * 0.86)}" cy="${fmt(H * 0.24)}" rx="${fmt(W * 0.2)}" ry="${fmt(H * 0.22)}" fill="${esc(c.accent)}" opacity="0.13"/>`);
    ctx.add(`<ellipse cx="${fmt(W * 0.82)}" cy="${fmt(H * 0.86)}" rx="${fmt(W * 0.26)}" ry="${fmt(H * 0.2)}" fill="${esc(c.accent3)}" opacity="0.16"/>`);
    ctx.add(`<ellipse cx="${fmt(W * 0.12)}" cy="${fmt(H * 0.88)}" rx="${fmt(W * 0.22)}" ry="${fmt(H * 0.16)}" fill="${esc(c.accent2)}" opacity="0.11"/>`);
    ctx.add(`<circle cx="${fmt(W * 0.9)}" cy="${fmt(H * 0.08)}" r="${fmt(18 * scale)}" fill="${esc(c.accent)}" opacity="0.55"/>`);
    ctx.add(`<circle cx="${fmt(W * 0.94)}" cy="${fmt(H * 0.11)}" r="${fmt(9 * scale)}" fill="${esc(c.accent2)}" opacity="0.65"/>`);
  } else {
    const step = Math.max(56, Math.round(72 * scale));
    ctx.add(`<g opacity="${fmt(gridOp)}">`);
    for (let xx = step; xx < W; xx += step) {
      ctx.add(`<line x1="${xx}" y1="0" x2="${xx}" y2="${H}" stroke="${esc(c.grid)}" stroke-width="1"/>`);
    }
    for (let yy = step; yy < H; yy += step) {
      ctx.add(`<line x1="0" y1="${yy}" x2="${W}" y2="${yy}" stroke="${esc(c.grid)}" stroke-width="1"/>`);
    }
    ctx.add('</g>');
    ctx.add(
      `<polygon points="${fmt(W * 0.84)},0 ${W},0 ${W},${fmt(H * 0.14)} ${fmt(W * 0.92)},${fmt(H * 0.2)}" fill="${esc(c.backgroundAlt)}" opacity="0.9"/>`
    );
    ctx.add(
      `<polygon points="${fmt(W * 0.86)},0 ${W},0 ${W},${fmt(H * 0.105)} ${fmt(W * 0.93)},${fmt(H * 0.15)}" ` +
        `fill="${esc(c.panelAlt)}" stroke="${esc(c.grid)}" stroke-width="1.5"/>`
    );
    ctx.add(
      `<polygon points="0,${fmt(H * 0.86)} ${fmt(W * 0.14)},${fmt(H * 0.9)} ${fmt(W * 0.08)},${fmt(H)} 0,${H}" fill="${esc(c.backgroundAlt)}" opacity="0.9"/>`
    );
    ctx.add(
      `<polygon points="${fmt(30 * scale)},${fmt(H * 0.9)} ${fmt(W * 0.1)},${fmt(H * 0.925)} ${fmt(W * 0.06)},${fmt(H)} ${fmt(18 * scale)},${H}" ` +
        `fill="${esc(c.panelAlt)}" stroke="${esc(c.grid)}" stroke-width="1.5"/>`
    );
  }
}

function panelSvg(theme, x, y, w, h, opts = {}) {
  if (w <= 0 || h <= 0) return '';
  const c = theme.colors;
  const s = theme.shape;
  const radius = opts.radius != null ? opts.radius : s.radius;
  const fill = opts.fill ?? c.panel;
  const stroke = opts.stroke ?? c.line;
  const borderWidth = opts.borderWidth != null ? opts.borderWidth : s.borderWidth;
  const style = opts.style ?? theme.decor.panelStyle;
  let out = '';
  if (s.shadow && !opts.noShadow) {
    out += `<rect x="${fmt(x + 8)}" y="${fmt(y + 10)}" width="${fmt(w)}" height="${fmt(h)}" rx="${fmt(radius)}" fill="#000000" opacity="0.1"/>`;
  }
  if (style === 'outline') {
    out +=
      `<rect x="${fmt(x)}" y="${fmt(y)}" width="${fmt(w)}" height="${fmt(h)}" rx="${fmt(radius)}" ` +
      `fill="${esc(fill)}" fill-opacity="${fmt(opts.opacity ?? 0.94)}" stroke="${esc(stroke)}" stroke-width="${fmt(borderWidth)}"/>`;
    if (s.sketchy && opts.double !== false) {
      out +=
        `<rect x="${fmt(x + 4)}" y="${fmt(y + 4)}" width="${fmt(Math.max(0, w - 8))}" height="${fmt(Math.max(0, h - 8))}" ` +
        `rx="${fmt(Math.max(0, radius - 2))}" fill="none" stroke="${esc(stroke)}" stroke-width="1" opacity="0.25"/>`;
    }
  } else if (style === 'soft') {
    const opacity = opts.opacity ?? s.panelOpacity ?? 0.88;
    const strokeAttr = opts.stroke ? ` stroke="${esc(stroke)}" stroke-width="${fmt(borderWidth)}"` : '';
    out +=
      `<rect x="${fmt(x)}" y="${fmt(y)}" width="${fmt(w)}" height="${fmt(h)}" rx="${fmt(radius)}" ` +
      `fill="${esc(fill)}" fill-opacity="${fmt(opacity)}"${strokeAttr}/>`;
  } else if (style === 'slab') {
    out +=
      `<rect x="${fmt(x)}" y="${fmt(y)}" width="${fmt(w)}" height="${fmt(h)}" rx="${fmt(radius)}" ` +
      `fill="${esc(fill)}" stroke="${esc(stroke)}" stroke-width="${fmt(borderWidth)}"/>`;
    const stripH = Math.min(8 * Math.max(1, w / 300), h * 0.08);
    out += `<rect x="${fmt(x)}" y="${fmt(y)}" width="${fmt(w)}" height="${fmt(stripH)}" fill="${esc(opts.accent ?? c.accent)}" opacity="0.9"/>`;
  } else {
    out += `<rect x="${fmt(x)}" y="${fmt(y)}" width="${fmt(w)}" height="${fmt(h)}" rx="${fmt(radius)}" fill="${esc(fill)}"/>`;
  }
  return out;
}

function drawHeader(ctx) {
  const { spec, theme, margin, contentW, scale, H } = ctx;
  const c = theme.colors;
  let y = Math.round(margin * 0.92);
  const accentWidth = Math.min(180 * scale, contentW * 0.16);
  const accentShape = theme.decor.accentShape;
  if (accentShape === 'band') {
    ctx.add(`<rect x="${fmt(margin)}" y="${fmt(y)}" width="${fmt(accentWidth)}" height="${fmt(10 * scale)}" fill="${esc(c.accent)}"/>`);
    y += Math.round(24 * scale);
  } else if (accentShape === 'rule') {
    ctx.add(
      `<line x1="${fmt(margin)}" y1="${fmt(y + 2 * scale)}" x2="${fmt(margin + contentW)}" y2="${fmt(y + 2 * scale)}" ` +
        `stroke="${esc(c.accent)}" stroke-width="${fmt(3 * scale)}"/>`
    );
    y += Math.round(22 * scale);
  } else if (accentShape === 'blobs') {
    ctx.add(`<circle cx="${fmt(margin + 12 * scale)}" cy="${fmt(y + 12 * scale)}" r="${fmt(11 * scale)}" fill="${esc(c.accent)}" opacity="0.85"/>`);
    ctx.add(`<circle cx="${fmt(margin + 38 * scale)}" cy="${fmt(y + 12 * scale)}" r="${fmt(7 * scale)}" fill="${esc(c.accent2)}" opacity="0.75"/>`);
    y += Math.round(30 * scale);
  } else if (accentShape === 'slab') {
    const s = 12 * scale;
    ctx.add(
      `<polygon points="${fmt(margin)},${fmt(y + s)} ${fmt(margin + s)},${fmt(y)} ${fmt(margin + 2 * s + accentWidth * 0.5)},${fmt(y)} ${fmt(margin + accentWidth * 0.5 + s)},${fmt(y + s)}" fill="${esc(c.accent)}"/>`
    );
    y += Math.round(26 * scale);
  } else {
    ctx.add(
      `<path d="M ${fmt(margin)} ${fmt(y + 8 * scale)} q ${fmt(accentWidth * 0.25)} ${fmt(-5 * scale)} ${fmt(accentWidth * 0.5)} 0 t ${fmt(accentWidth * 0.5)} 0" ` +
        `fill="none" stroke="${esc(c.accent)}" stroke-width="${fmt(4 * scale)}" stroke-linecap="round"/>`
    );
    y += Math.round(24 * scale);
  }
  const titleSize = Math.round(62 * scale * (theme.layout.titleScale ?? 1));
  const title = makeText(spec.title, {
    x: margin,
    width: contentW,
    size: titleSize,
    weight: theme.font.titleWeight,
    color: c.ink,
    lineHeight: theme.layout.titleLineHeight ?? 1.3,
  });
  ctx.add(title.svg(y));
  y += title.height;
  if (spec.subtitle && spec.subtitle.trim()) {
    y += Math.round(6 * scale);
    const subSize = Math.round(28 * scale * (theme.layout.subtitleScale ?? 1));
    const subtitle = makeText(spec.subtitle, {
      x: margin,
      width: contentW * 0.94,
      size: subSize,
      weight: theme.font.bodyWeight,
      color: c.muted,
      lineHeight: 1.42,
    });
    ctx.add(subtitle.svg(y));
    y += subtitle.height;
  }
  y += Math.round(28 * scale);
  if (y > H - margin - 80 * scale) {
    ctx.fit.mark('标题区高度过大，内容区不足');
  }
  return y;
}

function chartTemplate(ctx) {
  const { spec, theme, W, H, margin, contentW, scale, fit } = ctx;
  const c = theme.colors;
  const data = spec.data;
  const n = data.length;
  const areaX = margin;
  const areaY = ctx.headerBottom;
  const areaW = contentW;
  const areaH = Math.max(H - margin - areaY, 200 * scale);
  ctx.add(panelSvg(theme, areaX, areaY, areaW, areaH));
  const pad = Math.round(34 * scale);
  const ix = areaX + pad;
  const iy = areaY + pad;
  const iw = Math.max(1, areaW - pad * 2);
  const ih = Math.max(1, areaH - pad * 2);
  const parsed = data.map((d) => parseNumberText(d.value));
  const anyNumeric = parsed.some((v) => v !== null);
  const values = parsed.map((v, i) => (anyNumeric ? (v ?? 0) : n - i));
  const maxAbs = Math.max(1, ...values.map((v) => Math.abs(v)));
  const horizontal = n > 8 || (W < H && n > 4);
  const bodySize = ctx.bodySize;
  const accents = [c.accent, c.accent2, c.accent3];

  if (!horizontal) {
    const slotW = iw / n;
    const labelBlocks = data.map((d, i) =>
      makeText(d.label, {
        x: ix + i * slotW,
        width: slotW * 0.94,
        size: bodySize,
        weight: theme.font.bodyWeight,
        color: c.ink,
        align: 'center',
        lineHeight: 1.36,
      })
    );
    const valueSize = Math.max(14, Math.round(34 * scale * (theme.layout.valueScale ?? 1)));
    const valueBlocks = data.map((d, i) => {
      const text = displayValue(d);
      if (!text) return null;
      return makeText(text, {
        x: ix + i * slotW,
        width: slotW * 0.94,
        size: valueSize,
        weight: theme.font.valueWeight,
        color: c.ink,
        align: 'center',
        lineHeight: 1.22,
      });
    });
    const labelMaxH = Math.max(0, ...labelBlocks.map((b) => b.height));
    const topRowH = Math.max(1.46 * valueSize, ...valueBlocks.filter(Boolean).map((b) => b.height));
    const gapAxis = Math.round(14 * scale);
    const plotTop = iy + topRowH + gapAxis;
    const plotBottom = iy + ih - labelMaxH - gapAxis;
    const plotH = plotBottom - plotTop;
    if (plotH < 20 * scale) fit.mark('chart 绘图区高度不足');
    for (let k = 0; k <= 4; k++) {
      const gy = plotTop + (Math.max(plotH, 1) * k) / 4;
      ctx.add(`<line x1="${fmt(ix)}" y1="${fmt(gy)}" x2="${fmt(ix + iw)}" y2="${fmt(gy)}" stroke="${esc(c.grid)}" stroke-width="1" opacity="0.75"/>`);
    }
    ctx.add(`<line x1="${fmt(ix)}" y1="${fmt(plotBottom)}" x2="${fmt(ix + iw)}" y2="${fmt(plotBottom)}" stroke="${esc(c.line)}" stroke-width="${fmt(2 * scale)}"/>`);
    const barMaxW = Math.min(112 * scale, slotW * 0.62);
    data.forEach((d, i) => {
      const value = Math.abs(values[i]);
      const ratio = Math.min(1, value / maxAbs);
      const barH = value === 0 ? 0 : Math.max(plotH * ratio, 4 * scale);
      const barW = barMaxW;
      const barX = ix + i * slotW + (slotW - barW) / 2;
      const barY = plotBottom - barH;
      const accent = accents[i % accents.length];
      if (theme.decor.barStyle === 'outline') {
        ctx.add(
          `<rect x="${fmt(barX)}" y="${fmt(barY)}" width="${fmt(barW)}" height="${fmt(Math.max(barH, 0.5))}" rx="${fmt(theme.shape.radius)}" ` +
            `fill="${esc(c.panelAlt)}" stroke="${esc(accent)}" stroke-width="${fmt(theme.shape.lineWidth)}"/>`
        );
        if (barH > 16 * scale) {
          for (let k = 1; k <= 3; k++) {
            const ly = barY + (barH * k) / 4;
            ctx.add(
              `<line x1="${fmt(barX + 5 * scale)}" y1="${fmt(ly)}" x2="${fmt(barX + barW - 5 * scale)}" y2="${fmt(ly)}" ` +
                `stroke="${esc(accent)}" stroke-width="${fmt(1.5 * scale)}" opacity="0.45"/>`
            );
          }
        }
      } else if (theme.decor.barStyle === 'soft') {
        ctx.add(
          `<rect x="${fmt(barX)}" y="${fmt(barY)}" width="${fmt(barW)}" height="${fmt(Math.max(barH, 0.5))}" rx="${fmt(theme.shape.radius)}" fill="${esc(accent)}" opacity="0.78"/>`
        );
        if (barH > 10 * scale) {
          ctx.add(
            `<rect x="${fmt(barX + barW * 0.18)}" y="${fmt(barY + Math.min(6 * scale, barH * 0.2))}" width="${fmt(barW * 0.18)}" ` +
              `height="${fmt(Math.max(0, barH * 0.5))}" rx="${fmt(theme.shape.radius)}" fill="${esc(c.panel)}" opacity="0.28"/>`
          );
        }
      } else {
        const rx = Math.min(theme.shape.radius, barW * 0.2);
        ctx.add(
          `<rect x="${fmt(barX)}" y="${fmt(barY)}" width="${fmt(barW)}" height="${fmt(Math.max(barH, 0.5))}" rx="${fmt(rx)}" fill="${esc(accent)}"/>`
        );
        ctx.add(
          `<rect x="${fmt(barX)}" y="${fmt(barY)}" width="${fmt(barW)}" height="${fmt(Math.min(6 * scale, Math.max(barH * 0.3, 0.5)))}" rx="${fmt(rx)}" fill="${esc(c.panel)}" opacity="0.2"/>`
        );
      }
      const valueBlock = valueBlocks[i];
      if (valueBlock) {
        let vy = barY - valueBlock.height - 6 * scale;
        if (vy < iy) vy = iy;
        ctx.add(valueBlock.svg(vy));
      }
      ctx.add(labelBlocks[i].svg(plotBottom + gapAxis));
    });
  } else {
    const rowH = ih / n;
    if (rowH < 16 * scale) fit.mark('chart 数据项过多，行高不足');
    const labelSize = Math.max(10, Math.min(bodySize, Math.floor((rowH - 4 * scale) / 1.46)));
    const valueSize = Math.max(10, Math.min(Math.round(26 * scale * (theme.layout.valueScale ?? 1)), Math.floor((rowH - 4 * scale) / 1.46)));
    const labelW = iw * 0.3;
    const valueW = iw * 0.16;
    const colGap = Math.round(14 * scale);
    const trackX = ix + labelW + colGap;
    const valueX = ix + iw - valueW;
    const trackW = Math.max(10, valueX - colGap - trackX);
    data.forEach((d, i) => {
      const rowY = iy + i * rowH;
      const labelBlock = makeText(d.label, {
        x: ix,
        width: labelW * 0.94,
        size: labelSize,
        weight: theme.font.bodyWeight,
        color: c.ink,
        lineHeight: 1.25,
      });
      if (labelBlock.height > rowH) fit.mark(`chart 标签超出：${d.key}`);
      ctx.add(labelBlock.svg(rowY + Math.max(0, (rowH - labelBlock.height) / 2)));
      const val = Math.abs(values[i]);
      const ratio = Math.min(1, val / maxAbs);
      const trackH = Math.max(8 * scale, Math.min(rowH * 0.55, 34 * scale));
      const trackY = rowY + (rowH - trackH) / 2;
      const accent = accents[i % accents.length];
      ctx.add(`<rect x="${fmt(trackX)}" y="${fmt(trackY)}" width="${fmt(trackW)}" height="${fmt(trackH)}" rx="${fmt(Math.min(theme.shape.radius, trackH * 0.35))}" fill="${esc(c.panelAlt)}"/>`);
      const barW = trackW * ratio;
      if (barW > 0.5) {
        if (theme.decor.barStyle === 'outline') {
          ctx.add(
            `<rect x="${fmt(trackX)}" y="${fmt(trackY)}" width="${fmt(barW)}" height="${fmt(trackH)}" rx="${fmt(Math.min(theme.shape.radius, trackH * 0.35))}" ` +
              `fill="${esc(accent)}" fill-opacity="0.3" stroke="${esc(accent)}" stroke-width="${fmt(theme.shape.lineWidth)}"/>`
          );
        } else {
          ctx.add(
            `<rect x="${fmt(trackX)}" y="${fmt(trackY)}" width="${fmt(barW)}" height="${fmt(trackH)}" rx="${fmt(Math.min(theme.shape.radius, trackH * 0.35))}" ` +
              `fill="${esc(accent)}" opacity="${theme.decor.barStyle === 'soft' ? '0.8' : '1'}"/>`
          );
        }
      }
      const text = displayValue(d);
      if (text) {
        const valueBlock = makeText(text, {
          x: valueX,
          width: valueW * 0.94,
          size: valueSize,
          weight: theme.font.valueWeight,
          color: c.ink,
          align: 'right',
          lineHeight: 1.2,
        });
        if (valueBlock.height > rowH) fit.mark(`chart 数值超出：${d.key}`);
        ctx.add(valueBlock.svg(rowY + Math.max(0, (rowH - valueBlock.height) / 2)));
      }
    });
  }
}

function comparisonTemplate(ctx) {
  const { spec, theme, margin, contentW, W, H, scale, fit } = ctx;
  const c = theme.colors;
  const data = spec.data;
  const n = data.length;
  const areaX = margin;
  const areaY = ctx.headerBottom;
  const areaW = contentW;
  const areaH = Math.max(H - margin - areaY, 220 * scale);
  const cols = n <= 3 ? n : n <= 6 ? 2 : 3;
  const rows = Math.ceil(n / cols);
  const gap = cols === 2 && rows === 1 ? Math.round(120 * scale) : Math.round(24 * scale);
  const rowGap = Math.round(24 * scale);
  const cellW = (areaW - (cols - 1) * gap) / cols;
  const cellH = (areaH - (rows - 1) * rowGap) / rows;
  if (cellW < 120 * scale || cellH < 90 * scale) fit.mark('comparison 卡片空间不足');
  const pad = Math.round(22 * scale);
  const labelSize = Math.max(14, Math.round(28 * scale * (theme.layout.bodyScale ?? 1)));
  const valueSize = Math.max(16, Math.round(48 * scale * (theme.layout.valueScale ?? 1)));
  const keySize = Math.max(11, Math.round(18 * scale));
  const innerW = Math.max(1, cellW - pad * 2);
  const smallGap = Math.round(8 * scale);
  const accents = [c.accent, c.accent2, c.accent3];
  const cells = data.map((d, i) => {
    const col = i % cols;
    const row = Math.floor(i / cols);
    const x = areaX + col * (cellW + gap);
    const y = areaY + row * (cellH + rowGap);
    const keyBlock = d.key
      ? makeText(d.key, { x: x + pad, width: innerW, size: keySize, weight: 700, color: c.muted, lineHeight: 1.25 })
      : null;
    const labelBlock = makeText(d.label, {
      x: x + pad,
      width: innerW,
      size: labelSize,
      weight: theme.font.titleWeight,
      color: c.ink,
      lineHeight: 1.3,
    });
    const valueText = displayValue(d);
    const valueBlock = valueText
      ? makeText(valueText, {
          x: x + pad,
          width: innerW,
          size: valueSize,
          weight: theme.font.valueWeight,
          color: accents[i % accents.length],
          lineHeight: 1.18,
        })
      : null;
    const contentH =
      (keyBlock ? keyBlock.height + smallGap : 0) +
      labelBlock.height +
      (valueBlock ? smallGap + valueBlock.height : 0);
    if (contentH > cellH - pad * 2) fit.mark(`comparison 内容超出卡片：${d.key}`);
    return { d, i, x, y, keyBlock, labelBlock, valueBlock, contentH };
  });
  cells.forEach((cell) => {
    ctx.add(panelSvg(theme, cell.x, cell.y, cellW, cellH));
    const accent = accents[cell.i % accents.length];
    ctx.add(
      `<rect x="${fmt(cell.x + pad * 0.4)}" y="${fmt(cell.y + pad * 0.5)}" width="${fmt(4.5 * scale)}" ` +
        `height="${fmt(Math.max(4, cellH - pad))}" rx="${fmt(2 * scale)}" fill="${esc(accent)}"/>`
    );
    let cy = cell.contentH <= cellH - pad * 2 ? cell.y + (cellH - cell.contentH) / 2 : cell.y + pad;
    if (cell.keyBlock) {
      ctx.add(cell.keyBlock.svg(cy));
      cy += cell.keyBlock.height + smallGap;
    }
    ctx.add(cell.labelBlock.svg(cy));
    cy += cell.labelBlock.height;
    if (cell.valueBlock) {
      cy += smallGap;
      ctx.add(cell.valueBlock.svg(cy));
    }
  });
  if (cols === 2 && rows === 1) {
    const cx = areaX + cellW + gap / 2;
    const cy = areaY + areaH / 2;
    const r = Math.min(gap * 0.3, 34 * scale);
    ctx.add(`<circle cx="${fmt(cx)}" cy="${fmt(cy)}" r="${fmt(r)}" fill="${esc(c.accent)}" stroke="${esc(c.panel)}" stroke-width="${fmt(3 * scale)}"/>`);
    const vs = makeText('VS', { x: cx - r, width: r * 2, size: Math.max(12, Math.round(20 * scale)), weight: 700, color: c.onAccent, align: 'center', lineHeight: 1.0 });
    ctx.add(vs.svg(cy - vs.height / 2));
  }
}

function processTemplate(ctx) {
  const { spec, theme, W, H, margin, contentW, scale, fit } = ctx;
  const c = theme.colors;
  const data = spec.data;
  const n = data.length;
  const areaX = margin;
  const areaY = ctx.headerBottom;
  const areaW = contentW;
  const areaH = Math.max(H - margin - areaY, 220 * scale);
  const horizontal = W >= H && n <= 5;
  const accents = [c.accent, c.accent2, c.accent3];
  const labelSize = Math.max(14, Math.round(29 * scale * (theme.layout.bodyScale ?? 1)));
  const detailSize = Math.max(12, Math.round(23 * scale * (theme.layout.bodyScale ?? 1)));
  const numSize = Math.max(12, Math.round(24 * scale));

  if (horizontal) {
    const gap = Math.round(26 * scale);
    const stepW = (areaW - (n - 1) * gap) / n;
    if (stepW < 120 * scale) fit.mark('process 步骤过窄，横向布局放不下');
    const r = Math.min(Math.round(30 * scale), Math.max(14, stepW * 0.16));
    const circleY = areaY + r + 6 * scale;
    ctx.add(
      `<line x1="${fmt(areaX + stepW / 2)}" y1="${fmt(circleY)}" x2="${fmt(areaX + areaW - stepW / 2)}" y2="${fmt(circleY)}" ` +
        `stroke="${esc(c.accent2)}" stroke-width="${fmt(2.5 * scale)}" opacity="0.6"/>`
    );
    data.forEach((d, i) => {
      if (i === 0) return;
      const cxNext = areaX + i * (stepW + gap) + stepW / 2;
      const ax = cxNext - r - 14 * scale;
      ctx.add(
        `<polygon points="${fmt(ax)},${fmt(circleY - 7 * scale)} ${fmt(ax + 11 * scale)},${fmt(circleY)} ${fmt(ax)},${fmt(circleY + 7 * scale)}" ` +
          `fill="${esc(c.accent2)}" opacity="0.8"/>`
      );
    });
    const cardsY = areaY + 2 * r + 26 * scale;
    const cardH = areaY + areaH - cardsY;
    if (cardH < 70 * scale) fit.mark('process 卡片高度不足');
    const pad = Math.round(18 * scale);
    const innerW = Math.max(1, stepW - pad * 2);
    const smallGap = Math.round(8 * scale);
    data.forEach((d, i) => {
      const cx0 = areaX + i * (stepW + gap);
      const centerX = cx0 + stepW / 2;
      const accent = accents[i % accents.length];
      ctx.add(`<circle cx="${fmt(centerX)}" cy="${fmt(circleY)}" r="${fmt(r)}" fill="${esc(accent)}" stroke="${esc(c.panel)}" stroke-width="${fmt(3 * scale)}"/>`);
      const numBlock = makeText(String(i + 1), {
        x: centerX - r,
        width: r * 2,
        size: numSize,
        weight: 700,
        color: c.onAccent,
        align: 'center',
        lineHeight: 1.0,
      });
      if (numBlock.height > r * 2 + 1) fit.mark('process 序号超出圆');
      ctx.add(numBlock.svg(circleY - numBlock.height / 2));
      ctx.add(panelSvg(theme, cx0, cardsY, stepW, Math.max(cardH, 1)));
      const labelBlock = makeText(d.label, {
        x: cx0 + pad,
        width: innerW,
        size: labelSize,
        weight: theme.font.titleWeight,
        color: c.ink,
        lineHeight: 1.3,
      });
      const detailText = displayValue(d);
      const detailBlock = detailText
        ? makeText(detailText, {
            x: cx0 + pad,
            width: innerW,
            size: detailSize,
            weight: theme.font.bodyWeight,
            color: c.muted,
            lineHeight: 1.38,
          })
        : null;
      const contentH = labelBlock.height + (detailBlock ? smallGap + detailBlock.height : 0);
      if (contentH > cardH - pad * 2) fit.mark(`process 步骤内容超出卡片：${d.key}`);
      let ty = contentH <= cardH - pad * 2 ? cardsY + (cardH - contentH) / 2 : cardsY + pad;
      ctx.add(labelBlock.svg(ty));
      ty += labelBlock.height;
      if (detailBlock) {
        ty += smallGap;
        ctx.add(detailBlock.svg(ty));
      }
    });
  } else {
    const rowH = areaH / n;
    if (rowH < 64 * scale) fit.mark('process 步骤过多，纵向行高不足');
    const spineX = areaX + Math.round(34 * scale);
    const r = Math.min(Math.round(24 * scale), Math.max(11, rowH * 0.28));
    const firstY = areaY + rowH / 2;
    const lastY = areaY + (n - 1) * rowH + rowH / 2;
    ctx.add(
      `<line x1="${fmt(spineX)}" y1="${fmt(firstY)}" x2="${fmt(spineX)}" y2="${fmt(lastY)}" stroke="${esc(c.accent2)}" stroke-width="${fmt(2.5 * scale)}" opacity="0.6"/>`
    );
    data.forEach((d, i) => {
      if (i === 0) return;
      const cyNode = areaY + i * rowH + rowH / 2;
      const ay = cyNode - r - 16 * scale;
      ctx.add(
        `<polygon points="${fmt(spineX - 7 * scale)},${fmt(ay)} ${fmt(spineX)},${fmt(ay + 11 * scale)} ${fmt(spineX + 7 * scale)},${fmt(ay)}" ` +
          `fill="${esc(c.accent2)}" opacity="0.8"/>`
      );
    });
    const cardX = spineX + Math.round(48 * scale);
    const cardW = Math.max(1, areaX + areaW - cardX);
    const cardH = Math.max(1, rowH - Math.round(14 * scale));
    if (cardH < 44 * scale) fit.mark('process 卡片高度不足');
    const pad = Math.round(16 * scale);
    const innerW = Math.max(1, cardW - pad * 2);
    const detailSizeV = Math.max(10, Math.min(detailSize, Math.round(cardH * 0.3)));
    const smallGap = Math.round(4 * scale);
    data.forEach((d, i) => {
      const centerY = areaY + i * rowH + rowH / 2;
      const cardY = areaY + i * rowH + (rowH - cardH) / 2;
      const accent = accents[i % accents.length];
      ctx.add(panelSvg(theme, cardX, cardY, cardW, cardH));
      ctx.add(`<circle cx="${fmt(spineX)}" cy="${fmt(centerY)}" r="${fmt(r)}" fill="${esc(accent)}" stroke="${esc(c.panel)}" stroke-width="${fmt(3 * scale)}"/>`);
      const numBlock = makeText(String(i + 1), {
        x: spineX - r,
        width: r * 2,
        size: Math.max(10, Math.min(numSize, r)),
        weight: 700,
        color: c.onAccent,
        align: 'center',
        lineHeight: 1.0,
      });
      if (numBlock.height > r * 2 + 1) fit.mark('process 序号超出圆');
      ctx.add(numBlock.svg(centerY - numBlock.height / 2));
      const labelBlock = makeText(d.label, {
        x: cardX + pad,
        width: innerW,
        size: labelSize,
        weight: theme.font.titleWeight,
        color: c.ink,
        lineHeight: 1.26,
      });
      const detailText = displayValue(d);
      const detailBlock = detailText
        ? makeText(detailText, {
            x: cardX + pad,
            width: innerW,
            size: detailSizeV,
            weight: theme.font.bodyWeight,
            color: c.muted,
            lineHeight: 1.3,
          })
        : null;
      const contentH = labelBlock.height + (detailBlock ? smallGap + detailBlock.height : 0);
      if (contentH > cardH - pad * 2) fit.mark(`process 步骤内容超出卡片：${d.key}`);
      let ty = contentH <= cardH - pad * 2 ? cardY + (cardH - contentH) / 2 : cardY + pad;
      ctx.add(labelBlock.svg(ty));
      ty += labelBlock.height;
      if (detailBlock) {
        ty += smallGap;
        ctx.add(detailBlock.svg(ty));
      }
    });
  }
}

function timelineTemplate(ctx) {
  const { spec, theme, W, H, margin, contentW, scale, fit } = ctx;
  const c = theme.colors;
  const data = spec.data;
  const n = data.length;
  const areaX = margin;
  const areaY = ctx.headerBottom;
  const areaW = contentW;
  const areaH = Math.max(H - margin - areaY, 220 * scale);
  const horizontal = W >= H * 0.95 && n <= 7;
  const accents = [c.accent, c.accent2, c.accent3];
  const timeSize = Math.max(14, Math.round(27 * scale * (theme.layout.valueScale ?? 1)));
  const descSize = Math.max(12, Math.round(22 * scale * (theme.layout.bodyScale ?? 1)));
  const nodeR = Math.round(13 * scale);

  if (horizontal) {
    const slotW = areaW / n;
    if (slotW < 110 * scale) fit.mark('timeline 时间轴节点过密');
    const cardW = Math.max(1, slotW * 0.86);
    const pad = Math.round(16 * scale);
    const innerW = Math.max(1, cardW - pad * 2);
    const gap = Math.round(5 * scale);
    const blocks = data.map((d, i) => {
      const x = areaX + slotW * (i + 0.5) - cardW / 2;
      const timeBlock = makeText(d.label, {
        x: x + pad,
        width: innerW,
        size: timeSize,
        weight: theme.font.valueWeight,
        color: c.accent,
        lineHeight: 1.2,
      });
      const descText = displayValue(d);
      const descBlock = descText
        ? makeText(descText, {
            x: x + pad,
            width: innerW,
            size: descSize,
            weight: theme.font.bodyWeight,
            color: c.ink,
            lineHeight: 1.34,
          })
        : null;
      const contentH = timeBlock.height + (descBlock ? gap + descBlock.height : 0);
      return { d, x, timeBlock, descBlock, contentH, cardH: contentH + pad * 2 };
    });
    const aboveItems = blocks.filter((_, i) => i % 2 === 0);
    const belowItems = blocks.filter((_, i) => i % 2 === 1);
    const aboveNeeded = aboveItems.length ? Math.max(...aboveItems.map((b) => b.cardH)) : 0;
    const belowNeeded = belowItems.length ? Math.max(...belowItems.map((b) => b.cardH)) : 0;
    const stem = Math.round(22 * scale);
    const neededAbove = aboveNeeded > 0 ? aboveNeeded + stem + nodeR : 0;
    const neededBelow = belowNeeded > 0 ? belowNeeded + stem + nodeR : 0;
    const spineY = areaY + areaH / 2;
    if (neededAbove > areaH / 2 + 1 || neededBelow > areaH / 2 + 1 || neededAbove + neededBelow > areaH) {
      fit.mark('timeline 卡片高度超出可用区域');
    }
    ctx.add(
      `<line x1="${fmt(areaX + slotW * 0.5)}" y1="${fmt(spineY)}" x2="${fmt(areaX + areaW - slotW * 0.5)}" y2="${fmt(spineY)}" ` +
        `stroke="${esc(c.line)}" stroke-width="${fmt(2.5 * scale)}" opacity="0.75"/>`
    );
    blocks.forEach((b, i) => {
      const centerX = areaX + slotW * (i + 0.5);
      const above = i % 2 === 0;
      const cardY = above ? spineY - nodeR - stem - b.cardH : spineY + nodeR + stem;
      const accent = accents[i % accents.length];
      ctx.add(panelSvg(theme, b.x, cardY, cardW, b.cardH));
      ctx.add(
        `<rect x="${fmt(b.x + pad)}" y="${fmt(cardY + pad * 0.42)}" width="${fmt(Math.min(innerW * 0.4, 60 * scale))}" height="${fmt(4 * scale)}" fill="${esc(accent)}"/>`
      );
      let ty = cardY + pad;
      ctx.add(b.timeBlock.svg(ty));
      ty += b.timeBlock.height;
      if (b.descBlock) {
        ty += gap;
        ctx.add(b.descBlock.svg(ty));
      }
      if (above) {
        ctx.add(`<line x1="${fmt(centerX)}" y1="${fmt(cardY + b.cardH)}" x2="${fmt(centerX)}" y2="${fmt(spineY - nodeR)}" stroke="${esc(c.muted)}" stroke-width="${fmt(2 * scale)}" opacity="0.7"/>`);
      } else {
        ctx.add(`<line x1="${fmt(centerX)}" y1="${fmt(spineY + nodeR)}" x2="${fmt(centerX)}" y2="${fmt(cardY)}" stroke="${esc(c.muted)}" stroke-width="${fmt(2 * scale)}" opacity="0.7"/>`);
      }
      ctx.add(`<circle cx="${fmt(centerX)}" cy="${fmt(spineY)}" r="${fmt(nodeR)}" fill="${esc(c.background)}" stroke="${esc(accent)}" stroke-width="${fmt(4 * scale)}"/>`);
      ctx.add(`<circle cx="${fmt(centerX)}" cy="${fmt(spineY)}" r="${fmt(nodeR * 0.42)}" fill="${esc(accent)}"/>`);
    });
  } else {
    const slotH = areaH / n;
    if (slotH < 62 * scale) fit.mark('timeline 节点过密，纵向行高不足');
    const spineX = areaX + Math.round(26 * scale);
    const cardX = spineX + Math.round(40 * scale);
    const cardW = Math.max(1, areaX + areaW - cardX);
    const cardH = Math.max(1, slotH - Math.round(12 * scale));
    const pad = Math.round(14 * scale);
    const innerW = Math.max(1, cardW - pad * 2);
    const firstY = areaY + slotH / 2;
    const lastY = areaY + (n - 1) * slotH + slotH / 2;
    ctx.add(
      `<line x1="${fmt(spineX)}" y1="${fmt(firstY)}" x2="${fmt(spineX)}" y2="${fmt(lastY)}" stroke="${esc(c.line)}" stroke-width="${fmt(2.5 * scale)}" opacity="0.75"/>`
    );
    const gap = Math.round(3 * scale);
    data.forEach((d, i) => {
      const centerY = areaY + i * slotH + slotH / 2;
      const cardY = areaY + i * slotH + (slotH - cardH) / 2;
      const accent = accents[i % accents.length];
      ctx.add(panelSvg(theme, cardX, cardY, cardW, cardH));
      ctx.add(`<line x1="${fmt(spineX + nodeR)}" y1="${fmt(centerY)}" x2="${fmt(cardX)}" y2="${fmt(centerY)}" stroke="${esc(c.muted)}" stroke-width="${fmt(2 * scale)}" opacity="0.7"/>`);
      ctx.add(`<circle cx="${fmt(spineX)}" cy="${fmt(centerY)}" r="${fmt(nodeR)}" fill="${esc(c.background)}" stroke="${esc(accent)}" stroke-width="${fmt(4 * scale)}"/>`);
      ctx.add(`<circle cx="${fmt(spineX)}" cy="${fmt(centerY)}" r="${fmt(nodeR * 0.42)}" fill="${esc(accent)}"/>`);
      const timeBlock = makeText(d.label, {
        x: cardX + pad,
        width: innerW,
        size: Math.max(12, Math.min(timeSize, Math.round(cardH * 0.34))),
        weight: theme.font.valueWeight,
        color: c.accent,
        lineHeight: 1.16,
      });
      const descText = displayValue(d);
      const descSizeV = Math.max(10, Math.min(descSize, Math.round(cardH * 0.3)));
      const descBlock = descText
        ? makeText(descText, {
            x: cardX + pad,
            width: innerW,
            size: descSizeV,
            weight: theme.font.bodyWeight,
            color: c.ink,
            lineHeight: 1.28,
          })
        : null;
      const contentH = timeBlock.height + (descBlock ? gap + descBlock.height : 0);
      if (contentH > cardH - pad * 2) fit.mark(`timeline 事件内容超出卡片：${d.key}`);
      let ty = contentH <= cardH - pad * 2 ? cardY + (cardH - contentH) / 2 : cardY + pad;
      ctx.add(timeBlock.svg(ty));
      ty += timeBlock.height;
      if (descBlock) {
        ty += gap;
        ctx.add(descBlock.svg(ty));
      }
    });
  }
}

function drawDiagramNode(ctx, node, nodeW, accent, pad) {
  const { theme, scale } = ctx;
  ctx.add(panelSvg(theme, node.x, node.y, nodeW, node.h));
  ctx.add(
    `<rect x="${fmt(node.x + pad)}" y="${fmt(node.y + pad * 0.4)}" width="${fmt(Math.min((nodeW - pad * 2) * 0.32, 56 * scale))}" ` +
      `height="${fmt(3.5 * scale)}" fill="${esc(accent)}"/>`
  );
  let ty = node.y + pad;
  ctx.add(node.labelBlock.svg(ty, node.x + pad));
  ty += node.labelBlock.height;
  if (node.valueBlock) {
    ty += node.gap;
    ctx.add(node.valueBlock.svg(ty, node.x + pad));
  }
}

function diagramTemplate(ctx) {
  const { spec, theme, margin, contentW, scale, fit } = ctx;
  const c = theme.colors;
  const data = spec.data;
  const n = data.length;
  const areaX = margin;
  const areaY = ctx.headerBottom;
  const areaW = contentW;
  const areaH = Math.max(ctx.H - margin - areaY, 220 * scale);
  const accents = [c.accent, c.accent2, c.accent3];
  const labelSize = Math.max(13, Math.round(25 * scale * (theme.layout.bodyScale ?? 1)));
  const valueSize = Math.max(12, Math.round(22 * scale * (theme.layout.valueScale ?? 1)));
  const pad = Math.round(14 * scale);
  const cx = areaX + areaW / 2;
  const cy = areaY + areaH / 2;

  if (n <= 6) {
    const nodeW = Math.max(140 * scale, Math.min(330 * scale, areaW * 0.26));
    const innerW = Math.max(1, nodeW - pad * 2);
    const gap = Math.round(4 * scale);
    const nodes = data.map((d) => {
      const labelBlock = makeText(d.label, {
        x: 0,
        width: innerW,
        size: labelSize,
        weight: theme.font.titleWeight,
        color: c.ink,
        align: 'center',
        lineHeight: 1.24,
      });
      const valueText = displayValue(d);
      const valueBlock = valueText
        ? makeText(valueText, {
            x: 0,
            width: innerW,
            size: valueSize,
            weight: theme.font.bodyWeight,
            color: c.accent,
            align: 'center',
            lineHeight: 1.22,
          })
        : null;
      const contentH = labelBlock.height + (valueBlock ? gap + valueBlock.height : 0);
      return { d, x: 0, y: 0, labelBlock, valueBlock, gap, contentH, h: contentH + pad * 2 };
    });
    const maxH = Math.max(...nodes.map((nd) => nd.h));
    if (maxH > areaH * 0.82 || nodeW > areaW * 0.8) fit.mark('diagram 节点尺寸过大');
    if (n === 1) {
      nodes[0].x = cx - nodeW / 2;
      nodes[0].y = cy - nodes[0].h / 2;
      drawDiagramNode(ctx, nodes[0], nodeW, accents[0], pad);
    } else if (n === 2) {
      const gapX = Math.round(120 * scale);
      const totalW = nodeW * 2 + gapX;
      if (totalW > areaW) fit.mark('diagram 节点宽度超出区域');
      const half = totalW / 2;
      nodes[0].x = cx - half;
      nodes[1].x = cx + half - nodeW;
      nodes.forEach((nd) => {
        nd.y = cy - nd.h / 2;
      });
      ctx.add(
        `<line x1="${fmt(nodes[0].x + nodeW)}" y1="${fmt(cy)}" x2="${fmt(nodes[1].x)}" y2="${fmt(cy)}" ` +
          `stroke="${esc(c.accent2)}" stroke-width="${fmt(3 * scale)}" stroke-dasharray="${fmt(10 * scale)} ${fmt(6 * scale)}"/>`
      );
      nodes.forEach((nd, i) => drawDiagramNode(ctx, nd, nodeW, accents[i % 3], pad));
    } else {
      const rx = Math.max(10, areaW / 2 - nodeW / 2 - 16 * scale);
      const ry = Math.max(10, areaH / 2 - maxH / 2 - 16 * scale);
      const hubR = Math.min(Math.round(56 * scale), Math.min(areaW, areaH) * 0.075);
      nodes.forEach((nd, i) => {
        const angle = -Math.PI / 2 + (Math.PI * 2 * i) / n;
        const px = cx + rx * Math.cos(angle);
        const py = cy + ry * Math.sin(angle);
        nd.x = Math.max(areaX, Math.min(areaX + areaW - nodeW, px - nodeW / 2));
        nd.y = Math.max(areaY, Math.min(areaY + areaH - nd.h, py - nd.h / 2));
      });
      for (let i = 0; i < n; i++) {
        const a = nodes[i];
        const b = nodes[(i + 1) % n];
        ctx.add(
          `<line x1="${fmt(a.x + nodeW / 2)}" y1="${fmt(a.y + a.h / 2)}" x2="${fmt(b.x + nodeW / 2)}" y2="${fmt(b.y + b.h / 2)}" ` +
            `stroke="${esc(c.grid)}" stroke-width="${fmt(2 * scale)}"/>`
        );
      }
      nodes.forEach((nd, i) => {
        ctx.add(
          `<line x1="${fmt(cx)}" y1="${fmt(cy)}" x2="${fmt(nd.x + nodeW / 2)}" y2="${fmt(nd.y + nd.h / 2)}" ` +
            `stroke="${esc(accents[i % 3])}" stroke-width="${fmt(2.5 * scale)}" opacity="0.55" stroke-dasharray="${fmt(8 * scale)} ${fmt(6 * scale)}"/>`
        );
      });
      ctx.add(`<circle cx="${fmt(cx)}" cy="${fmt(cy)}" r="${fmt(hubR)}" fill="${esc(c.panel)}" stroke="${esc(c.accent)}" stroke-width="${fmt(3 * scale)}"/>`);
      ctx.add(`<circle cx="${fmt(cx)}" cy="${fmt(cy)}" r="${fmt(hubR * 0.62)}" fill="${esc(c.accent)}" opacity="0.18"/>`);
      ctx.add(`<circle cx="${fmt(cx)}" cy="${fmt(cy)}" r="${fmt(hubR * 0.28)}" fill="${esc(c.accent)}"/>`);
      nodes.forEach((nd, i) => drawDiagramNode(ctx, nd, nodeW, accents[i % 3], pad));
    }
  } else {
    const cols = n <= 9 ? 3 : Math.ceil(Math.sqrt(n * 1.4));
    const rows = Math.ceil(n / cols);
    const gap = Math.round(18 * scale);
    const cellW = (areaW - (cols - 1) * gap) / cols;
    const cellH = (areaH - (rows - 1) * gap) / rows;
    if (cellW < 90 * scale || cellH < 60 * scale) fit.mark('diagram 节点过密，网格空间不足');
    const innerW = Math.max(1, cellW - pad * 2);
    const gapY = Math.round(4 * scale);
    const cells = data.map((d, i) => {
      const col = i % cols;
      const row = Math.floor(i / cols);
      const x = areaX + col * (cellW + gap);
      const y = areaY + row * (cellH + gap);
      const labelBlock = makeText(d.label, {
        x: x + pad,
        width: innerW,
        size: Math.max(11, Math.min(labelSize, Math.round(cellH * 0.27))),
        weight: theme.font.titleWeight,
        color: c.ink,
        lineHeight: 1.22,
      });
      const valueText = displayValue(d);
      const valueSize2 = Math.max(10, Math.min(valueSize, Math.round(cellH * 0.22)));
      const valueBlock = valueText
        ? makeText(valueText, {
            x: x + pad,
            width: innerW,
            size: valueSize2,
            weight: theme.font.bodyWeight,
            color: c.accent,
            lineHeight: 1.2,
          })
        : null;
      const contentH = labelBlock.height + (valueBlock ? gapY + valueBlock.height : 0);
      if (contentH > cellH - pad * 2) fit.mark(`diagram 节点内容超出单元格：${d.key}`);
      return { d, x, y, labelBlock, valueBlock, contentH };
    });
    for (let i = 1; i < n; i++) {
      const a = cells[i - 1];
      const b = cells[i];
      ctx.add(
        `<line x1="${fmt(a.x + cellW / 2)}" y1="${fmt(a.y + cellH / 2)}" x2="${fmt(b.x + cellW / 2)}" y2="${fmt(b.y + cellH / 2)}" ` +
          `stroke="${esc(c.grid)}" stroke-width="${fmt(2 * scale)}"/>`
      );
    }
    cells.forEach((cell, i) => {
      const accent = accents[i % accents.length];
      ctx.add(panelSvg(theme, cell.x, cell.y, cellW, cellH));
      ctx.add(
        `<rect x="${fmt(cell.x + pad)}" y="${fmt(cell.y + pad * 0.45)}" width="${fmt(Math.min(innerW * 0.3, 50 * scale))}" ` +
          `height="${fmt(3.5 * scale)}" fill="${esc(accent)}"/>`
      );
      let ty = cell.contentH <= cellH - pad * 2 ? cell.y + (cellH - cell.contentH) / 2 : cell.y + pad;
      if (ty < cell.y + pad) ty = cell.y + pad;
      ctx.add(cell.labelBlock.svg(ty));
      ty += cell.labelBlock.height;
      if (cell.valueBlock) {
        ty += gapY;
        ctx.add(cell.valueBlock.svg(ty));
      }
    });
  }
}

function knowledgeCardTemplate(ctx) {
  const { spec, theme, margin, contentW, scale, fit } = ctx;
  const c = theme.colors;
  const data = spec.data;
  const n = data.length;
  const areaX = margin;
  const areaY = ctx.headerBottom;
  const areaW = contentW;
  const areaH = Math.max(ctx.H - margin - areaY, 220 * scale);
  const pad = Math.round(20 * scale);
  const accents = [c.accent, c.accent2, c.accent3];
  const bodySize = Math.max(13, Math.round(30 * scale * (theme.layout.bodyScale ?? 1)));
  const valueSize = Math.max(14, Math.round(38 * scale * (theme.layout.valueScale ?? 1)));
  const keySize = Math.max(11, Math.round(18 * scale));

  if (n <= 3) {
    ctx.add(panelSvg(theme, areaX, areaY, areaW, areaH));
    const outerPad = Math.round(28 * scale);
    const innerX = areaX + outerPad;
    const innerY = areaY + outerPad;
    const innerW = Math.max(1, areaW - outerPad * 2);
    const innerH = Math.max(1, areaH - outerPad * 2);
    const rowGap = Math.round(16 * scale);
    const labelColW = innerW * 0.62;
    const valueColW = innerW * 0.32;
    const rows = data.map((d, i) => {
      const accent = accents[i % accents.length];
      const keyBlock = d.key
        ? makeText(d.key, { x: innerX + pad, width: labelColW - pad, size: keySize, weight: 700, color: accent, lineHeight: 1.18 })
        : null;
      const labelBlock = makeText(d.label, {
        x: innerX + pad,
        width: labelColW - pad,
        size: bodySize,
        weight: theme.font.titleWeight,
        color: c.ink,
        lineHeight: 1.28,
      });
      const leftH = (keyBlock ? keyBlock.height + 4 * scale : 0) + labelBlock.height;
      const valueText = displayValue(d);
      const valueBlock = valueText
        ? makeText(valueText, {
            x: innerX + pad + labelColW + 8 * scale,
            width: valueColW,
            size: valueSize,
            weight: theme.font.valueWeight,
            color: accent,
            align: 'right',
            lineHeight: 1.16,
          })
        : null;
      const rightH = valueBlock ? valueBlock.height : 0;
      const contentH = Math.max(leftH, rightH);
      return { d, keyBlock, labelBlock, valueBlock, leftH, rightH, contentH, h: contentH + pad * 2 };
    });
    const totalH = rows.reduce((sum, row) => sum + row.h, 0) + (n - 1) * rowGap;
    if (totalH > innerH) fit.mark('knowledge_card 要点内容高度超出');
    let y = innerY;
    rows.forEach((row, i) => {
      const accent = accents[i % accents.length];
      ctx.add(panelSvg(theme, innerX, y, innerW, row.h, { fill: c.panelAlt, noShadow: true }));
      ctx.add(
        `<rect x="${fmt(innerX + pad * 0.4)}" y="${fmt(y + pad * 0.6)}" width="${fmt(4 * scale)}" ` +
          `height="${fmt(Math.max(4, row.h - pad * 1.2))}" rx="${fmt(2 * scale)}" fill="${esc(accent)}"/>`
      );
      let ly = y + pad;
      if (row.keyBlock) {
        ctx.add(row.keyBlock.svg(ly));
        ly += row.keyBlock.height + 4 * scale;
      }
      ctx.add(row.labelBlock.svg(ly));
      if (row.valueBlock) {
        const valueY = y + pad + Math.max(0, (row.leftH - row.rightH) / 2);
        ctx.add(row.valueBlock.svg(valueY));
      }
      y += row.h + rowGap;
    });
  } else {
    const cols = n >= 10 ? 3 : 2;
    const rowsN = Math.ceil(n / cols);
    const gap = Math.round(16 * scale);
    const cellW = (areaW - (cols - 1) * gap) / cols;
    const cellH = (areaH - (rowsN - 1) * gap) / rowsN;
    if (cellW < 110 * scale || cellH < 70 * scale) fit.mark('knowledge_card 卡片空间不足');
    const innerW = Math.max(1, cellW - pad * 2);
    const bodySizeG = Math.max(11, Math.min(bodySize, Math.round(cellH * 0.24)));
    const valueSizeG = Math.max(11, Math.min(valueSize, Math.round(cellH * 0.28)));
    const smallGap = Math.round(4 * scale);
    const cells = data.map((d, i) => {
      const col = i % cols;
      const row = Math.floor(i / cols);
      const x = areaX + col * (cellW + gap);
      const y = areaY + row * (cellH + gap);
      const accent = accents[i % accents.length];
      const keyBlock = d.key
        ? makeText(d.key, { x: x + pad, width: innerW, size: keySize, weight: 700, color: accent, lineHeight: 1.16 })
        : null;
      const labelBlock = makeText(d.label, {
        x: x + pad,
        width: innerW,
        size: bodySizeG,
        weight: theme.font.titleWeight,
        color: c.ink,
        lineHeight: 1.24,
      });
      const valueText = displayValue(d);
      const valueBlock = valueText
        ? makeText(valueText, {
            x: x + pad,
            width: innerW,
            size: valueSizeG,
            weight: theme.font.valueWeight,
            color: accent,
            lineHeight: 1.16,
          })
        : null;
      const contentH =
        (keyBlock ? keyBlock.height + smallGap : 0) +
        labelBlock.height +
        (valueBlock ? smallGap + valueBlock.height : 0);
      if (contentH > cellH - pad * 2) fit.mark(`knowledge_card 卡片内容超出：${d.key}`);
      return { d, i, x, y, keyBlock, labelBlock, valueBlock, contentH };
    });
    cells.forEach((cell) => {
      const accent = accents[cell.i % accents.length];
      ctx.add(panelSvg(theme, cell.x, cell.y, cellW, cellH, { fill: cell.i % 2 === 0 ? c.panel : c.panelAlt }));
      ctx.add(`<rect x="${fmt(cell.x)}" y="${fmt(cell.y)}" width="${fmt(cellW)}" height="${fmt(5 * scale)}" fill="${esc(accent)}" opacity="0.9"/>`);
      let cy = cell.contentH <= cellH - pad * 2 ? cell.y + (cellH - cell.contentH) / 2 : cell.y + pad;
      if (cy < cell.y + pad + 4 * scale) cy = cell.y + pad + 4 * scale;
      if (cell.keyBlock) {
        ctx.add(cell.keyBlock.svg(cy));
        cy += cell.keyBlock.height + smallGap;
      }
      ctx.add(cell.labelBlock.svg(cy));
      cy += cell.labelBlock.height;
      if (cell.valueBlock) {
        cy += smallGap;
        ctx.add(cell.valueBlock.svg(cy));
      }
    });
  }
}

function drawConceptMotif(ctx, x, y, w, h, count) {
  const { theme, spec, scale } = ctx;
  const c = theme.colors;
  const rnd = mulberry32(spec.seed ?? 0);
  const palette = [c.accent, c.accent2, c.accent3];
  const cx = x + w * 0.5;
  const cy = y + h * 0.5;
  const minDim = Math.min(w, h);
  const clipId = 'conceptMotifClip';
  ctx.add(
    `<defs><clipPath id="${clipId}"><rect x="${fmt(x)}" y="${fmt(y)}" width="${fmt(w)}" height="${fmt(h)}" rx="${fmt(theme.shape.radius * 2)}"/></clipPath></defs>`
  );
  ctx.add(`<g clip-path="url(#${clipId})">`);
  ctx.add(`<rect x="${fmt(x)}" y="${fmt(y)}" width="${fmt(w)}" height="${fmt(h)}" rx="${fmt(theme.shape.radius * 2)}" fill="${esc(c.panelAlt)}" opacity="0.55"/>`);
  const blobR = minDim * 0.42;
  ctx.add(`<circle cx="${fmt(cx - w * 0.33)}" cy="${fmt(cy - h * 0.2)}" r="${fmt(blobR)}" fill="${esc(palette[0])}" opacity="0.12"/>`);
  ctx.add(`<circle cx="${fmt(cx + w * 0.34)}" cy="${fmt(cy + h * 0.24)}" r="${fmt(blobR * 0.9)}" fill="${esc(palette[1])}" opacity="0.12"/>`);
  const ribbonY = cy + (rnd() - 0.5) * h * 0.18;
  const ribbonW = minDim * 0.12;
  const slope = h * 0.28;
  ctx.add(
    `<polygon points="${fmt(x)},${fmt(ribbonY)} ${fmt(x + w)},${fmt(ribbonY - slope)} ${fmt(x + w)},${fmt(ribbonY - slope + ribbonW)} ${fmt(x)},${fmt(ribbonY + ribbonW)}" ` +
      `fill="${esc(palette[2])}" opacity="0.16"/>`
  );
  const baseR = minDim * (0.24 + rnd() * 0.04);
  const arcColors = [palette[0], palette[1], palette[2], c.line];
  for (let k = 0; k < 4; k++) {
    const radius = baseR * (1 + k * 0.16);
    const sweep = Math.PI * (0.55 + rnd() * 0.65);
    const start = rnd() * Math.PI * 2;
    ctx.add(
      `<path d="${arcPath(cx, cy, radius, start, start + sweep)}" fill="none" stroke="${esc(arcColors[k % arcColors.length])}" ` +
        `stroke-width="${fmt(theme.shape.lineWidth * (k === 0 ? 4.5 : 2.4))}" stroke-linecap="round" opacity="${k === 0 ? '0.85' : '0.62'}"/>`
    );
  }
  const coreR = baseR * 0.78;
  const variant = Math.floor(rnd() * 3);
  if (variant === 0) {
    ctx.add(`<circle cx="${fmt(cx)}" cy="${fmt(cy)}" r="${fmt(coreR)}" fill="${esc(c.panel)}" stroke="${esc(palette[0])}" stroke-width="${fmt(theme.shape.lineWidth * 2)}"/>`);
    for (let k = 0; k < 5; k++) {
      const ang = rnd() * Math.PI * 2;
      const rr = coreR * (0.28 + rnd() * 0.6);
      const dotR = coreR * (0.06 + rnd() * 0.1);
      ctx.add(`<circle cx="${fmt(cx + Math.cos(ang) * rr)}" cy="${fmt(cy + Math.sin(ang) * rr)}" r="${fmt(dotR)}" fill="${esc(palette[k % 3])}" opacity="0.9"/>`);
    }
    ctx.add(`<circle cx="${fmt(cx)}" cy="${fmt(cy)}" r="${fmt(coreR * 0.22)}" fill="${esc(palette[1])}"/>`);
  } else if (variant === 1) {
    const pts = [];
    for (let k = 0; k < 6; k++) {
      const ang = -Math.PI / 2 + k * ((Math.PI * 2) / 6);
      const rr = coreR * (k % 2 === 0 ? 1 : 0.82);
      pts.push(`${fmt(cx + Math.cos(ang) * rr)},${fmt(cy + Math.sin(ang) * rr)}`);
    }
    ctx.add(`<polygon points="${pts.join(' ')}" fill="${esc(palette[2])}" opacity="0.82"/>`);
    ctx.add(`<circle cx="${fmt(cx)}" cy="${fmt(cy)}" r="${fmt(coreR * 0.55)}" fill="${esc(c.panel)}" stroke="${esc(palette[0])}" stroke-width="${fmt(theme.shape.lineWidth * 2)}"/>`);
    const tri = [-Math.PI / 2, Math.PI * 7 / 6, Math.PI * 11 / 6]
      .map((a) => `${fmt(cx + Math.cos(a) * coreR * 0.36)},${fmt(cy + Math.sin(a) * coreR * 0.36)}`)
      .join(' ');
    ctx.add(`<polygon points="${tri}" fill="${esc(palette[0])}"/>`);
  } else {
    for (let k = 0; k < 3; k++) {
      const rr = coreR * (1 - k * 0.26);
      ctx.add(
        `<path d="${arcPath(cx, cy + coreR * 0.15, rr, Math.PI, 2 * Math.PI)}" fill="none" stroke="${esc(palette[k % 3])}" ` +
          `stroke-width="${fmt(theme.shape.lineWidth * 3.2)}" stroke-linecap="round"/>`
      );
    }
    ctx.add(
      `<rect x="${fmt(cx - coreR * 0.72)}" y="${fmt(cy + coreR * 0.1)}" width="${fmt(coreR * 1.44)}" height="${fmt(coreR * 0.16)}" ` +
        `rx="${fmt(coreR * 0.08)}" fill="${esc(c.panel)}" stroke="${esc(palette[1])}" stroke-width="${fmt(theme.shape.lineWidth)}"/>`
    );
  }
  const dotCols = 4;
  const dotRows = 3;
  const dotAreaW = minDim * 0.22;
  const dotAreaH = minDim * 0.18;
  const dx0 = x + w - dotAreaW - minDim * 0.08;
  const dy0 = y + h - dotAreaH - minDim * 0.08;
  for (let r = 0; r < dotRows; r++) {
    for (let col = 0; col < dotCols; col++) {
      const keep = rnd();
      if (keep < 0.45) continue;
      const px = dx0 + ((col + 0.5) * dotAreaW) / dotCols;
      const py = dy0 + ((r + 0.5) * dotAreaH) / dotRows;
      const rad = Math.max(2, minDim * 0.012);
      if ((r + col) % 2 === 0) {
        ctx.add(`<circle cx="${fmt(px)}" cy="${fmt(py)}" r="${fmt(rad)}" fill="${esc(palette[(r + col) % 3])}" opacity="0.65"/>`);
      } else {
        ctx.add(`<rect x="${fmt(px - rad)}" y="${fmt(py - rad)}" width="${fmt(rad * 2)}" height="${fmt(rad * 2)}" fill="${esc(palette[(r + col) % 3])}" opacity="0.55"/>`);
      }
    }
  }
  const cornerX = x + minDim * 0.12;
  const cornerY = y + h - minDim * 0.12;
  ctx.add(`<circle cx="${fmt(cornerX)}" cy="${fmt(cornerY)}" r="${fmt(minDim * 0.09)}" fill="none" stroke="${esc(palette[0])}" stroke-width="${fmt(theme.shape.lineWidth * 2)}" opacity="0.5"/>`);
  ctx.add(`<circle cx="${fmt(cornerX)}" cy="${fmt(cornerY)}" r="${fmt(minDim * 0.045)}" fill="${esc(palette[1])}" opacity="0.65"/>`);
  const markers = [];
  if (count > 0) {
    const markerRx = Math.min(w * 0.36, baseR * 2.05);
    const markerRy = Math.min(h * 0.34, baseR * 1.55);
    for (let i = 0; i < count; i++) {
      const ang = -Math.PI / 2 + (Math.PI * 2 * i) / Math.max(count, 1) + (rnd() - 0.5) * 0.12;
      const px = cx + Math.cos(ang) * markerRx;
      const py = cy + Math.sin(ang) * markerRy;
      const mr = Math.max(6 * scale, minDim * 0.024);
      ctx.add(`<circle cx="${fmt(px)}" cy="${fmt(py)}" r="${fmt(mr)}" fill="${esc(c.background)}" stroke="${esc(palette[i % 3])}" stroke-width="${fmt(theme.shape.lineWidth * 2.5)}"/>`);
      ctx.add(`<circle cx="${fmt(px)}" cy="${fmt(py)}" r="${fmt(mr * 0.42)}" fill="${esc(palette[i % 3])}"/>`);
      markers.push({ x: px, y: py });
    }
  }
  ctx.add('</g>');
  return markers;
}

function conceptTemplate(ctx) {
  const { spec, theme, margin, contentW, scale, fit } = ctx;
  const c = theme.colors;
  const data = spec.data;
  const n = data.length;
  const areaX = margin;
  const areaY = ctx.headerBottom;
  const areaW = contentW;
  const areaH = Math.max(ctx.H - margin - areaY, 220 * scale);
  const accents = [c.accent, c.accent2, c.accent3];
  const keySize = Math.max(11, Math.round(18 * scale));
  const labelSize = Math.max(12, Math.round(24 * scale * (theme.layout.bodyScale ?? 1)));
  const valueSize = Math.max(12, Math.round(28 * scale * (theme.layout.valueScale ?? 1)));
  let callouts = [];
  let calloutH = 0;
  const cpad = Math.round(12 * scale);
  const cgap = Math.round(14 * scale);
  if (n > 0) {
    const cols = n <= 3 ? n : n <= 8 ? 3 : 4;
    const rows = Math.ceil(n / cols);
    const cardW = (areaW - (cols - 1) * cgap) / cols;
    const innerW = Math.max(1, cardW - cpad * 2);
    const gapY = Math.round(4 * scale);
    const cards = data.map((d, i) => {
      const col = i % cols;
      const row = Math.floor(i / cols);
      const x = areaX + col * (cardW + cgap);
      const keyBlock = d.key
        ? makeText(d.key, { x: x + cpad, width: innerW, size: keySize, weight: 700, color: accents[i % 3], lineHeight: 1.14 })
        : null;
      const labelBlock = makeText(d.label, {
        x: x + cpad,
        width: innerW,
        size: labelSize,
        weight: theme.font.titleWeight,
        color: c.ink,
        lineHeight: 1.2,
      });
      const valueText = displayValue(d);
      const valueBlock = valueText
        ? makeText(valueText, {
            x: x + cpad,
            width: innerW,
            size: Math.min(valueSize, Math.round(labelSize * 1.24)),
            weight: theme.font.valueWeight,
            color: accents[i % 3],
            lineHeight: 1.14,
          })
        : null;
      const contentH = (keyBlock ? keyBlock.height + gapY : 0) + labelBlock.height + (valueBlock ? gapY + valueBlock.height : 0);
      return { d, i, col, row, x, cardW, keyBlock, labelBlock, valueBlock, gapY, contentH, h: contentH + cpad * 2 };
    });
    const rowHeights = [];
    for (let r = 0; r < rows; r++) {
      const rowCards = cards.filter((card) => card.row === r);
      rowHeights[r] = Math.max(...rowCards.map((card) => card.h));
    }
    const totalCallout = rowHeights.reduce((a, b) => a + b, 0) + (rows - 1) * cgap;
    if (totalCallout > areaH * 0.62) fit.mark('concept_illustration 标注区高度超出');
    calloutH = totalCallout;
    const calloutTop = areaY + areaH - totalCallout;
    const rowY = [];
    let ry = calloutTop;
    for (let r = 0; r < rows; r++) {
      rowY[r] = ry;
      ry += rowHeights[r] + cgap;
    }
    callouts = cards.map((card) => ({ ...card, y: rowY[card.row], cardH: rowHeights[card.row] }));
  }
  const motifGap = n > 0 ? Math.round(22 * scale) : 0;
  const motifH = Math.max(1, areaH - calloutH - motifGap);
  if (motifH < 80 * scale) fit.mark('concept_illustration 主体图形区域不足');
  const markers = drawConceptMotif(ctx, areaX, areaY, areaW, motifH, n);
  callouts.forEach((card, i) => {
    const marker = markers[i];
    if (marker) {
      const cardCx = card.x + card.cardW / 2;
      ctx.add(
        `<line x1="${fmt(marker.x)}" y1="${fmt(marker.y)}" x2="${fmt(cardCx)}" y2="${fmt(card.y)}" ` +
          `stroke="${esc(accents[i % 3])}" stroke-width="${fmt(2 * scale)}" opacity="0.55" stroke-dasharray="${fmt(7 * scale)} ${fmt(5 * scale)}"/>`
      );
    }
  });
  callouts.forEach((card) => {
    const accent = accents[card.i % 3];
    ctx.add(panelSvg(theme, card.x, card.y, card.cardW, card.cardH));
    ctx.add(
      `<rect x="${fmt(card.x + cpad * 0.45)}" y="${fmt(card.y + cpad * 0.5)}" width="${fmt(4 * scale)}" ` +
        `height="${fmt(Math.max(4, card.cardH - cpad))}" rx="${fmt(2 * scale)}" fill="${esc(accent)}"/>`
    );
    let ty = card.y + cpad + Math.max(0, (card.cardH - card.h) / 2);
    if (card.keyBlock) {
      ctx.add(card.keyBlock.svg(ty));
      ty += card.keyBlock.height + card.gapY;
    }
    ctx.add(card.labelBlock.svg(ty));
    ty += card.labelBlock.height;
    if (card.valueBlock) {
      ty += card.gapY;
      ctx.add(card.valueBlock.svg(ty));
    }
  });
}

const TEMPLATES = {
  chart: chartTemplate,
  comparison: comparisonTemplate,
  process: processTemplate,
  timeline: timelineTemplate,
  diagram: diagramTemplate,
  knowledge_card: knowledgeCardTemplate,
  concept_illustration: conceptTemplate,
};

function buildSvg(ctx) {
  const { spec, W, H } = ctx;
  ctx.add(`<svg xmlns="http://www.w3.org/2000/svg" width="${W}" height="${H}" viewBox="0 0 ${W} ${H}">`);
  ctx.add(`<style>@font-face { font-family:'${FONT_FAMILY}'; src:url('${FONT_URL_TOKEN}') format('opentype'); }</style>`);
  drawBackground(ctx);
  ctx.headerBottom = drawHeader(ctx);
  TEMPLATES[spec.kind](ctx);
  ctx.add('</svg>');
  return ctx.parts.join('\n');
}

function dimensionsFor(aspect) {
  if (!Object.prototype.hasOwnProperty.call(DIMENSIONS, aspect)) return null;
  return DIMENSIONS[aspect];
}

function loadTheme(id) {
  const path = resolve(THEMES_DIR, `${id}.json`);
  if (!existsSync(path)) throw new Error(`主题文件缺失：${id}`);
  const theme = JSON.parse(readFileSync(path, 'utf8'));
  if (!theme || theme.id !== id) throw new Error(`主题文件损坏：${id}`);
  return theme;
}

function validateSpec(raw) {
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) {
    throw new Error('spec 校验失败：spec 必须为 JSON 对象');
  }
  const errors = [];
  const kind = raw.kind;
  if (!KINDS.includes(kind)) {
    errors.push(`kind 不支持：${JSON.stringify(kind)}（允许：${KINDS.join(', ')}）`);
  }
  const theme = raw.theme;
  if (!THEME_IDS.includes(theme)) {
    errors.push(`theme 不支持：${JSON.stringify(theme)}（允许：${THEME_IDS.join(', ')}）`);
  }
  const aspect = raw.aspect;
  if (typeof aspect !== 'string' || !dimensionsFor(aspect)) {
    errors.push(`aspect 不支持：${JSON.stringify(aspect)}（允许：${Object.keys(DIMENSIONS).join(', ')}）`);
  }
  const title = raw.title;
  if (typeof title !== 'string' || title.trim() === '') {
    errors.push('title 必须为非空字符串');
  } else if ([...title].length > 80) {
    errors.push('title 长度不能超过 80 字');
  }
  const subtitle = raw.subtitle == null ? '' : raw.subtitle;
  if (typeof subtitle !== 'string') {
    errors.push('subtitle 必须为字符串');
  } else if ([...subtitle].length > 160) {
    errors.push('subtitle 长度不能超过 160 字');
  }
  const data = raw.data == null ? [] : raw.data;
  if (!Array.isArray(data)) {
    errors.push('data 必须为数组');
  } else {
    if (STRUCTURED_KINDS.has(kind)) {
      if (data.length < 1 || data.length > 30) {
        errors.push(`结构化视觉 data 数量必须在 1..30 之间，实际 ${data.length}`);
      }
    } else if (kind === 'concept_illustration') {
      if (data.length > 12) {
        errors.push(`concept_illustration data 数量必须在 0..12 之间，实际 ${data.length}`);
      }
    }
    data.forEach((item, index) => {
      if (!item || typeof item !== 'object' || Array.isArray(item)) {
        errors.push(`data[${index}] 必须为对象`);
        return;
      }
      const key = item.key;
      const label = item.label;
      const value = item.value == null ? '' : item.value;
      const unit = item.unit == null ? '' : item.unit;
      const ref = item.ref == null ? '' : item.ref;
      if (typeof key !== 'string' || key.trim() === '') {
        errors.push(`data[${index}].key 必须为非空字符串`);
      } else if ([...key].length > 40) {
        errors.push(`data[${index}].key 长度不能超过 40`);
      }
      if (typeof label !== 'string' || label.trim() === '') {
        errors.push(`data[${index}].label 必须为非空字符串`);
      } else if ([...label].length > 60) {
        errors.push(`data[${index}].label 长度不能超过 60`);
      }
      for (const [name, val, limit] of [
        ['value', value, 40],
        ['unit', unit, 16],
        ['ref', ref, Infinity],
      ]) {
        if (typeof val !== 'string') {
          errors.push(`data[${index}].${name} 必须为字符串`);
        } else if (val.length > limit) {
          errors.push(`data[${index}].${name} 长度不能超过 ${limit}`);
        }
      }
      if (typeof ref === 'string') {
        if (STRUCTURED_KINDS.has(kind) && ref.trim() === '') {
          errors.push(`data[${index}]（${typeof key === 'string' ? key : ''}）缺少 ref 绑定`);
        }
        if (kind === 'concept_illustration' && typeof value === 'string' && value.trim() !== '' && ref.trim() === '') {
          errors.push(`data[${index}]（${typeof key === 'string' ? key : ''}）有数值但缺少 ref 绑定`);
        }
      }
    });
  }
  const seed = raw.seed == null ? 0 : raw.seed;
  if (typeof seed !== 'number' || !Number.isFinite(seed)) {
    errors.push('seed 必须为数字');
  }
  if (errors.length) {
    throw new Error(`spec 校验失败：${errors.slice(0, 8).join('；')}`);
  }
  return {
    kind,
    theme,
    aspect,
    title,
    subtitle,
    data: data.map((item) => ({
      key: item.key,
      label: item.label,
      value: item.value == null ? '' : item.value,
      unit: item.unit == null ? '' : item.unit,
      ref: item.ref == null ? '' : item.ref,
    })),
    seed: Math.trunc(seed),
  };
}

function findBrowserPath() {
  const envNames = [
    'HERON_CHROME',
    'HYPERFRAMES_CHROME',
    'HYPERFRAMES_BROWSER_PATH',
    'PUPPETEER_EXECUTABLE_PATH',
    'CHROME_PATH',
    'CHROME_BIN',
  ];
  for (const name of envNames) {
    const candidate = process.env[name];
    if (candidate && existsSync(candidate)) return candidate;
  }
  const env = process.env;
  const candidates = [];
  if (process.platform === 'win32') {
    const programFiles = env.ProgramFiles || env.PROGRAMFILES || 'C:\\Program Files';
    const programFilesX86 = env['ProgramFiles(x86)'] || env['PROGRAMFILES(X86)'] || 'C:\\Program Files (x86)';
    const localAppData = env.LOCALAPPDATA;
    candidates.push(
      join(programFiles, 'Google', 'Chrome', 'Application', 'chrome.exe'),
      join(programFilesX86, 'Google', 'Chrome', 'Application', 'chrome.exe'),
      join(programFilesX86, 'Microsoft', 'Edge', 'Application', 'msedge.exe'),
      join(programFiles, 'Microsoft', 'Edge', 'Application', 'msedge.exe')
    );
    if (localAppData) {
      candidates.push(
        join(localAppData, 'Google', 'Chrome', 'Application', 'chrome.exe'),
        join(localAppData, 'Microsoft', 'Edge', 'Application', 'msedge.exe')
      );
    }
  } else if (process.platform === 'darwin') {
    candidates.push(
      '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome',
      '/Applications/Microsoft Edge.app/Contents/MacOS/Microsoft Edge',
      '/Applications/Chromium.app/Contents/MacOS/Chromium'
    );
  } else {
    candidates.push(
      '/usr/bin/google-chrome',
      '/usr/bin/google-chrome-stable',
      '/usr/bin/chromium',
      '/usr/bin/chromium-browser',
      '/usr/bin/microsoft-edge',
      '/usr/bin/microsoft-edge-stable'
    );
  }
  for (const candidate of candidates) {
    if (candidate && existsSync(candidate)) return candidate;
  }
  throw new Error(
    '找不到可用浏览器（Chrome/Edge）；请用环境变量 HERON_CHROME 或 HYPERFRAMES_CHROME 指定可执行文件路径'
  );
}

function buildHtml(svgTemplate, W, H, fontHttpUrl) {
  const svg = svgTemplate.replaceAll(FONT_URL_TOKEN, fontHttpUrl);
  return `<!doctype html><html><head><meta charset="utf-8">
<style>
@font-face { font-family: '${FONT_FAMILY}'; src: url('${fontHttpUrl}') format('opentype'); font-weight: 400; font-style: normal; }
html, body { margin: 0; padding: 0; width: ${W}px; height: ${H}px; overflow: hidden; background: #ffffff; }
svg { display: block; width: ${W}px; height: ${H}px; }
</style></head><body>${svg}</body></html>`;
}

async function rasterize({ svgTemplate, W, H, browserPath }) {
  let pageHtml = '<!doctype html><html><body></body></html>';
  const server = http.createServer((req, res) => {
    if (req.url === '/font.otf') {
      res.writeHead(200, {
        'content-type': 'font/otf',
        'content-length': FONT_DATA.length,
        'cache-control': 'no-store',
      });
      res.end(FONT_DATA);
      return;
    }
    res.writeHead(200, {
      'content-type': 'text/html; charset=utf-8',
      'cache-control': 'no-store',
    });
    res.end(pageHtml);
  });
  await new Promise((resolveListen, rejectListen) => {
    server.once('error', rejectListen);
    server.listen(0, '127.0.0.1', resolveListen);
  });
  const port = server.address().port;
  const fontHttpUrl = `http://127.0.0.1:${port}/font.otf`;
  let browser;
  try {
    browser = await puppeteer.launch({
      executablePath: browserPath,
      headless: true,
      args: [
        '--no-sandbox',
        '--disable-setuid-sandbox',
        '--disable-gpu',
        '--hide-scrollbars',
        '--disable-dev-shm-usage',
        '--force-device-scale-factor=1',
        '--font-render-hinting=none',
        '--disable-lcd-text',
      ],
    });
    const page = await browser.newPage();
    await page.setViewport({ width: W, height: H, deviceScaleFactor: 1 });
    pageHtml = buildHtml(svgTemplate, W, H, fontHttpUrl);
    await page.goto(`http://127.0.0.1:${port}/`, { waitUntil: 'load', timeout: 30000 });
    const fontLoaded = await page.evaluate(async () => {
      await document.fonts.load('400 16px NotoSansSC');
      await document.fonts.load('700 16px NotoSansSC');
      await document.fonts.ready;
      await new Promise((resolveFrame) => requestAnimationFrame(() => requestAnimationFrame(resolveFrame)));
      return document.fonts.check('400 16px NotoSansSC');
    });
    if (!fontLoaded) {
      throw new Error('中文字体加载失败：data/fonts/NotoSansSC-Regular.otf');
    }
    const issues = await page.evaluate(
      (viewportW, viewportH) => {
        const out = [];
        const texts = document.querySelectorAll('text[data-box]');
        for (const el of texts) {
          const raw = el.getAttribute('data-box') || '';
          const parts = raw.split(',').map(Number);
          if (parts.length !== 4 || parts.some((v) => !Number.isFinite(v))) continue;
          const [bx, by, bw, bh] = parts;
          let box;
          try {
            box = el.getBBox();
          } catch {
            continue;
          }
          if (box.width === 0 && box.height === 0) continue;
          const label = (el.textContent || '').slice(0, 24);
          const tol = 1.25;
          if (
            box.x < bx - tol ||
            box.y < by - tol ||
            box.x + box.width > bx + bw + tol ||
            box.y + box.height > by + bh + tol
          ) {
            out.push(
              `文本越出元素框：${label}（bbox=${[box.x, box.y, box.width, box.height].map((v) => Math.round(v)).join(',')}，box=${raw}）`
            );
          }
          if (box.x < -tol || box.y < -tol || box.x + box.width > viewportW + tol || box.y + box.height > viewportH + tol) {
            out.push(`文本越出画布：${label}`);
          }
          if (out.length >= 12) break;
        }
        return out;
      },
      W,
      H
    );
    const png = Buffer.from(
      await page.screenshot({ type: 'png', captureBeyondViewport: false })
    );
    return { png, issues };
  } finally {
    if (browser) {
      await browser.close().catch(() => {});
    }
    await new Promise((resolveClose) => server.close(resolveClose));
  }
}

function parseArgs(argv) {
  let specPath = null;
  let outDir = null;
  for (let i = 0; i < argv.length; i++) {
    const arg = argv[i];
    if (arg === '--spec') {
      specPath = argv[++i];
    } else if (arg.startsWith('--spec=')) {
      specPath = arg.slice('--spec='.length);
    } else if (arg === '--out') {
      outDir = argv[++i];
    } else if (arg.startsWith('--out=')) {
      outDir = arg.slice('--out='.length);
    } else if (arg === '--help' || arg === '-h') {
      return { help: true };
    } else {
      throw new Error(`未知参数：${arg}`);
    }
  }
  if (!specPath || !outDir) {
    throw new Error('用法：node render.mjs --spec <spec.json> --out <outputDir>');
  }
  return { specPath, outDir };
}

async function render(args) {
  let rawSpec;
  try {
    rawSpec = JSON.parse(readFileSync(args.specPath, 'utf8'));
  } catch (err) {
    throw new Error(`读取 spec 失败：${err.message}`);
  }
  const spec = validateSpec(rawSpec);
  const theme = loadTheme(spec.theme);
  const dimensions = dimensionsFor(spec.aspect);
  const [W, H] = dimensions;
  mkdirSync(args.outDir, { recursive: true });
  const ctx = createContext(spec, theme, W, H);
  const svgTemplate = buildSvg(ctx);
  const browserPath = findBrowserPath();
  const raster = await rasterize({ svgTemplate, W, H, browserPath });
  const issues = [...ctx.fit.issues];
  let overflow = ctx.fit.overflow;
  let clipped = ctx.fit.clipped;
  if (raster.issues.length > 0) {
    overflow = true;
    clipped = true;
    for (const message of raster.issues) {
      if (issues.length < 24) issues.push(message);
    }
  }
  const pngW = raster.png.length > 24 ? raster.png.readUInt32BE(16) : 0;
  const pngH = raster.png.length > 24 ? raster.png.readUInt32BE(20) : 0;
  if (pngW !== W || pngH !== H || raster.png.length < 100) {
    throw new Error(`PNG 产物异常：期望 ${W}x${H}，实际 ${pngW}x${pngH}（${raster.png.length} 字节）`);
  }
  const manifest = {
    templateId: `${spec.kind}-v1`,
    rendererVersion: RENDERER_VERSION,
    kind: spec.kind,
    theme: spec.theme,
    aspect: spec.aspect,
    width: W,
    height: H,
    overflow,
    clipped,
    seed: spec.seed,
    issues,
  };
  const fileFontUrl = pathToFileURL(FONT_PATH).href;
  writeFileSync(join(args.outDir, 'image.png'), raster.png);
  writeFileSync(join(args.outDir, 'source.svg'), svgTemplate.replaceAll(FONT_URL_TOKEN, fileFontUrl), 'utf8');
  writeFileSync(join(args.outDir, 'manifest.json'), `${JSON.stringify(manifest, null, 2)}\n`, 'utf8');
  return manifest;
}

async function main() {
  const args = parseArgs(process.argv.slice(2));
  if (args.help) {
    console.log('用法：node render.mjs --spec <spec.json> --out <outputDir>');
    return;
  }
  await render(args);
}

main().catch((err) => {
  console.error(`visual render 失败：${err && err.message ? err.message : String(err)}`);
  process.exitCode = 1;
});
