import { profileFor } from './publish.mjs';

/**
 * 人工 bootstrap：headed 打开持久化 profile，等待运营完成扫码/短信/安全校验。
 * 只在人工触发时运行；成功后 Java 侧把 heron_publish_session.generation + 1。
 * 服务器必须提供可见桌面（WSLg/noVNC/远程桌面），headless 环境不能完成登录。
 */
const [profilePath, account] = process.argv.slice(2);
const WAIT_MS = 10 * 60 * 1000;
const POLL_MS = 2_000;

if (!profilePath || !account) {
  process.stderr.write('usage: node login.mjs <profile.json> <account>\n');
  process.exit(2);
}

let context;
try {
  const profile = await profileFor(profilePath, account);
  const { chromium } = await import('playwright');
  context = await chromium.launchPersistentContext(profile.profileDir, {headless: false, timeout: 30_000});
  context.setDefaultTimeout(12_000);
  const page = await context.newPage();
  await page.goto(profile.manageUrl, {waitUntil: 'domcontentloaded', timeout: 30_000});

  const deadline = Date.now() + WAIT_MS;
  while (Date.now() < deadline) {
    try {
      const identity = (await page.locator(profile.selectors.identity).first().innerText({timeout: 2_000})).trim();
      if (identity === profile.expectedIdentity) {
        process.stdout.write(JSON.stringify({account, status: 'verified'}) + '\n');
        process.exitCode = 0;
        break;
      }
    } catch {
      // 登录页/验证码页还没有身份节点，继续等待人工操作。
    }
    await new Promise(resolve => setTimeout(resolve, POLL_MS));
  }
  if (process.exitCode !== 0) {
    process.stderr.write('login timed out or identity mismatch\n');
    process.exitCode = 1;
  }
} catch (error) {
  process.stderr.write(`login failed: ${error?.message ?? 'unknown'}\n`);
  process.exitCode = 1;
} finally {
  if (context) await context.close().catch(() => {});
}
