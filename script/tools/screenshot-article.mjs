import { chromium } from 'D:/zhoupei/heron/data/tools/toutiao/node_modules/playwright/index.mjs';
import path from 'node:path';
import { pathToFileURL } from 'node:url';

const [html, output] = process.argv.slice(2);
if (!html || !output) {
  console.error('usage: node screenshot-article.mjs <article.html> <output.png>');
  process.exit(2);
}
const browser = await chromium.launch({ headless: true });
const page = await browser.newPage({ viewport: { width: 430, height: 932 }, deviceScaleFactor: 2 });
await page.emulateMedia({ media: 'screen' });
await page.goto(pathToFileURL(path.resolve(html)).href, { waitUntil: 'networkidle', timeout: 60_000 });
await page.evaluate(() => document.fonts?.ready);
await page.screenshot({ path: path.resolve(output), fullPage: true });
const metrics = await page.evaluate(() => ({
  width: document.documentElement.scrollWidth,
  height: document.documentElement.scrollHeight,
  title: document.title
}));
console.log(JSON.stringify(metrics));
await browser.close();
