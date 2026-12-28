import { createServer } from 'node:http';
import { pathToFileURL } from 'node:url';
import { buildReviewRequest, InvalidReviewError, languages, levels, parseReview } from './review.mjs';
import { buildHintRequest, buildTranslateRequest, parseHint, parseTranslation } from './assist.mjs';

const topics = {
  introductions: 'introductions',
  travel: 'travel',
  dining: 'cafés and restaurants',
  shopping: 'shopping',
  work_study: 'work and study',
};
const windowMs = 60_000;
const bodyLimit = 64 * 1024;
const contextLimit = 16 * 1024;

export function buildRequest({ language, level, topic, messages }) {
  if (!Object.hasOwn(languages, language) || !levels.has(level) ||
      !Object.hasOwn(topics, topic) || !Array.isArray(messages) ||
      messages.length === 0 || messages.length > 21 ||
      messages.some((message, index) =>
        message?.role !== (index % 2 === 0 ? 'user' : 'model') ||
        typeof message.text !== 'string' || !message.text.trim() ||
        Buffer.byteLength(message.text) > 8192) || messages.at(-1).role !== 'user') {
    throw new Error('Invalid conversation');
  }
  const instruction =
    `You are a conversation partner for a learner of ${languages[language]} at CEFR level ${level}. ` +
    `Practise the topic "${topics[topic]}". Reply only in ${languages[language]}, ` +
    'use vocabulary appropriate to the level, and keep each turn concise. ' +
    'Respond naturally to the learner and ask one relevant follow-up question.';
  const request = {
    systemInstruction: { parts: [{ text: instruction }] },
    contents: messages.map(({ role, text }) => ({ role, parts: [{ text }] })),
    generationConfig: { maxOutputTokens: 512 },
  };
  while (Buffer.byteLength(JSON.stringify(request)) > contextLimit && request.contents.length > 1) {
    request.contents.splice(0, 2);
  }
  return request;
}

async function geminiFetch(request, method, { apiKey, model, signal }) {
  const response = await fetch(
    `https://generativelanguage.googleapis.com/v1beta/models/${model}:${method}`,
    {
      method: 'POST',
      headers: { 'content-type': 'application/json', 'x-goog-api-key': apiKey },
      body: JSON.stringify(request),
      signal,
    },
  );
  if (!response.ok) {
    await response.body?.cancel();
    throw Object.assign(new Error('Gemini HTTP error'), { status: response.status });
  }
  return response;
}

async function geminiReview(request, options) {
  const response = await geminiFetch(request, 'generateContent', options);
  const result = await response.json();
  const candidate = result.candidates?.[0];
  if (candidate?.finishReason !== 'STOP') throw new InvalidReviewError('Incomplete Gemini review');
  return (candidate.content?.parts ?? []).filter((part) => !part.thought).map((part) => part.text ?? '').join('');
}

async function* geminiStream(request, options) {
  const response = await geminiFetch(request, 'streamGenerateContent?alt=sse', options);
  let buffer = '';
  let data = [];
  let finishReason;
  for await (const chunk of response.body.pipeThrough(new TextDecoderStream())) {
    buffer += chunk;
    let newline;
    while ((newline = buffer.indexOf('\n')) !== -1) {
      const line = buffer.slice(0, newline).replace(/\r$/, '');
      buffer = buffer.slice(newline + 1);
      if (line.startsWith('data:')) data.push(line.slice(5).trimStart());
      if (line !== '' || data.length === 0) continue;
      const event = JSON.parse(data.join('\n'));
      data = [];
      if (event.error || event.promptFeedback?.blockReason) throw new Error('Gemini rejected request');
      const candidate = event.candidates?.[0];
      for (const part of candidate?.content?.parts ?? []) {
        if (typeof part.text === 'string' && part.text && !part.thought) yield part.text;
      }
      finishReason = candidate?.finishReason ?? finishReason;
    }
  }
  if (!['STOP', 'MAX_TOKENS'].includes(finishReason)) throw new Error('Gemini stream did not complete');
}

async function readRequest(req) {
  const chunks = [];
  let bytes = 0;
  for await (const chunk of req.iterator({ destroyOnReturn: false })) {
    bytes += chunk.length;
    if (bytes > bodyLimit) {
      req.resume();
      throw Object.assign(new Error('Request too large'), { status: 413 });
    }
    chunks.push(chunk);
  }
  return JSON.parse(Buffer.concat(chunks).toString('utf8'));
}

function sendJson(res, status, code, headers = {}) {
  res.writeHead(status, { 'content-type': 'application/json', ...headers });
  res.end(JSON.stringify({ code }));
}

