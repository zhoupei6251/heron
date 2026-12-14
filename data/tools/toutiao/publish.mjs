import { readFile, realpath, stat } from 'node:fs/promises';
import { dirname, join, resolve, sep } from 'node:path';
import { pathToFileURL } from 'node:url';

const CONSOLE = 'https://mp.toutiao.com';
const TIMEOUT = 12_000;
class ReauthRequired extends Error {}
const within = (parent, child) => child.startsWith(parent + sep);

export function officialLink(raw) {
  try {
    const u = new URL(raw);
    return u.origin === 'https://www.toutiao.com' && !u.username && !u.password
      && /^\/article\/[1-9]\d{7,24}\/?$/.test(u.pathname) ? `${u.origin}${u.pathname}` : null;
  } catch { return null; }
}

const receipt = (job, status, code = null, url = null) => ({
  attemptId: job.attemptId, account: job.account, bundleSha256: job.bundleSha256, status, code, url,
});

function outcome(job, result) {
  if (result?.status === 'submitted') return receipt(job, 'submitted');
  const url = result?.status === 'published' && officialLink(result.url);
  return url ? receipt(job, 'published', null, url) : receipt(job, 'unknown', 'receipt_not_verified');
}

/** 单次操作：点击后发生任何不确定性都不能重试。 */
export async function deliver(ui, job) {
  let clicked = false;
  let stage = 'identity';
  try {
    if (!await ui.verifyAccount()) return receipt(job, 'need_reauth', 'account_or_session');
    stage = 'duplicate_check';
    if (await ui.inspect(job.title)) return receipt(job, 'failed', 'duplicate_title');
    stage = 'editor';
    await ui.prepare(job);
    stage = 'preflight';
    await ui.verifyReady(job);
    clicked = true;
    await ui.submit();
    return outcome(job, await ui.confirmOutcome(job.title));
  } catch (error) {
    if (clicked) return receipt(job, 'unknown', 'after_submit_uncertain');
    return error instanceof ReauthRequired ? receipt(job, 'need_reauth', 'manual_security_check')
      : receipt(job, 'failed', 'before_submit_' + stage);
  }
}

export async function reconcile(ui, job) {
  try {
    if (!await ui.verifyAccount()) return receipt(job, 'need_reauth', 'account_or_session');
    return outcome(job, await ui.inspect(job.title));
  } catch { return receipt(job, 'unknown', 'receipt_not_verified'); }
}

function consoleUrl(value) {
  const u = new URL(value);
  if (u.origin !== CONSOLE || u.username || u.password) throw new Error('not official console');
  return u.toString();
}

const SELECTORS = ['identity','challenge','title','editor','inlineFile','coverFile','coverReady',
  'originalDeclaration','adPlacement','submit','accepted','resultsReady','row','rowTitle','rowStatus','rowLink'];

export async function profileFor(path, account) {
  const pathReal = await realpath(path);
  const repo = await realpath(new URL('../../../', import.meta.url));
  if (pathReal === repo || within(repo, pathReal) || (await stat(pathReal)).size > 32768) throw new Error('profile must be private');
  const profile = JSON.parse(await readFile(pathReal, 'utf8'));
  if (profile.stop === true
      || profile.account !== account
      || typeof profile.expectedIdentity !== 'string' || !profile.expectedIdentity.trim()
      || !Array.isArray(profile.submittedStatuses) || !profile.submittedStatuses.length
      || typeof profile.publishedStatus !== 'string' || !profile.publishedStatus.trim()
      || profile.submittedStatuses.includes(profile.publishedStatus)
      || SELECTORS.some(key => typeof profile.selectors?.[key] !== 'string' || !profile.selectors[key].trim())) {
    throw new Error('publisher profile is stopped or incomplete');
  }
  const profileDir = await realpath(resolve(dirname(pathReal), profile.profileDir));
  if (profileDir === repo || within(repo, profileDir) || !(await stat(profileDir)).isDirectory()) throw new Error('profile directory must be private');
  return { ...profile, profileDir, editorUrl: consoleUrl(profile.editorUrl), manageUrl: consoleUrl(profile.manageUrl) };
}

function escapeHtml(value) {
  return value.replaceAll('&', '&amp;').replaceAll('<', '&lt;').replaceAll('>', '&gt;').replaceAll('"', '&quot;');
}

function creditUrl(raw) {
  const u = new URL(raw);
  if (u.protocol !== 'https:' || u.username || u.password || u.port) throw new Error('invalid credit link');
  return u.toString();
}

