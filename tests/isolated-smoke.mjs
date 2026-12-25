// Run against compiled binaries with disposable local data and no provider credentials.
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { randomBytes } from 'node:crypto';
import { once } from 'node:events';
import { mkdtemp, writeFile, rm } from 'node:fs/promises';
import { createServer } from 'node:net';
import { tmpdir } from 'node:os';
import { join, resolve } from 'node:path';
import { setTimeout as delay } from 'node:timers/promises';

const bin = resolve(process.argv[2] || 'target/release');
const names = ['gateway', 'planner', 'notify', 'telemetry', 'accounts', 'ai'];
const cwd = await mkdtemp(join(tmpdir(), 'eeaao-smoke-'));
const children = [];
const reservations = [];
const secret = () => randomBytes(32).toString('hex');
const env = {
  SystemRoot: process.env.SystemRoot, PATH: process.env.PATH, TEMP: tmpdir(),
  EEAAO_CONFIG: join(cwd, 'test.toml'), EEAAO_DATA_DIR: cwd,
  EEAAO_PRODUCTION: '1', EEAAO_ALLOWED_ORIGINS: 'https://test.example.org',
  EEAAO_ALLOW_REGISTRATION: 'true', EEAAO_INVITE_CODE: secret(),
  EEAAO_ADMIN_USERNAME: 'testadmin', EEAAO_ADMIN_PASSWORD: secret(), EEAAO_NTFY_ENABLED: 'false',
  EEAAO_MASTER_KEY: secret(), EEAAO_JWT_SECRET: secret(), EEAAO_INTERNAL_TOKEN: secret(),
  EEAAO_NTFY_BASE_URL: 'http://127.0.0.1:1', EEAAO_AI_BASE_URL: 'http://127.0.0.1:1',
};

