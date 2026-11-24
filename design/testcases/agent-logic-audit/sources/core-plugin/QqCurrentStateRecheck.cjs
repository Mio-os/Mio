// Non-UI check against the current shipped QQ plugin, with separate JS contexts
// sharing only serialized KV state as the production poll/event isolates do.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const root = path.resolve(__dirname, '../../../../..');
const source = fs.readFileSync(path.join(root, 'design/插件样例/qq_bot/main.js'), 'utf8');
const clone = value => value === undefined ? undefined : JSON.parse(JSON.stringify(value));
const deferred = () => {
  let resolve;
  const promise = new Promise(r => { resolve = r; });
  return { promise, resolve };
};

async function checkInterleaving(legacyState) {
  const enteredSend = deferred();
  const releaseSend = deferred();
  const kv = new Map([
    ['qq_token_v1', { appId: 'local-test', token: 'fake', expiresAt: Date.now() + 3600000 }],
    ['qq_ws_state_v1', {
      sessionId: 'gateway-session', canResume: true, heartbeatIntervalMs: 10000,
      ...(legacyState ? { lastSeq: 1, lastHeartbeatAt: 0 } : {}),
    }],
  ]);
  if (!legacyState) kv.set('qq_ws_seq_v1', 1);
  const calls = [];
  const mio = {
    config: { all: async () => ({ app_id: 'local-test', app_secret: 'fake' }) },
    kv: {
      getJson: async (key, fallback) => clone(kv.has(key) ? kv.get(key) : fallback),
      setJson: async (key, value) => { kv.set(key, clone(value)); },
    },
    ws: {
      status: async () => ({ state: 'open' }),
      send: async (payload) => {
        calls.push(clone(payload));
        enteredSend.resolve();
        await releaseSend.promise;
        return true;
      },
    },
    http: { request: async () => { throw new Error('Unexpected network call'); } },
  };
  const isolate = () => {
    const context = vm.createContext({ mio });
    vm.runInContext(source, context, { filename: 'qq_bot/main.js' });
    return context;
  };
  const poll = vm.runInContext('on_poll()', isolate());
  await enteredSend.promise;
  await vm.runInContext('on_event({type:"ws.message",text:"{\\"op\\":11,\\"s\\":2}"})', isolate());
  releaseSend.resolve();
  await poll;
  assert.equal(kv.get('qq_ws_seq_v1'), 2, 'Poll completion must preserve the newer event sequence');
  assert.ok(kv.get('qq_ws_heartbeat_v1') > 0, 'Heartbeat completion must also be persisted');
  assert.deepEqual(calls, [{ op: 1, d: 1 }]);
  console.log(JSON.stringify({ name: `current QQ source: ${legacyState ? 'legacy state' : 'split-key state'} poll/event interleaving`, result: 'SUCCESS' }));
}

const timeout = setTimeout(() => { console.error('QQ interleaving did not complete'); process.exit(1); }, 10000);
(async () => {
  await checkInterleaving(false);
  await checkInterleaving(true);
})().catch(error => { console.error(error); process.exitCode = 1; }).finally(() => clearTimeout(timeout));
