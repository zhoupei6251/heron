/**
 * 本机图文链联调（仓库根目录执行）：
 *   node script/dev/topic-launch-v3.mjs <title> <ithome-url>
 *   node script/dev/topic-launch-v3.mjs --retry <task-id>
 *   node script/dev/topic-launch-v3.mjs --status <run-id>
 */
import { readFileSync } from 'node:fs';
import { resolve, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';
import { createRequire } from 'node:module';

const __dir = dirname(fileURLToPath(import.meta.url));
const heronRoot = resolve(__dir, '../..');
const uiRoot = resolve(heronRoot, '../heron-ui');
const require = createRequire(resolve(uiRoot, 'package.json'));
const JSEncrypt = require('jsencrypt');
const { ecb } = require('@noble/ciphers/aes.js');
const BASE = 'http://127.0.0.1:8085';
const [topicTitle, topicUrl, topicAngle, topicSelector, topicFormat] = process.argv.slice(2);
const lookupId = /^\d{1,19}$/.test(topicUrl ?? '') ? topicUrl : null;
const retryNodeId = topicTitle === '--retry' ? lookupId : null;
const statusRunId = topicTitle === '--status' ? lookupId : null;
const knownHost = topicUrl?.startsWith('https://www.ithome.com/') || topicUrl?.startsWith('https://www.ifanr.com/');
if (!retryNodeId && !statusRunId && (!topicTitle || !knownHost)) {
  throw new Error('传入候选标题与已核验正文的 IT 之家 / 爱范儿 HTTPS 链接');
}

function parseEnvFile(path) {
  const out = {};
  for (const line of readFileSync(path, 'utf8').split(/\r?\n/)) {
    const t = line.trim();
    if (!t || t.startsWith('#')) continue;
    const i = t.indexOf('=');
    if (i < 1) continue;
    out[t.slice(0, i).trim()] = t.slice(i + 1).trim().replace(/^['"]|['"]$/g, '');
  }
  return out;
}

const uiEnv = parseEnvFile(resolve(uiRoot, '.env.development'));
const heronEnv = parseEnvFile(resolve(heronRoot, '.env'));
const rsaPublic = uiEnv.VITE_APP_RSA_PUBLIC_KEY;
const clientId = uiEnv.VITE_APP_CLIENT_ID;
const password = process.env.HERON_ADMIN_PASSWORD || heronEnv.HERON_PASSWORD;
if (!rsaPublic || !clientId || !password) {
  console.error('缺少 RSA 公钥 / clientId / 密码（.env 或 HERON_ADMIN_PASSWORD）');
  process.exit(1);
}

const enc = new TextEncoder();
const b64 = (u) => Buffer.from(u).toString('base64');

function randAesKey() {
  const a = new Uint8Array(32);
  crypto.getRandomValues(a);
  return enc.encode(Array.from(a, (b) => b.toString(16).padStart(2, '0')).join('').slice(0, 32));
}

function rsaEncrypt(txt) {
  const j = new JSEncrypt();
  j.setPublicKey(rsaPublic);
  return j.encrypt(txt);
}

function aesEncrypt(body, key) {
  return b64(ecb(key).encrypt(enc.encode(body)));
}

async function api(method, path, body, token) {
  const headers = { clientid: clientId, 'Content-Type': 'application/json' };
  if (token) headers.Authorization = `Bearer ${token}`;
  let data = body;
  if (body && (method === 'POST' || method === 'PUT')) {
    const aesKey = randAesKey();
    headers['encrypt-key'] = rsaEncrypt(b64(aesKey));
    data = aesEncrypt(JSON.stringify(body), aesKey);
  }
  const res = await fetch(`${BASE}${path}`, { method, headers, body: data ?? undefined, redirect: 'error', signal: AbortSignal.timeout(20_000) });
  const json = await res.json().catch(() => { throw new Error(`${path}: 非 JSON 响应（HTTP ${res.status}）`); });
  if (json.code !== 200) throw new Error(`${path}: ${json.msg || json.code}`);
  return json.data;
}

const login = await api('POST', '/auth/login', {
  username: 'admin',
  password,
  clientId,
  grantType: 'password',
  tenantId: '000000'
});
const token = login.access_token;
console.log('login ok');

if (statusRunId) {
  const run = await api('GET', `/heron/production/${statusRunId}`, null, token);
  const tasks = await api('GET', `/heron/runs/${statusRunId}/tasks`, null, token);
  console.log(JSON.stringify({
    runId: statusRunId, graphVersion: run.graphVersion, status: run.status, progress: run.progress,
    nodes: tasks.map(({id, nodeKey, status, errorCode, errorReason}) => ({
      taskId: String(id), nodeKey, status, errorCode, errorReason
    }))
  }, null, 2));
  process.exit(0);
}

if (retryNodeId) {
  const retry = await api('POST', `/heron/tasks/${retryNodeId}/retry`, null, token);
  console.log('retry', JSON.stringify({runId: retry.runId, nodeKey: retry.nodeKey, status: retry.status}));
  process.exit(0);
}

const topic = await api('POST', '/heron/topics/ingest', {
  title: topicTitle, category: '科技', sourceType: 'RSS', sourceItemId: topicUrl,
  url: topicUrl, publisher: 'IT之家', bodyStatus: 'FETCHED'
}, token);
const frozen = await api('POST', '/heron/topics/snapshots', {topicIds: [topic.id]}, token);
const item = frozen.items.find(({item}) => String(item.topicId) === String(topic.id))?.item;
if (!item) throw new Error('本次快照没有候选项');
console.log('snapshot', JSON.stringify({topicId: topic.id, snapshotId: frozen.snapshot.id, itemId: item.id, decision: item.decision, rejectCode: item.rejectCode}));
const decision = await api('POST', `/heron/topics/snapshots/${frozen.snapshot.id}/items/${item.id}/decisions`, {
  line: 'ARTICLE', accountId: 'test', angle: topicAngle || '说明本次维修备件更新的适用范围与实际影响，不超出原文证据。'
}, token);
console.log('decision', JSON.stringify({id: decision.id, decision: decision.decision, routeKey: decision.routeKey}));
if (decision.decision !== 'ELIGIBLE') throw new Error('选题闸未通过');

const launch = await api('POST', `/heron/topics/decisions/${decision.id}/article-runs`, topicFormat
  ? {selector: topicSelector || '.post_content', provider: 'pixabay,openverse', formatProfile: topicFormat}
  : {selector: topicSelector || '.post_content', provider: 'pixabay,openverse'}, token);
console.log('launch', JSON.stringify(launch));
if (launch.reused || !launch.runId) throw new Error('没有新建 Run');
const tasks = await api('GET', `/heron/runs/${launch.runId}/tasks`, null, token);
console.log('nodes', tasks.map(({nodeKey, status}) => `${nodeKey}=${status}`).join(' '));
if (tasks.length !== 6 || !tasks.some(({nodeKey}) => nodeKey === 'bundle.freeze')) throw new Error('不是六阶段执行图');
