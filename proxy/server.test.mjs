import assert from 'node:assert/strict';
import test from 'node:test';
import { buildRequest, createProxy } from './server.mjs';

const request = {
  language: 'es',
  level: 'B2',
  topic: 'travel',
  messages: [{ role: 'user', text: 'Hola' }],
};

test('keeps the newest question and drops whole earlier exchanges within the budget', () => {
  const pair = [
    { role: 'user', text: 'a'.repeat(7000) },
    { role: 'model', text: 'b'.repeat(7000) },
  ];
  const prompt = buildRequest({ ...request, messages: [...pair, ...pair, ...request.messages] });
  assert.match(prompt.systemInstruction.parts[0].text, /Spanish.*B2.*travel/);
  assert.deepEqual(prompt.contents.map(({ role }) => role), ['user', 'model', 'user']);
  assert.equal(prompt.contents.at(-1).parts[0].text, 'Hola');
  assert.ok(Buffer.byteLength(JSON.stringify(prompt)) <= 16 * 1024);
});

test('limits each authenticated user before invoking the upstream stream', async (t) => {
  let upstreamCalls = 0;
  let now = 100_000;
  const server = createProxy({
    users: [['one', 'first-test-token'], ['two', 'second-test-token']],
    now: () => now,
    stream: async function* () {
      upstreamCalls++;
      yield 'Ho';
      yield 'la';
    },
  });
  t.after(() => server.close());
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const url = `http://127.0.0.1:${server.address().port}/v1/dialogue`;
  const post = (token) => fetch(url, {
    method: 'POST',
    headers: { authorization: `Bearer ${token}` },
    body: JSON.stringify(request),
  });
  assert.equal((await post('unknown')).status, 401);
  for (let index = 0; index < 5; index++) {
    const response = await post('first-test-token');
    assert.equal(response.status, 200);
    assert.match(await response.text(), /event: delta.*event: delta.*event: done/s);
  }
  const limited = await post('first-test-token');
  assert.equal(limited.status, 429);
  assert.equal(limited.headers.get('retry-after'), '60');
  assert.equal(upstreamCalls, 5);
  await (await post('second-test-token')).text();
  now += 60_000;
  await (await post('first-test-token')).text();
  assert.equal(upstreamCalls, 7);
});

test('streams before completion and aborts upstream when the client disconnects', async (t) => {
  let upstreamAborted;
  const cancelled = new Promise((resolve) => { upstreamAborted = resolve; });
  const server = createProxy({
    users: [['one', 'first-test-token']],
    stream: async function* (_request, signal) {
      try {
        yield 'partial';
        await new Promise((resolve) => {
          if (signal.aborted) resolve();
          else signal.addEventListener('abort', resolve, { once: true });
        });
      } finally {
        upstreamAborted(signal.aborted);
      }
    },
  });
  t.after(() => server.close());
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const url = `http://127.0.0.1:${server.address().port}/v1/dialogue`;
  const controller = new AbortController();
  const response = await fetch(url, {
    method: 'POST',
    headers: { authorization: 'Bearer first-test-token' },
    body: JSON.stringify(request),
    signal: controller.signal,
  });
  const reader = response.body.getReader();
  const first = await reader.read();
  assert.match(new TextDecoder().decode(first.value), /event: delta.*partial/s);
  controller.abort();
  assert.equal(await cancelled, true);
});
