import test from 'node:test';
import assert from 'node:assert/strict';
import { buildHintRequest, buildTranslateRequest, parseHint, parseTranslation } from './assist.mjs';
import { createProxy } from './server.mjs';

test('translate prompt includes language, text, and optional context', () => {
  const req = buildTranslateRequest({
    language: 'es',
    text: 'cuenta',
    context: 'La cuenta, por favor.',
  });
  assert.match(req.systemInstruction.parts[0].text, /Spanish/);
  assert.match(req.contents[0].parts[0].text, /La cuenta, por favor\./);
  assert.match(req.contents[0].parts[0].text, /cuenta/);
  assert.equal(req.generationConfig.responseMimeType, 'application/json');
});

test('parseTranslation accepts valid JSON and rejects blank translation', () => {
  assert.deepEqual(parseTranslation('{"translation":"счёт"}'), { translation: 'счёт' });
  assert.throws(() => parseTranslation('{"translation":"   "}'));
  assert.throws(() => parseTranslation('{bad'));
});

test('hint prompt works for empty conversation and ongoing conversation', () => {
  const opening = buildHintRequest({ language: 'en', level: 'A2', topic: 'travel', messages: [] });
  assert.match(opening.systemInstruction.parts[0].text, /English/);
  assert.match(opening.systemInstruction.parts[0].text, /A2/);
  assert.match(opening.contents[0].parts[0].text, /opening line/i);

  const ongoing = buildHintRequest({
    language: 'de',
    level: 'B1',
    topic: 'dining',
    messages: [{ role: 'model', text: 'Was möchten Sie bestellen?' }],
  });
  assert.match(ongoing.contents[0].parts[0].text, /Partner: Was möchten Sie bestellen\?/);
});

test('parseHint validates both hint and translation fields', () => {
  assert.deepEqual(
    parseHint('{"hint":"Ich nehme einen Kaffee.","translation":"Я возьму кофе."}'),
    { hint: 'Ich nehme einen Kaffee.', translation: 'Я возьму кофе.' },
  );
  assert.throws(() => parseHint('{"hint":"Only hint"}'));
});

test('proxy serves /v1/translate and /v1/hint with auth', async () => {
  const server = createProxy({
    users: [['learner', 'token_12345678901234567890']],
    stream: async function* () { yield 'unused'; },
    review: async (req) => {
      if (req.systemInstruction.parts[0].text.includes('Translate')) {
        return JSON.stringify({ translation: 'привет' });
      }
      return JSON.stringify({ hint: 'Hello, how are you?', translation: 'Привет, как дела?' });
    },
  });
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const { port } = server.address();
  try {
    const tr = await fetch(`http://127.0.0.1:${port}/v1/translate`, {
      method: 'POST',
      headers: {
        authorization: 'Bearer token_12345678901234567890',
        'content-type': 'application/json',
      },
      body: JSON.stringify({ language: 'en', text: 'hello' }),
    });
    assert.equal(tr.status, 200);
    assert.deepEqual(await tr.json(), { translation: 'привет' });

    const hi = await fetch(`http://127.0.0.1:${port}/v1/hint`, {
      method: 'POST',
      headers: {
        authorization: 'Bearer token_12345678901234567890',
        'content-type': 'application/json',
      },
      body: JSON.stringify({ language: 'en', level: 'A1', topic: 'introductions', messages: [] }),
    });
    assert.equal(hi.status, 200);
    assert.deepEqual(await hi.json(), { hint: 'Hello, how are you?', translation: 'Привет, как дела?' });
  } finally {
    server.close();
  }
});
