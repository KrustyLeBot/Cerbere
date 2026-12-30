'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('fs');
const os = require('os');
const path = require('path');
const http = require('http');
const { WebSocketServer } = require('ws');
const { Previews } = require('../src/previews');
const { Neolink } = require('../src/neolink');
const { Library } = require('../src/library');
const { Htpasswd } = require('../src/htpasswd');
const { startApi } = require('../src/api');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const tmp = () => fs.mkdtempSync(path.join(os.tmpdir(), 'rlb-prev-'));
const jpeg = (n) => Buffer.from([0xff, 0xd8, n]);

test('kept across a restart, coalesced, skipped in privacy mode, a failure keeps the last one', async () => {
  const dir = path.join(tmp(), 'previews');
  let calls = 0;
  let dark = false;
  let fail = false;
  const neolink = {
    async snapshot() {
      calls += 1;
      await sleep(5);
      if (fail) throw new Error('camera is asleep');
      return { time: 1700000000000 + calls, jpeg: jpeg(calls) };
    },
  };
  const p = new Previews({ neolink, dir, skip: () => dark });
  await Promise.all([p.capture('Mes Chats'), p.capture('Mes Chats')]);
  assert.equal(calls, 1);
  dark = true;
  await p.capture('Mes Chats');
  assert.equal(calls, 1);
  dark = false;
  fail = true;
  await p.capture('Mes Chats');
  const again = new Previews({ dir }).get('Mes Chats');
  assert.deepEqual(again.jpeg, jpeg(1));
  assert.ok(Math.abs(again.time - 1700000000001) <= 1);
});

test('the list shows the newest of the feed picture and the detection photo', async () => {
  // neolink: camera "Chats" sleeps until a stream opens; a still never wakes it
  const state = { awake: false, streams: 0, open: 0, shots: 0 };
  const server = http.createServer((req, res) => {
    const json = (status, data) => { res.writeHead(status, { 'Content-Type': 'application/json' }); res.end(JSON.stringify(data)); };
    if (req.url.startsWith('/api/cameras/Chats/snapshot.jpg')) {
      if (!state.awake) return json(503, { error: 'camera is asleep' });
      state.shots += 1;
      res.writeHead(200, { 'Content-Type': 'image/jpeg', 'X-Snapshot-Age': '0' });
      return res.end(jpeg(state.shots));
    }
    if (req.url === '/api/cameras/Chats/battery') return state.awake ? json(200, { batteryPercent: 90 }) : json(503, { error: 'asleep' });
    if (req.url === '/api/cameras') return json(200, [{ name: 'Chats', online: state.awake }]);
    return json(404, {});
  });
  const wss = new WebSocketServer({ server });
  wss.on('connection', (ws) => {
    state.streams += 1; state.open += 1; state.awake = true;
    ws.on('close', () => { state.open -= 1; });
    ws.send(JSON.stringify({ type: 'init' }));
    ws.send(Buffer.from([1]), { binary: true });
  });
  await new Promise((r) => server.listen(0, r));

  const neolink = new Neolink({ url: `http://127.0.0.1:${server.address().port}` });
  const root = tmp();
  const library = new Library({ root, settleMs: 0 });
  library.start();
  library.setKnown(['Chats']);
  const previews = new Previews({ neolink, settleMs: 20, everyMs: 60000 });
  neolink.onAwake = (c) => previews.onAwake(c);
  const api = await startApi({ port: 0, htpasswd: new Htpasswd('/nope', { user: 'u', password: 'p' }), library, version: 't', neolink, previews });
  const headers = { Authorization: `Basic ${Buffer.from('u:p').toString('base64')}` };
  const base = `http://127.0.0.1:${api.port}`;
  const cam = async () => (await (await fetch(`${base}/api/cameras`, { headers })).json()).cameras[0];

  await previews.capture('Chats');
  assert.equal((await cam()).snapshot, null);
  assert.equal(state.streams, 0, 'never woken for a picture');

  // the health check wakes it: the picture is taken before the stream is let go
  await neolink.health('Chats');
  assert.equal(state.open, 1);
  await sleep(100);
  assert.equal(state.open, 0);
  const shown = await cam();
  assert.match(shown.snapshot, /^\/api\/cameras\/Chats\/preview\.jpg\?t=\d+$/);
  const image = await fetch(base + shown.snapshot, { headers });
  assert.equal(image.headers.get('content-type'), 'image/jpeg');
  assert.deepEqual(Buffer.from(await image.arrayBuffer()), jpeg(1));
  assert.equal((await fetch(base + shown.snapshot)).status, 401);

  // a live view: one after it starts, one when it closes
  const ctrl = new AbortController();
  const live = await fetch(`${base}/api/cameras/Chats/live.mp4`, { headers, signal: ctrl.signal });
  await live.body.getReader().read();
  await sleep(80);
  assert.equal(state.shots, 2);
  ctrl.abort();
  await sleep(80);
  assert.equal(state.shots, 3);

  // a newer detection wins, an older one does not
  const dir = path.join(root, 'Chats', '2026-12-30');
  fs.mkdirSync(dir, { recursive: true });
  const photo = path.join(dir, 'C_00_20261230100000.jpg');
  fs.writeFileSync(photo, 'x');
  const at = (ms) => { fs.utimesSync(photo, ms / 1000, ms / 1000); library.files.clear(); library.dirs.clear(); library.poll(true); };
  at(Date.now() - 86400000);
  assert.match((await cam()).snapshot, /preview\.jpg/);
  at(Date.now() + 5000);
  assert.match((await cam()).snapshot, /^\/media\/Chats\//);

  library.stop();
  await api.close();
  wss.close();
  server.closeAllConnections();
  server.close();
});
