import { InvalidReviewError, languages, levels } from './review.mjs';

const topics = {
  introductions: 'introductions',
  travel: 'travel',
  dining: 'cafés and restaurants',
  shopping: 'shopping',
  work_study: 'work and study',
};

const translateSchema = {
  type: 'object',
  properties: {
    translation: { type: 'string' },
  },
  required: ['translation'],
  additionalProperties: false,
};

const hintSchema = {
  type: 'object',
  properties: {
    hint: { type: 'string' },
    translation: { type: 'string' },
  },
  required: ['hint', 'translation'],
  additionalProperties: false,
};

export function buildTranslateRequest({ language, text, context = '' }) {
  if (!Object.hasOwn(languages, language) || typeof text !== 'string' || !text.trim() ||
      Buffer.byteLength(text) > 2048 || typeof context !== 'string' || Buffer.byteLength(context) > 4096) {
    throw new Error('Invalid translate request');
  }
  const instruction =
    `Translate the selected ${languages[language]} word or sentence into natural, concise Russian. ` +
    'Use the provided context only to pick the right meaning. Return only the translation in JSON.';
  const payload = context.trim()
    ? `Context: ${context.trim()}\nTranslate: ${text.trim()}`
    : `Translate: ${text.trim()}`;
  return {
    systemInstruction: { parts: [{ text: instruction }] },
    contents: [{ role: 'user', parts: [{ text: payload }] }],
    generationConfig: {
      maxOutputTokens: 256,
      responseMimeType: 'application/json',
      responseJsonSchema: translateSchema,
    },
  };
}

export function parseTranslation(raw) {
  let parsed;
  try {
    parsed = JSON.parse(raw);
  } catch {
    throw new InvalidReviewError('Malformed translation JSON');
  }
  if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed) ||
      typeof parsed.translation !== 'string' || !parsed.translation.trim()) {
    throw new InvalidReviewError('Invalid translation payload');
  }
  return { translation: parsed.translation.trim() };
}

export function buildHintRequest({ language, level, topic, messages = [] }) {
  if (!Object.hasOwn(languages, language) || !levels.has(level) || !Object.hasOwn(topics, topic) ||
      !Array.isArray(messages) || messages.length > 10 ||
      messages.some((m) => (m?.role !== 'user' && m?.role !== 'model') ||
        typeof m.text !== 'string' || !m.text.trim() || Buffer.byteLength(m.text) > 4096)) {
    throw new Error('Invalid hint request');
  }
  const instruction =
    `Suggest one short, natural reply in ${languages[language]} for a learner at CEFR level ${level} ` +
    `practising the topic "${topics[topic]}". Also provide a brief Russian translation of the suggested reply. ` +
    'Return JSON with fields "hint" and "translation".';
  const transcript = messages.length === 0
    ? 'The conversation has not started yet. Suggest a natural opening line.'
    : messages.map((m) => `${m.role === 'user' ? 'Learner' : 'Partner'}: ${m.text}`).join('\n');
  return {
    systemInstruction: { parts: [{ text: instruction }] },
    contents: [{ role: 'user', parts: [{ text: transcript }] }],
    generationConfig: {
      maxOutputTokens: 256,
      responseMimeType: 'application/json',
      responseJsonSchema: hintSchema,
    },
  };
}

export function parseHint(raw) {
  let parsed;
  try {
    parsed = JSON.parse(raw);
  } catch {
    throw new InvalidReviewError('Malformed hint JSON');
  }
  if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed) ||
      typeof parsed.hint !== 'string' || !parsed.hint.trim() ||
      typeof parsed.translation !== 'string' || !parsed.translation.trim()) {
    throw new InvalidReviewError('Invalid hint payload');
  }
  return { hint: parsed.hint.trim(), translation: parsed.translation.trim() };
}