export function createProxy({ users, stream, review, now = Date.now }) {
  const byToken = new Map(users.map(([id, token]) => [token, id]));
  const attempts = new Map();
  const active = new Set();
  return createServer(async (req, res) => {
    const isReview = req.url === '/v1/review';
    const isTranslate = req.url === '/v1/translate';
    const isHint = req.url === '/v1/hint';
    const isJsonRoute = isReview || isTranslate || isHint;
    if (req.method !== 'POST' || (isJsonRoute ? !review : req.url !== '/v1/dialogue')) {
      return sendJson(res, 404, 'not_found');
    }
    const token = /^Bearer (\S+)$/.exec(req.headers.authorization ?? '')?.[1];
    const user = byToken.get(token);
    if (user === undefined) return sendJson(res, 401, 'unauthorized');
    let request;
    try {
      const body = await readRequest(req);
      request = isReview ? buildReviewRequest(body) :
        isTranslate ? buildTranslateRequest(body) :
        isHint ? buildHintRequest(body) :
        buildRequest(body);
    } catch (error) {
      return sendJson(res, error.status ?? 400, 'invalid_request');
    }
    if (res.destroyed) return;

    const time = now();
    const recent = (attempts.get(user) ?? []).filter((attempt) => time - attempt < windowMs);
    if (recent.length >= 5) {
      const wait = Math.max(1, Math.ceil((recent[0] + windowMs - time) / 1000));
      return sendJson(res, 429, 'rate_limit', { 'retry-after': wait });
    }
    if (active.has(user)) return sendJson(res, 409, 'already_streaming');
    attempts.set(user, [...recent, time]);
    active.add(user);

    const controller = new AbortController();
    res.once('close', () => controller.abort());
    const timeout = setTimeout(() => controller.abort(), 90_000);
    function event(name, value) {
      res.write(`event: ${name}\ndata: ${JSON.stringify(value)}\n\n`);
    }
    try {
      if (isJsonRoute) {
        const geminiReq = isReview ? request.request : request;
        const text = await review(geminiReq, controller.signal);
        const payload = isReview ? { errors: parseReview(text, request.learnerTurns), partial: request.partial } :
          isTranslate ? parseTranslation(text) :
          parseHint(text);
        if (!res.destroyed) {
          res.writeHead(200, { 'content-type': 'application/json; charset=utf-8', 'cache-control': 'no-store' });
          res.end(JSON.stringify(payload));
        }
        return;
      }
      let receivedText = false;
      res.writeHead(200, {
        'content-type': 'text/event-stream; charset=utf-8',
        'cache-control': 'no-cache, no-transform',
      });
      res.flushHeaders();
      for await (const text of stream(request, controller.signal)) {
        receivedText ||= Boolean(text.trim());
        event('delta', { text });
      }
      if (!receivedText) throw new Error('Empty model response');
      event('done', {});
    } catch (error) {
      console.error(`[proxy] ${req.url} failed:`, error.status ?? error.message);
      if (!res.destroyed) {
        const code = error.status === 429 ? 'gemini_quota' :
          error instanceof InvalidReviewError ? 'invalid_review' : 'upstream_error';
        if (isJsonRoute) sendJson(res, error.status === 429 ? 429 : 502, code);
        else event('error', { code });
      }
    } finally {
      clearTimeout(timeout);
      active.delete(user);
      res.end();
    }
  });
}

function main() {
  const apiKey = process.env.GEMINI_API_KEY?.trim();
  const model = process.env.GEMINI_MODEL?.trim();
  if (!apiKey || !model || !/^[a-z0-9.-]+$/.test(model)) {
    throw new Error('Set GEMINI_API_KEY and GEMINI_MODEL');
  }
  if (process.argv.includes('--probe')) {
    return (async () => {
      const request = { contents: [{ parts: [{ text: 'Reply with OK.' }] }] };
      for await (const _ of geminiStream(request, { apiKey, model, signal: AbortSignal.timeout(30_000) })) {
        // Consume the response without logging generated text.
      }
      console.log('HTTP 200 OK');
    })();
  }
  const users = Object.entries(JSON.parse(process.env.LANGSPEAKER_USERS ?? '{}'));
  if (!users.length || users.some(([id, token]) => !id || typeof token !== 'string' ||
      !/^[A-Za-z0-9_-]{20,}$/.test(token)) ||
      new Set(users.map(([, token]) => token)).size !== users.length) {
    throw new Error('Set LANGSPEAKER_USERS to a JSON object mapping user IDs to distinct access tokens');
  }
  const server = createProxy({
    users,
    stream: (request, signal) => geminiStream(request, { apiKey, model, signal }),
    review: (request, signal) => geminiReview(request, { apiKey, model, signal }),
  });
  server.on('error', () => {
    console.error('Could not bind proxy to 127.0.0.1:8787');
    process.exitCode = 1;
  });
  server.listen(8787, '127.0.0.1', () => console.log('LangSpeaker proxy on 127.0.0.1:8787'));
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  Promise.resolve().then(main).catch((error) => {
    console.error(error.status ? `Gemini HTTP ${error.status}` : 'Proxy startup or probe failed. Check configuration and network.');
    process.exitCode = 1;
  });
}
