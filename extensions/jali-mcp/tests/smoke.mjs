import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { createServer } from 'node:http';
import { once } from 'node:events';
import { mkdtemp, rmdir, unlink, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';

const jar = process.argv[2] ?? fileURLToPath(new URL('../target/jali-mcp.jar', import.meta.url));
const token = 'u'.repeat(43);
const projectPath = '/api/projects/DEMO';
const requests = [];
const server = createServer((request, response) => {
  const route = new URL(request.url, 'http://127.0.0.1');
  requests.push([request.method, route.pathname]);
  response.setHeader('Content-Type', 'application/json; charset=UTF-8');
  if (request.headers.cookie !== 'jali_session=' + token) {
    response.writeHead(401).end(JSON.stringify({ error: 'unauthorized' }));
    return;
  }
  if (route.pathname === projectPath) {
    response.end(JSON.stringify({
      project: { code: 'DEMO', name: 'Fixture ' + token, password: 'fixture-secret' },
    }));
  } else if (route.pathname === projectPath + '/dependencies') {
    const blocked = requests.filter((entry) => entry[1] === route.pathname).length === 1;
    if (blocked) {
      response.writeHead(403).end(JSON.stringify({ message: 'fixture detail ' + token }));
    } else {
      response.end(JSON.stringify({ data: 'x'.repeat(550_000) }));
    }
  } else if (route.pathname === projectPath + '/files/upload' && request.method === 'POST') {
    assert.equal(request.headers.origin, 'http://127.0.0.1:' + server.address().port);
    assert.equal(route.searchParams.get('overwrite'), 'false');
    assert.match(route.searchParams.get('path'), /^writable\/mcp-drafts\/Memo-[0-9a-f-]{36}\.txt$/);
    const chunks = [];
    request.on('data', (chunk) => chunks.push(chunk));
    request.on('end', () => {
      assert.equal(Buffer.concat(chunks).toString(), 'Disposable draft');
      response.end(JSON.stringify({ success: true, path: route.searchParams.get('path'), sizeBytes: 16 }));
    });
  } else {
    response.writeHead(404).end(JSON.stringify({ error: 'not_found' }));
  }
});

server.listen(0, '127.0.0.1');
await once(server, 'listening');
const directory = await mkdtemp(join(tmpdir(), 'jali-mcp-smoke-'));
const profiles = [];
const env = { ...process.env, JALI_MCP_FIXTURE_TOKEN: token };
const initialize = { jsonrpc: '2.0', id: 1, method: 'initialize',
  params: { protocolVersion: '2025-06-18', capabilities: {}, clientInfo: { name: 'smoke', version: '1' } } };
const initialized = { jsonrpc: '2.0', method: 'notifications/initialized' };
const list = (id) => ({ jsonrpc: '2.0', id, method: 'tools/list' });
const call = (id, name, args = {}) => ({ jsonrpc: '2.0', id, method: 'tools/call', params: { name, arguments: args } });
const resultJson = (response) => JSON.parse(response.result.content[0].text);

async function run(profile, policy, messages) {
  const file = join(directory, profile + '.json');
  profiles.push(file);
  await writeFile(file, JSON.stringify({
    baseUrl: 'http://127.0.0.1:' + server.address().port,
    sessionTokenEnv: 'JALI_MCP_FIXTURE_TOKEN',
    ...policy,
  }), { flag: 'wx', mode: 0o600 });
  const child = spawn('java', ['-jar', jar, '--policy-dir', directory, '--profile', profile],
    { env, stdio: ['pipe', 'pipe', 'pipe'] });
  let output = '';
  let diagnostics = '';
  child.stdout.setEncoding('utf8').on('data', (chunk) => { output += chunk; });
  child.stderr.setEncoding('utf8').on('data', (chunk) => { diagnostics += chunk; });
  const timeout = setTimeout(() => child.kill(), 15_000);
  try {
    child.stdin.end(messages.map((message) => typeof message === 'string' ? message : JSON.stringify(message)).join('\n') + '\n');
    const [exitCode] = await once(child, 'close');
    assert.equal(exitCode, 0, diagnostics);
    assert.equal(diagnostics, '');
    assert.equal(output.includes(token), false, 'Raw session token remained private');
    return Object.fromEntries(output.trim().split('\n').map((line) => {
      const response = JSON.parse(line);
      return [response.id, response];
    }));
  } finally {
    clearTimeout(timeout);
  }
}

try {
  const denyAll = await run('deny-all', {}, [
    list(0), initialize, initialized, list(2), call(3, 'jali_project', { projectCode: 'DEMO' }),
  ]);
  assert.equal(denyAll[0].error.code, -32002);
  assert.equal(denyAll[1].result.protocolVersion, '2025-06-18');
  assert.deepEqual(denyAll[2].result.tools, []);
  assert.equal(denyAll[3].result.isError, true);
  assert.deepEqual(requests, []);

  const restricted = await run('restricted', {
    allowedTools: ['jali_project', 'jali_dependencies', 'jali_draft_create', 'jali_security_settings'],
    deniedTools: ['jali_security_settings'],
    allowedProjects: ['demo'],
  }, [
    initialize, initialized, list(2),
    call(3, 'jali_project', { projectCode: 'OTHER' }),
    call(4, 'jali_security_settings'),
    call(5, 'jali_draft_create', { projectCode: 'DEMO', name: 'Memo', text: 'Disposable draft' }),
    call(6, 'jali_project', { projectCode: 'DEMO', unexpected: 'field' }),
    call(7, 'jali_project', { projectCode: 'DEMO' }),
    call(8, 'jali_dependencies', { projectCode: 'DEMO' }),
    call(9, 'jali_dependencies', { projectCode: 'DEMO' }),
    '{"broken":',
    { jsonrpc: '2.0', id: 10, method: 'ping' },
  ]);
  assert.deepEqual(restricted[2].result.tools.map((tool) => tool.name), ['jali_project', 'jali_dependencies']);
  for (const id of [3, 4, 5, 6, 8, 9]) assert.equal(restricted[id].result.isError, true);
  assert.deepEqual(resultJson(restricted[7]), { code: 'DEMO', name: 'Fixture [redacted]' });
  assert.equal(restricted[8].result.content[0].text, 'Jali denied access for this Workbench account.');
  assert.equal(restricted.null.error.code, -32700);
  assert.deepEqual(restricted[10].result, {});
  assert.deepEqual(requests, [
    ['GET', projectPath], ['GET', projectPath + '/dependencies'], ['GET', projectPath + '/dependencies'],
  ]);

  const draft = await run('drafts', {
    allowedTools: ['jali_draft_create'], allowedProjects: ['DEMO'], allowWrites: true,
  }, [
    initialize, initialized, list(2),
    call(3, 'jali_draft_create', { projectCode: 'DEMO', name: 'Memo', text: 'Disposable draft' }),
  ]);
  assert.equal(draft[2].result.tools[0].annotations.readOnlyHint, false);
  assert.equal(resultJson(draft[3]).success, true);
  assert.deepEqual(requests.at(-1), ['POST', projectPath + '/files/upload']);
  console.log('Jali MCP stdio, deny-by-default, project scope, response limits, credential redaction, and draft write checks passed.');
} finally {
  server.close();
  for (const profile of profiles) await unlink(profile);
  await rmdir(directory);
}
