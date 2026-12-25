const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const html = fs.readFileSync(path.join(__dirname, '../services/gateway/src/ui/index.html'), 'utf8');
const script = html.split('<script>')[1].split('</script>')[0];

function dashboard(data) {
  const nodes = new Map();
  for (const [, id] of html.split('<script>')[0].matchAll(/\bid="([^"]+)"/g)) {
    assert.ok(!nodes.has(id), 'Duplicate id ' + id);
    nodes.set(id, { style: { setProperty() {} }, addEventListener() {}, querySelectorAll: () => [] });
  }
  const storage = { getItem: () => null, setItem() {} };
  const context = {
    document: {
      getElementById: id => nodes.get(id),
      querySelectorAll: () => [],
      documentElement: { removeAttribute() {} },
    },
    window: {}, localStorage: storage, sessionStorage: storage,
    fetch: async url => ({ ok: url in data, status: 503, json: async () => data[url] }),
  };
  vm.runInNewContext(script, context);
  return { nodes, refresh: context.loadOverview };
}

test('separates outages from future services and identifies unavailable data', async () => {
  const { nodes, refresh } = dashboard({
    '/metrics': {},
    '/api/v1/system/services': { services: {
      planner: { status: 'down' }, notify: { status: 'degraded' },
      health: { status: 'down' }, ai: { status: 'up' },
    } },
  });
  await refresh();
  assert.equal(nodes.get('svcSummaryText').textContent, '2 aktif · 2 bermasalah · 1 rencana');
  assert.equal(nodes.get('kpiApprovals').textContent, '—');
  assert.equal(nodes.get('ramTotal').textContent, '—');
});

test('empty approval queue and complete memory measurements', async () => {
  const { nodes, refresh } = dashboard({
    '/metrics': {rss_kib: 10240}, '/api/v1/system/services': { services:
      Object.fromEntries(['planner','ai','notify','telemetry','accounts'].map(key => [key,{status:'up',rss_kib:10240}]))
    },
    '/api/v1/ai/approvals': [],
  });
  await refresh();
  assert.equal(nodes.get('kpiApprovals').textContent, 0);
  assert.equal(nodes.get('ramTotal').textContent, '60 MiB');
  assert.equal(nodes.get('ramPct').textContent, '13%');
});
