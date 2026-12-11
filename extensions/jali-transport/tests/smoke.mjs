import assert from 'node:assert/strict';
import { spawn, spawnSync } from 'node:child_process';
import { once } from 'node:events';
import { mkdtempSync, rmSync, rmdirSync, readFileSync } from 'node:fs';
import { createServer, request as httpRequest } from 'node:http';
import { request as httpsRequest } from 'node:https';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';

const fixturePath = mkdtempSync(join(tmpdir(), 'jali-transport-test-'));
const password = 'jali-disposable-test';
const env = { ...process.env, JALI_TLS_STORE_PASSWORD: password };
const fixtureToken = 'test-token-'.repeat(4);
const keystore = join(fixturePath, 'server.p12');
const certificate = join(fixturePath, 'server.pem');
const jar = process.argv[2] || fileURLToPath(new URL('../target/jali-transport.jar', import.meta.url));
const children = new Set();
let backendCount = 0;
const backend = createServer(async (req, res) => {
  backendCount++;
  const url = new URL(req.url, 'http://127.0.0.1');
  if (url.pathname === '/login') {
    res.setHeader('Set-Cookie', `jali_session=${fixtureToken}; Path=/; HttpOnly; SameSite=Strict`);
  }
  if (url.pathname === '/logout') {
    res.setHeader('Set-Cookie', 'jali_session=; Path=/; Max-Age=0; HttpOnly; SameSite=Strict');
  }
  if (url.pathname === '/redirect') {
    res.writeHead(303, { Location: `http://127.0.0.1:${backend.address().port}/workbench` });
    return res.end();
  }
  if (url.pathname === '/template') {
    return res.end(Buffer.from([0, 128, 255, 13, 10]));
  }
  res.setHeader('Content-Type', 'application/json');
  res.setHeader('Content-Security-Policy', `img-src http://127.0.0.1:${backend.address().port};`);
  const parts = [];
  for await (const chunk of req) parts.push(chunk);
  res.end(JSON.stringify({
    method: req.method, host: req.headers.host, origin: req.headers.origin, cookie: req.headers.cookie,
    forwarded: req.headers['x-forwarded-host'], body: Buffer.concat(parts).toString('utf8')
  }));
});

function keytool(...args) {
  const result = spawnSync('keytool', args, { encoding: 'utf8', env, windowsHide: true });
  assert.equal(result.status, 0, result.stderr || result.error?.message);
}

async function listen(server) {
  server.listen(0, '127.0.0.1');
  await once(server, 'listening');
  return server.address().port;
}

async function freePort() {
  const scratch = createServer();
  const port = await listen(scratch);
  await new Promise(resolve => scratch.close(resolve));
  return port;
}

function run(mode, http, https, upstream, credentials = env, keyFile = keystore) {
  const args = ['-jar', jar, '--mode', mode, '--upstream-port', upstream, '--http-port', http, '--https-port', https];
  if (mode !== 'http') args.push('--keystore', keyFile);
  const java = spawn('java', args.map(String), { env: credentials, windowsHide: true, stdio: ['ignore', 'pipe', 'pipe'] });
  children.add(java);
  java.once('exit', () => children.delete(java));
  return java;
}

async function started(java, expected) {
  let output = '';
  let stderr = '';
  const deadline = setTimeout(() => java.kill(), 10_000);
  try {
    await new Promise((resolve, reject) => {
      java.stderr.on('data', data => { stderr += data; });
      java.stdout.on('data', data => {
        output += data;
        if (output.split('Jali Workbench at').length - 1 === expected) resolve();
      });
      java.once('exit', code => reject(new Error(`Transport exited (${code}): ${stderr}`)));
      java.once('error', reject);
    });
  } finally {
    clearTimeout(deadline);
  }
}

async function stop(java) {
  if (java.exitCode === null && java.signalCode === null) {
    const exited = once(java, 'exit');
    java.kill();
    await exited;
  }
}

function call(port, { tls = false, ca, method = 'GET', headers = {}, path = '/', body, version, servername } = {}) {
  return new Promise((resolve, reject) => {
    const send = tls ? httpsRequest : httpRequest;
    const req = send({
      hostname: '127.0.0.1', port, method, headers, path, ca, agent: false, servername,
      ...(version ? { minVersion: version, maxVersion: version } : {})
    }, res => {
      const chunks = [];
      res.on('data', chunk => chunks.push(chunk));
      res.once('error', reject);
      res.on('end', () => resolve({
        status: res.statusCode, headers: res.headers, data: Buffer.concat(chunks)
      }));
    });
    req.setTimeout(4000, () => req.destroy(new Error('Timed out waiting for the loopback fixture')));
    req.once('error', reject);
    req.end(body);
  });
}