export class ToutiaoConsole {
  constructor(page, profile, beforeClick = async () => {}) {
    this.page = page;
    this.profile = profile;
    this.beforeClick = beforeClick;
    this.landedImages = [];
    this.links = [];
  }
  field(key) { return this.page.locator(this.profile.selectors[key]); }
  async checkPage() {
    consoleUrl(this.page.url());
    if (await this.field('challenge').first().isVisible()) throw new ReauthRequired('manual security check required');
  }
  async go(url) {
    await this.page.goto(url, {waitUntil:'domcontentloaded', timeout:TIMEOUT});
    await this.checkPage();
  }
  async verifyAccount() {
    await this.go(this.profile.manageUrl);
    return this.signedIn();
  }
  async signedIn() {
    try { return (await this.field('identity').innerText({timeout:TIMEOUT})).trim() === this.profile.expectedIdentity; }
    catch { return false; }
  }
  async inspect(title) {
    await this.field('resultsReady').waitFor({state:'visible', timeout:TIMEOUT});
    await this.checkPage();
    const rows = this.field('row');
    const found = [];
    const count = await rows.count();
    if (count > 100) throw new Error('unexpected works list');
    for (let i = 0; i < count; i++) {
      const row = rows.nth(i);
      if ((await row.locator(this.profile.selectors.rowTitle).innerText()).trim() === title) found.push(row);
    }
    if (found.length !== 1) return found.length > 1 ? {status:'ambiguous'} : null;
    const row = found[0];
    const label = (await row.locator(this.profile.selectors.rowStatus).innerText()).trim();
    if (label === this.profile.publishedStatus) {
      return { status:'published', url: await row.locator(this.profile.selectors.rowLink).getAttribute('href') };
    }
    return {status: this.profile.submittedStatuses.includes(label) ? 'submitted' : 'unknown'};
  }
  async paste(html, text) {
    await this.checkPage();
    await this.page.evaluate(async ([markup, plain]) => {
      await navigator.clipboard.write([new ClipboardItem({
        'text/html': new Blob([markup], {type:'text/html'}), 'text/plain': new Blob([plain], {type:'text/plain'})
      })]);
    }, [html, text]);
    await this.page.keyboard.press('ControlOrMeta+V');
    await this.page.keyboard.press('End');
  }
  async prepare(job) {
    await this.go(this.profile.editorUrl);
    if (!await this.signedIn()) throw new Error('not signed in');
    const editor = this.field('editor');
    const title = this.field('title');
    if ((await title.inputValue()).trim() || (await editor.innerText()).trim() || await editor.locator('img').count()) {
      throw new Error('existing editor content; will not overwrite');
    }
    await title.fill(job.title);
    await editor.focus();
    for (const part of job.paragraphs) {
      await this.page.keyboard.insertText(part.text);
      await this.page.keyboard.press('Enter');
      if (!part.image) continue;
      await this.checkPage();
      const oldCount = await editor.locator('img').count();
      await this.field('inlineFile').setInputFiles(part.image.path);
      const inserted = editor.locator('img').nth(oldCount);
      await inserted.waitFor({state:'visible', timeout:TIMEOUT});
      const src = await inserted.evaluate(img => img.src);
      if (!src || !src.startsWith('https://')) throw new Error('inline upload not verified');
      this.landedImages.push(src);
      await editor.press('ControlOrMeta+End');
      await this.page.keyboard.press('Enter');
      const creditLinks = part.image.links.map(l => ({text: l.text, href: creditUrl(l.href)}));
      this.links.push(...creditLinks.map(l => l.href));
      const caption = escapeHtml(part.image.caption);
      await this.paste(`<p>${caption} · ${creditLinks.map(l => `<a href="${escapeHtml(l.href)}">${escapeHtml(l.text)}</a>`).join(' · ')}</p>`, part.image.caption);
      await this.page.keyboard.press('Enter');
    }
    const source = creditUrl(job.sourceUrl);
    this.links.push(source);
    await this.paste(`<p><a href="${escapeHtml(source)}">新闻出处</a></p>`, '新闻出处');
    await this.field('coverFile').setInputFiles(job.coverPath);
    await this.field('coverReady').waitFor({state:'visible', timeout:TIMEOUT});
    await this.field('originalDeclaration').check();
    await this.field('adPlacement').check();
  }
  async verifyReady(job) {
    await this.checkPage();
    if (!await this.signedIn() || (await this.field('title').inputValue()).trim() !== job.title
        || !await this.field('coverReady').isVisible()
        || !await this.field('originalDeclaration').isChecked()
        || !await this.field('adPlacement').isChecked()) throw new Error('declaration, title or cover not verified');
    const editor = this.field('editor');
    const content = await editor.evaluate(root => {
      const walker = document.createTreeWalker(root, NodeFilter.SHOW_ELEMENT | NodeFilter.SHOW_TEXT);
      let text = '';
      const photos = [];
      for (let node = walker.nextNode(); node; node = walker.nextNode()) {
        if (node.nodeType === Node.TEXT_NODE) text += node.textContent.replace(/\s+/g, '');
        else if (node.tagName === 'IMG') photos.push({src: node.src, at: text.length});
      }
      return {text, photos};
    });
    let offset = 0, imageIndex = 0;
    for (const p of job.paragraphs) {
      const needle = p.text.replace(/\s+/g, '');
      const at = content.text.indexOf(needle, offset);
      if (at < 0 || (imageIndex > 0 && content.photos[imageIndex - 1].at > at)) throw new Error('missing or reordered paragraph');
      offset = at + needle.length;
      if (p.image) {
        const image = content.photos[imageIndex];
        if (!image || image.at < offset || image.src !== this.landedImages[imageIndex]) throw new Error('inline photo not in its paragraph position');
        imageIndex++;
      }
    }
    const hrefs = await editor.locator('a[href]').evaluateAll(links => links.map(link => link.href));
    if (content.photos.length !== imageIndex || this.links.some(link => !hrefs.includes(link))) {
      throw new Error('inline assets or attribution links not retained');
    }
    await this.beforeClick();
  }
  async submit() { await this.checkPage(); await this.field('submit').click({timeout:TIMEOUT}); }
  async confirmOutcome(title) {
    await this.field('accepted').waitFor({state:'visible', timeout:TIMEOUT});
    if (!await this.verifyAccount()) return null;
    return this.inspect(title);
  }
}

