import assert from 'node:assert/strict';
import test from 'node:test';
import { buildReviewRequest, InvalidReviewError, parseReview } from './review.mjs';
import { createProxy } from './server.mjs';

const transcript = {
  language: 'en',
  level: 'A2',
  totalTurns: 2,
  turns: [
    { id: '1', message: 'I goed home.', answer: 'Where did you go after that?' },
    { id: '2', message: 'I stayed home.', answer: null },
  ],
};
const exampleError = {
  turnId: '1',
  original: 'goed',
  correction: 'went',
  explanation: 'У глагола go неправильная форма прошедшего времени.',
};
const { learnerTurns } = buildReviewRequest(transcript);
const result = (...errors) => JSON.stringify({ errors });

test('review prompt preserves the selected language and CEFR level and requests JSON schema', () => {
  const { request } = buildReviewRequest({ ...transcript, language: 'de', level: 'B2' });
  assert.match(request.systemInstruction.parts[0].text, /German at CEFR level B2/);
  assert.equal(request.generationConfig.responseMimeType, 'application/json');
  assert.deepEqual(request.generationConfig.responseJsonSchema.properties.errors.items.required,
    ['turnId', 'original', 'correction', 'explanation']);
});

test('review prompt labels assistant as context and keeps a learner turn without an answer', () => {
  const { request } = buildReviewRequest(transcript);
  assert.match(request.systemInstruction.parts[0].text, /Evaluate only learner messages/);
  assert.deepEqual(JSON.parse(request.contents[0].parts[0].text), [
    { speaker: 'learner', turnId: '1', text: 'I goed home.' },
    { speaker: 'assistant', text: 'Where did you go after that?' },
    { speaker: 'learner', turnId: '2', text: 'I stayed home.' },
  ]);
});

test('long reviews preserve recent whole turns and flag omitted transcript', () => {
  const turns = Array.from({ length: 10 }, (_, index) => ({
    id: String(index + 1), message: 'x'.repeat(2000), answer: 'y'.repeat(2000),
  }));
  const { request, learnerTurns, partial } = buildReviewRequest({ ...transcript, turns, totalTurns: turns.length });
  assert.equal(partial, true);
  assert.equal(learnerTurns.has('1'), false);
  assert.equal(learnerTurns.has('10'), true);
  assert.ok(Buffer.byteLength(JSON.stringify(request)) <= 24 * 1024);
});

test('accepts a complete correction grounded in the learner source', () => {
  assert.deepEqual(parseReview(result(exampleError), learnerTurns), [exampleError]);
});

test('accepts an empty error list as a successful review', () => {
  assert.deepEqual(parseReview(result(), learnerTurns), []);
});

test('rejects malformed or truncated JSON', () => {
  assert.throws(() => parseReview('{"errors":[', learnerTurns), InvalidReviewError);
});

test('rejects the entire response if one error has a missing or blank field', () => {
  assert.throws(() => parseReview(result(exampleError, { ...exampleError, explanation: undefined }), learnerTurns),
    InvalidReviewError);
  assert.throws(() => parseReview(result({ ...exampleError, correction: '  ' }), learnerTurns), InvalidReviewError);
});

test('rejects fabricated turn IDs and excerpts taken only from the assistant', () => {
  assert.throws(() => parseReview(result({ ...exampleError, turnId: '999' }), learnerTurns), InvalidReviewError);
  assert.throws(() => parseReview(result({ ...exampleError, original: 'Where did you go' }), learnerTurns),
    InvalidReviewError);
});

test('review route returns no partial errors and shares the dialogue request limit', async (t) => {
  let reviewCalls = 0;
  const server = createProxy({
    users: [['student', 'test-token']],
    review: async () => ++reviewCalls === 1 ? result(exampleError, { turnId: '2' }) : result(),
    stream: async function* () { yield 'Hi'; },
  });
  t.after(() => server.close());
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const post = (path, body) => fetch(`http://127.0.0.1:${server.address().port}/v1/${path}`, {
    method: 'POST',
    headers: { authorization: 'Bearer test-token' },
    body: JSON.stringify(body),
  });
  const invalid = await post('review', transcript);
  assert.equal(invalid.status, 502);
  assert.deepEqual(await invalid.json(), { code: 'invalid_review' });
  const empty = await post('review', transcript);
  assert.deepEqual(await empty.json(), { errors: [], partial: false });
  for (let index = 0; index < 3; index++) {
    const response = await post('dialogue', {
      language: 'en', level: 'A2', topic: 'travel', messages: [{ role: 'user', text: 'Hello' }],
    });
    assert.equal(response.status, 200);
    await response.text();
  }
  const limited = await post('review', transcript);
  assert.equal(limited.status, 429);
  assert.equal(reviewCalls, 2);
});
