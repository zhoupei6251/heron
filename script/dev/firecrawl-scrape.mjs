#!/usr/bin/env node
/**
 * 本地单页抓取（Firecrawl Cloud），不启动 Heron。
 * 用法：node script/dev/firecrawl-scrape.mjs "https://example.com/article"
 * 需在仓库根 .env 配置 HERON_FIRECRAWL_API_KEY。
 */
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../..');
const envFile = path.join(root, '.env');
if (!fs.existsSync(envFile)) {
  console.error(`缺少 ${envFile}，请复制 .env.example 并填写 HERON_FIRECRAWL_API_KEY`);
  process.exit(1);
}
for (const line of fs.readFileSync(envFile, 'utf8').split(/\r?\n/)) {
  const t = line.trim();
  if (!t || t.startsWith('#')) continue;
  const i = t.indexOf('=');
  if (i < 1) continue;
  const name = t.slice(0, i).trim();
  const value = t.slice(i + 1).trim();
  if (!process.env[name]) process.env[name] = value;
}

const url = process.argv[2];
const key = (process.env.HERON_FIRECRAWL_API_KEY || '').trim();
if (!url) {
  console.error('用法: node script/dev/firecrawl-scrape.mjs <url>');
  process.exit(1);
}
if (!key) {
  console.error('请在 .env 设置 HERON_FIRECRAWL_API_KEY');
  process.exit(1);
}

const res = await fetch('https://api.firecrawl.dev/v2/scrape', {
  method: 'POST',
  headers: {
    Authorization: `Bearer ${key}`,
    'Content-Type': 'application/json',
  },
  body: JSON.stringify({ url, onlyMainContent: true, formats: ['markdown'] }),
});
const text = await res.text();
if (!res.ok) {
  console.error(`HTTP ${res.status}\n${text}`);
  process.exit(1);
}
let json;
try {
  json = JSON.parse(text);
} catch {
  console.error(text);
  process.exit(1);
}
if (!json.success) {
  console.error(json.error || text);
  process.exit(1);
}
const md = json.data?.markdown || '';
const source = json.data?.metadata?.sourceURL || url;
process.stdout.write(`# source: ${source}\n# selector for Heron: #heron-firecrawl-body\n\n${md}`);