try {
  keytool('-genkeypair', '-storetype', 'PKCS12', '-keystore', keystore,
    '-storepass:env', 'JALI_TLS_STORE_PASSWORD', '-alias', 'test', '-dname', 'CN=localhost',
    '-keyalg', 'RSA', '-keysize', '2048', '-validity', '2', '-ext', 'SAN=ip:127.0.0.1,dns:localhost', '-noprompt');
  keytool('-exportcert', '-rfc', '-keystore', keystore, '-storepass:env', 'JALI_TLS_STORE_PASSWORD',
    '-alias', 'test', '-file', certificate);
  const ca = readFileSync(certificate);
  const upstream = await listen(backend);
  const http = await freePort();
  let https = await freePort();
  while (http === https) https = await freePort();

  const first = run('http', http, https, upstream, { ...env, JALI_TLS_STORE_PASSWORD: '' });
  await started(first, 1);
  assert.equal((await call(http)).status, 200);
  await assert.rejects(call(https, { tls: true, ca }), { code: 'ECONNREFUSED' });
  await stop(first);

  const second = run('https', http, https, upstream);
  await started(second, 1);
  await assert.rejects(call(http), { code: 'ECONNREFUSED' });
  for (const version of ['TLSv1.2', 'TLSv1.3']) {
    assert.equal((await call(https, { tls: true, ca, version })).status, 200);
  }
  await assert.rejects(call(https, { tls: true }), { code: 'DEPTH_ZERO_SELF_SIGNED_CERT' });
  await assert.rejects(call(https));
  await stop(second);

  const third = run('both', http, https, upstream);
  await started(third, 2);
  const secure = { tls: true, ca };
  const plainCookie = (await call(http, { path: '/login' })).headers['set-cookie'][0];
  const secureCookie = (await call(https, { ...secure, path: '/login' })).headers['set-cookie'][0];
  assert.match(plainCookie, /^jali_session=/);
  assert.match(secureCookie, /^__Host-jali_tls_session=.+; Path=\/; Secure; HttpOnly; SameSite=Strict$/);
  const json = reply => JSON.parse(reply.data);
  assert.equal(json(await call(https, { ...secure, headers: { Cookie: plainCookie.split(';')[0] } })).cookie, undefined);
  assert.equal(json(await call(http, { headers: { Cookie: secureCookie.split(';')[0] } })).cookie, undefined);
  assert.equal(json(await call(https, { ...secure, headers: { Cookie: secureCookie.split(';')[0] } })).cookie,
    `jali_session=${fixtureToken}`);
  const cleared = (await call(https, { ...secure, path: '/logout' })).headers['set-cookie'][0];
  assert.match(cleared, /^__Host-jali_tls_session=;.*Max-Age=0$/);
  const origin = `https://127.0.0.1:${https}`;
  const body = '{"action":"save"}';
  const settings = json(await call(https, { ...secure, method: 'POST', body, headers: {
    'Content-Type': 'application/json', Origin: origin, 'Sec-Fetch-Site': 'same-origin', 'X-Forwarded-Host': 'example.test'
  } }));
  assert.deepEqual(settings, { method: 'POST', host: `127.0.0.1:${upstream}`,
    origin: `http://127.0.0.1:${upstream}`, body });
  const requestsBeforeDenials = backendCount;
  assert.equal((await call(https, { ...secure, method: 'POST', headers: { Origin: `http://127.0.0.1:${http}` } })).status, 403);
  assert.equal((await call(https, { ...secure, method: 'POST' })).status, 403);
  assert.equal((await call(https, { ...secure, servername: 'localhost', headers: { Host: 'elsewhere.test' } })).status, 403);
  assert.equal(backendCount, requestsBeforeDenials);
  assert.equal((await call(https, { ...secure, path: '/redirect' })).headers.location, origin + '/workbench');
  assert.equal((await call(https, secure)).headers['content-security-policy'], `img-src ${origin};`);
  assert.deepEqual((await call(https, { ...secure, path: '/template' })).data, Buffer.from([0, 128, 255, 13, 10]));
  await stop(third);

  const bad = run('both', http, https, upstream, { ...env, JALI_TLS_STORE_PASSWORD: 'wrong-test-password' });
  const [status] = await once(bad, 'exit');
  assert.notEqual(status, 0);
  await assert.rejects(call(http), { code: 'ECONNREFUSED' });
  const occupied = createServer();
  const occupiedPort = await listen(occupied);
  try {
    const collision = run('both', http, occupiedPort, upstream);
    const [collisionStatus] = await once(collision, 'exit');
    assert.notEqual(collisionStatus, 0);
    await assert.rejects(call(http), { code: 'ECONNREFUSED' });
  } finally {
    await new Promise(resolve => occupied.close(resolve));
  }
  console.log('PASS all listener modes, TLS 1.2/1.3, certificate trust, origin checks, cookie isolation, and fail-closed startup.');
} finally {
  await Promise.all([...children].map(stop));
  if (backend.listening) await new Promise(resolve => backend.close(resolve));
  rmSync(keystore, { force: true });
  rmSync(certificate, { force: true });
  rmdirSync(fixturePath);
}