async function jobFrom(path) {
  const real = await realpath(path);
  if ((await stat(real)).size > 262_144) throw new Error('job too large');
  const job = JSON.parse(await readFile(real, 'utf8'));
  if (!/^[a-z][a-z0-9-]{0,63}$/.test(job.account) || !['publish','inspect','verify'].includes(job.mode)) {
    throw new Error('job invalid');
  }
  if (job.mode === 'verify') return job;
  if (!/^\d{1,19}$/.test(job.attemptId)
      || !/^[0-9a-f]{64}$/.test(job.bundleSha256)
      || typeof job.title !== 'string' || !job.title.trim() || [...job.title].length > 30) throw new Error('job invalid');
  if (job.mode === 'inspect') return job;
  const dir = dirname(real);
  const file = async name => {
    if (!/^images\/[1-9]\d{0,18}\.(png|jpg)$/.test(name)) throw new Error('invalid image path');
    const img = await realpath(join(dir, name));
    if (!within(dir, img) || (await stat(img)).size > 3 * 1024 * 1024) throw new Error('invalid image');
    return img;
  };
  if (!Array.isArray(job.paragraphs) || job.paragraphs.length > 40 || job.paragraphs.filter(p => p.image).length < 3) {
    throw new Error('invalid article');
  }
  job.coverPath = await file(job.coverFile);
  for (const p of job.paragraphs) if (p.image) p.image.path = await file(p.image.file);
  return job;
}

async function main() {
  const [jobPath, profilePath] = process.argv.slice(2);
  const job = await jobFrom(jobPath);
  let context;
  let result;
  try {
    const profile = await profileFor(profilePath, job.account);
    const { chromium } = await import('playwright');
    context = await chromium.launchPersistentContext(profile.profileDir, {headless:true, timeout:TIMEOUT});
    context.setDefaultTimeout(TIMEOUT);
    await context.grantPermissions(['clipboard-read','clipboard-write'], {origin:CONSOLE});
    const ui = new ToutiaoConsole(await context.newPage(), profile, async () => {
      const latest = await profileFor(profilePath, job.account);
      if (JSON.stringify(latest) !== JSON.stringify(profile)) throw new Error('publisher configuration changed');
    });
    if (job.mode === 'verify') {
      try {
        result = await ui.verifyAccount()
          ? {account: job.account, status: 'verified', code: null}
          : {account: job.account, status: 'need_reauth', code: 'account_or_session'};
      } catch {
        result = {account: job.account, status: 'need_reauth', code: 'manual_security_check'};
      }
    } else {
      result = job.mode === 'inspect' ? await reconcile(ui, job) : await deliver(ui, job);
    }
  } catch { result = job.mode === 'verify'
      ? {account: job.account, status: 'need_reauth', code: 'worker_unavailable'}
      : receipt(job, job.mode === 'inspect' ? 'unknown' : 'failed', 'worker_unavailable'); }
  finally { if (context) await context.close().catch(() => {}); }
  process.stdout.write(JSON.stringify(result) + '\n');
}

if (process.argv[1] && import.meta.url === pathToFileURL(resolve(process.argv[1])).href) {
  main().catch(() => { process.exitCode = 2; });
}
