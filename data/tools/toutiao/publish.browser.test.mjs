import assert from 'node:assert/strict';
import { mkdtemp, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test from 'node:test';
import { chromium } from 'playwright';
import { deliver, ToutiaoConsole } from './publish.mjs';

const origin = 'https://mp.toutiao.com';
const png = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jB0sAAAAASUVORK5CYII=', 'base64');
const editor = `<!doctype html><div id="identity">Fixture Account</div><input id="title" /><div id="editor" contenteditable style="min-height:40px"></div>
<input id="inlineFile" type="file"><input id="coverFile" type="file"><div id="coverReady" hidden>封面已准备</div>
<input id="aiDeclaration" type="checkbox"><input id="originalDeclaration" type="checkbox" checked>
<button id="submit">提交</button><div id="accepted" hidden>已受理</div>
<script>
let imageNo = 0;
document.querySelector('#inlineFile').addEventListener('change', () => {
  const image = document.createElement('img'); image.width = 20; image.height = 20;
  image.src = '/fixture-image/' + (++imageNo); document.querySelector('#editor').append(image);
});
document.querySelector('#coverFile').addEventListener('change', () => document.querySelector('#coverReady').hidden = false);
document.querySelector('#submit').addEventListener('click', async () => {
  await fetch('/fixture-submit', {method:'POST', body:document.querySelector('#title').value});
  document.querySelector('#accepted').hidden = false;
});
</script>`;
const selectors = Object.fromEntries(['identity','challenge','title','editor','inlineFile','coverFile','coverReady','aiDeclaration',
  'originalDeclaration','submit','accepted','resultsReady','row','rowTitle','rowStatus','rowLink'].map(key => [key, '#' + key]));

test('Chromium fills, verifies and submits only to the intercepted local console fixture', {
  skip: !process.env.HERON_TEST_CHROMIUM,
}, async () => {
  const root = await mkdtemp(join(tmpdir(), 'heron-worker-fixture-'));
  const browser = await chromium.launch({executablePath:process.env.HERON_TEST_CHROMIUM, headless:true});
  try {
    const ctx = await browser.newContext();
    let submissions = 0;
    await ctx.route('**/*', async route => {
      const url = new URL(route.request().url());
      if (url.origin !== origin) return route.abort();
      if (url.pathname.startsWith('/fixture-image/')) return route.fulfill({contentType:'image/png', body:png});
      if (url.pathname === '/fixture-submit' && route.request().method() === 'POST') {
        submissions++;
        return route.fulfill({body:'ok'});
      }
      if (url.pathname === '/create') return route.fulfill({contentType:'text/html; charset=UTF-8', body:editor});
      if (url.pathname === '/manage') return route.fulfill({contentType:'text/html; charset=UTF-8', body:
        `<div id="identity">Fixture Account</div><main id="resultsReady">作品列表</main>${submissions ? '<section id="row"><span id="rowTitle">测试图文</span><span id="rowStatus">已发布</span><a id="rowLink" href="https://www.toutiao.com/article/12345678/">查看</a></section>' : ''}`});
      return route.abort();
    });
    await ctx.grantPermissions(['clipboard-read','clipboard-write'], {origin});
    const page = await ctx.newPage();
    const profile = {editorUrl:origin+'/create', manageUrl:origin+'/manage', expectedIdentity:'Fixture Account',
      selectors, submittedStatuses:['待审核'], publishedStatus:'已发布'};
    const paragraphs = [];
    for (let i=1;i<=3;i++) {
      const path = join(root, `${i}.png`);
      await writeFile(path,png);
      paragraphs.push({text:`第${i}段测试正文`, image:{path,caption:`资料图${i}`,
        links:[{text:'图片出处',href:`https://www.pexels.com/photo/sample-${i}/`}]}});
    }
    const job = {attemptId:'1',account:'fixture',bundleSha256:'b'.repeat(64), title:'测试图文',
      paragraphs,sourceUrl:'https://example.test/source',coverPath:paragraphs[0].image.path};
    let failure;
    const ui = new ToutiaoConsole(page, profile);
    for (const name of ['verifyAccount','inspect','prepare','verifyReady','submit','confirmOutcome']) {
      const method = ui[name].bind(ui);
      ui[name] = async (...args) => {
        try { return await method(...args); }
        catch (error) { failure = `${name}: ${error.message}`; throw error; }
      };
    }
    const received = await deliver(ui,job);
    assert.equal(received.status,'published',failure ?? JSON.stringify(received));
    assert.equal(submissions,1);
    assert.equal((await deliver(new ToutiaoConsole(page, profile),job)).status,'failed');
    assert.equal(submissions,1);
  } finally {
    await browser.close();
    await rm(root,{recursive:true,force:true});
  }
});