try {
  const addresses = {};
  for (const name of [...names, 'health', 'spotify', 'iot', 'social']) {
    const server = createServer();
    reservations.push(server);
    server.listen(0, '127.0.0.1');
    await once(server, 'listening');
    addresses[name] = '127.0.0.1:' + server.address().port;
  }
  const bindings = Object.entries(addresses).map(([key, value]) => key + '_bind = "' + value + '"');
  await writeFile(env.EEAAO_CONFIG, ['[services]', ...bindings].join('\n'));
  for (const server of reservations) server.close();
  for (const name of names) {
    const exe = 'eeaao-' + name + (process.platform === 'win32' ? '.exe' : '');
    const child = spawn(join(bin, exe), [], { cwd, env, stdio: 'ignore', windowsHide: true });
    await once(child, 'spawn');
    children.push(child);
  }
  const base = 'http://' + addresses.gateway;
  let token;
  async function request(path, body) {
    const headers = { 'Content-Type': 'application/json' };
    if (token) headers.Authorization = 'Bearer ' + token;
    const res = await fetch(base + path, {
      headers, method: body ? 'POST' : 'GET', body: JSON.stringify(body),
      signal: AbortSignal.timeout(10000), redirect: 'error',
    });
    assert.ok(res.ok, path + ' HTTP ' + res.status);
    return res.json();
  }
  await Promise.all(names.map(async (name, i) => {
    for (let attempt = 0; attempt < 100; attempt++) {
      assert.equal(children[i].exitCode, null, name + ' exited early');
      const res = await fetch('http://' + addresses[name] + '/healthz').catch(() => null);
      if (res?.ok) return;
      await delay(100);
    }
    throw Error(name + ' startup timeout');
  }));
  for (const asset of ['/assets/identity.css','/assets/orbit.svg']) {
    assert.ok((await fetch(base + asset)).ok);
  }
  const html = await (await fetch(base)).text();
  assert.ok(html.includes('eeaao_pc_token') && !html.includes('serviceMeter'));
  for (const route of ['/pc', '/ui']) assert.equal(await (await fetch(base + route)).text(), html);
  const admin = await (await fetch(base + '/admin')).text();
  assert.ok(admin.includes('id="serviceMeter"') && !admin.includes('id="registerForm"'));
  token = (await request('/api/v1/auth/login', {
    username: env.EEAAO_ADMIN_USERNAME, password: env.EEAAO_ADMIN_PASSWORD,
  })).access_token;
  assert.ok(token);
  const { services } = await request('/api/v1/system/services');
  if (process.platform === 'linux') {
    const metrics = await request('/metrics');
    const rss = [metrics, ...names.slice(1).map(n => services[n])].map(s => s.rss_kib);
    assert.ok(rss.every(value => value > 0));
    console.log('Linux services RSS (MiB)', rss.reduce((a,b) => a + b,0) / 1024);
  }
  for (const name of names.slice(1)) assert.equal(services[name].status, 'up', name);
  const send = channels => request('/api/v1/notify/send', { title: 'Smoke', body: 'Test', channels });
  const skipped = await send(['fcm', 'web_push', 'ntfy']);
  assert.equal(skipped.ok, false);
  assert.deepEqual(skipped.errors, ['no_available_channel']);
  const mixed = await send(['ws', 'fcm']);
  assert.ok(mixed.ok && mixed.results.includes('ws:sent'));
  await request('/api/v1/planner/tasks');
  await request('/api/v1/ai/approvals');
  const profile = {username:'pcuser', password:secret()};
  await assert.rejects(request('/api/v1/auth/register',profile), /HTTP 403/);
  token = (await request('/api/v1/auth/register', {...profile,invite_code:env.EEAAO_INVITE_CODE})).access_token;
  assert.ok(token);
  assert.equal((await request('/api/v1/auth/me')).role, 'user');
  for (const route of ['/metrics', '/api/v1/system/services', '/api/v1/system/connections',
    '/api/v1/auth/users', '/api/v1/ai/config', '/api/v1/ai/audit']) {
    const response = await fetch(base + route, {headers:{Authorization:'Bearer ' + token}});
    assert.equal(response.status, 403, route);
  }
  for (const tool of ['system.list_connections', 'system.revoke_session']) {
    const response = await fetch(base + '/api/v1/ai/tools/' + tool + '/invoke', {
      method: 'POST',
      headers: { Authorization: 'Bearer ' + token, 'Content-Type': 'application/json' },
      body: JSON.stringify({ arguments: tool.endsWith('revoke_session') ? { session_id: 's1' } : {} }),
    });
    assert.equal(response.status, 403, 'ai tool ' + tool);
  }
  const mcpList = await request('/api/v1/mcp', { jsonrpc: '2.0', id: 1, method: 'tools/list' });
  assert.ok(!mcpList.result.tools.some(t => t.name === 'system.list_connections'));
  for (const requiredTool of ['planner.create_schedule', 'planner.update_schedule', 'planner.delete_schedule',
    'planner.create_alarm', 'planner.snooze_alarm', 'planner.create_goal', 'planner.get_goal_detail', 'planner.update_goal',
    'planner.list_notes', 'planner.create_note', 'planner.update_note', 'planner.delete_note', 'planner.delete_holiday']) {
    assert.ok(mcpList.result.tools.some(t => t.name === requiredTool), 'missing tool ' + requiredTool);
  }
  await request('/api/v1/planner/tasks', {title:'PC smoke'});
  assert.ok((await request('/api/v1/planner/tasks')).some(t => t.title === 'PC smoke'));
  // End-to-end AI tool write verification + Notion-style Goal relational rollup
  const gl = await request('/api/v1/ai/tools/planner.create_goal/invoke', {
    arguments: { title: 'AI Goal Smoke', category: 'Smoke', priority: 'high', status: 'active', progress_mode: 'auto', deadline: '2027-01-10', target_value: 10, current_value: 0, unit: 'kali' },
  });
  assert.equal(gl.result.progress_mode, 'auto');
  assert.equal(gl.result.category, 'Smoke');
  const sch = await request('/api/v1/ai/tools/planner.create_schedule/invoke', {
    arguments: { title: 'AI Rapat Smoke', start_at: '2026-12-26T02:00:00Z', end_at: '2026-12-26T03:00:00Z', rrule: 'FREQ=WEEKLY', goal_id: gl.result.id },
  });
  assert.equal(sch.status, 'executed');
  const alm = await request('/api/v1/ai/tools/planner.create_alarm/invoke', {
    arguments: { title: 'AI Alarm Smoke', trigger_at: '2026-12-27T01:00:00Z', goal_id: gl.result.id },
  });
  assert.equal(alm.status, 'executed');
  const snz = await request('/api/v1/ai/tools/planner.snooze_alarm/invoke', {
    arguments: { id: alm.result.id, minutes: 10 },
  });
  assert.equal(snz.result.snoozed_minutes, 10);
  const td1 = await request('/api/v1/planner/todos', { title: 'Goal Todo Done', goal_id: gl.result.id });
  const tdDoneRes = await fetch(base + '/api/v1/planner/todos/' + td1.id, {
    method: 'PATCH',
    headers: { Authorization: 'Bearer ' + token, 'Content-Type': 'application/json' },
    body: JSON.stringify({ done: true }),
  });
  assert.ok(tdDoneRes.ok, 'PATCH todo done failed');
  const tk1 = await request('/api/v1/planner/tasks', { title: 'Goal Task Open', priority: 'high', goal_id: gl.result.id });
  const nt = await request('/api/v1/ai/tools/planner.create_note/invoke', {
    arguments: { title: 'AI Note Smoke', body: 'Hello FTS5', tags: 'smoke', pinned: true, goal_id: gl.result.id },
  });
  assert.equal(nt.result.pinned, true);
  const gDetail = await request('/api/v1/planner/goals/' + gl.result.id);
  assert.equal(gDetail.goal.todos_done, 1);
  assert.equal(gDetail.goal.todos_total, 1);
  assert.equal(gDetail.goal.tasks_total, 1);
  assert.equal(gDetail.goal.checklist_total, 2);
  assert.equal(gDetail.goal.checklist_done, 1);
  assert.equal(gDetail.goal.progress_pct, 50);
  assert.equal(gDetail.goal.schedules_count, 1);
  assert.equal(gDetail.goal.alarms_count, 1);
  assert.equal(gDetail.goal.notes_count, 1);
  assert.equal(gDetail.todos.length, 1);
  assert.equal(gDetail.tasks.length, 1);
  assert.equal(gDetail.schedules.length, 1);
  assert.equal(gDetail.alarms.length, 1);
  assert.equal(gDetail.notes.length, 1);
  // Default DELETE unlinks children (does not delete them)
  const delUnlink = await fetch(base + '/api/v1/planner/goals/' + gl.result.id, {
    method: 'DELETE',
    headers: { Authorization: 'Bearer ' + token },
  });
  assert.equal(delUnlink.status, 204);
  const remainingTodos = await request('/api/v1/planner/todos');
  assert.ok(remainingTodos.some(t => t.id === td1.id && t.goal_id === null), 'default delete should unlink todo');
  // Cascade DELETE removes linked children
  const gl2 = await request('/api/v1/planner/goals', { title: 'Cascade Goal Smoke', progress_mode: 'auto' });
  const td2 = await request('/api/v1/planner/todos', { title: 'Cascade Todo', goal_id: gl2.id });
  const delCascade = await fetch(base + '/api/v1/planner/goals/' + gl2.id + '?cascade=true', {
    method: 'DELETE',
    headers: { Authorization: 'Bearer ' + token },
  });
  assert.equal(delCascade.status, 204);
  const afterCascadeTodos = await request('/api/v1/planner/todos');
  assert.ok(!afterCascadeTodos.some(t => t.id === td2.id), 'cascade delete should remove linked todo');
  await request('/api/v1/ai/tools/planner.delete_note/invoke', { arguments: { id: nt.result.id } });
  await request('/api/v1/ai/tools/planner.delete_schedule/invoke', { arguments: { id: sch.result.id } });
  await request('/api/v1/ai/tools/planner.delete_alarm/invoke', { arguments: { id: alm.result.id } });
  await fetch(base + '/api/v1/planner/todos/' + td1.id, { method: 'DELETE', headers: { Authorization: 'Bearer ' + token } });
  await fetch(base + '/api/v1/planner/tasks/' + tk1.id, { method: 'DELETE', headers: { Authorization: 'Bearer ' + token } });
  console.log('PASS: admin and PC interfaces, role enforcement, full AI CRUD tools, Notion Goal rollup & cascade');
  console.log('PASS: 6 services, UI, login, service status, skipped and mixed delivery, planner, AI');
} finally {
  for (const server of reservations) if (server.listening) server.close();
  await Promise.all(children.map(async child => {
    if (child.exitCode !== null || child.signalCode !== null) return;
    const stopped = once(child, 'exit');
    child.kill();
    await stopped;
  }));
  await rm(cwd, { recursive: true, maxRetries: 3 });
}
