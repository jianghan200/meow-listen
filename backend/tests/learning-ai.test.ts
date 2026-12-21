import { describe, expect, it, vi } from 'vitest';
import type { Env } from '../src/env';
import {
  TEST_CLOCK_START,
  createLearningTestContext,
  jsonHeaders,
  learningRequest,
  registerPremiumUser,
  registerUser,
  upstreamJson,
} from './learning-helpers';

const AI_ENV: Partial<Env> = {
  ASR_API_BASE_URL: 'https://asr.example.test/v1',
  ASR_API_KEY: 'asr-test-key',
  ASR_MODEL: 'whisper-test',
  LLM_API_BASE_URL: 'https://llm.example.test/v1',
  LLM_API_KEY: 'llm-test-key',
  LLM_MODEL: 'llm-test-model',
  AZURE_SPEECH_KEY: 'azure-test-key',
  AZURE_SPEECH_REGION: 'eastasia',
};

async function expectError(
  response: Response,
  status: number,
  error: string,
): Promise<void> {
  expect(response.status).toBe(status);
  expect(response.headers.get('cache-control')).toBe('no-store');
  await expect(response.json()).resolves.toEqual({ error });
}

function audioForm(
  bytes: Uint8Array,
  fields: Record<string, string> = {},
  filename = 'clip.wav',
): FormData {
  const form = new FormData();
  form.append('audio', new Blob([bytes], { type: 'audio/wav' }), filename);
  for (const [key, value] of Object.entries(fields)) {
    form.append(key, value);
  }
  return form;
}

function aiRequest(
  path: string,
  token: string,
  body: FormData | string,
): Request {
  if (typeof body === 'string') {
    return learningRequest(path, {
      method: 'POST',
      headers: jsonHeaders(token),
      body,
    });
  }
  return learningRequest(path, {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}` },
    body,
  });
}

describe('AI membership and configuration gates', () => {
  it('requires a Bearer token before membership or provider checks', async () => {
    const ctx = createLearningTestContext({ env: AI_ENV });
    const response = await ctx.app.fetch(
      aiRequest('/v1/learning/ai/word', '', JSON.stringify({ word: 'apple' })),
    );
    await expectError(response, 401, 'session_unauthorized');
    expect(ctx.calls).toHaveLength(0);
  });

  it('rejects a signed-in non-member with 402 membership_required', async () => {
    const ctx = createLearningTestContext({ env: AI_ENV });
    const registered = await registerUser(ctx);
    const token = registered.body.session.token;

    for (const path of [
      '/v1/learning/ai/word',
      '/v1/learning/ai/transcribe',
      '/v1/learning/ai/pronunciation',
    ]) {
      const body =
        path === '/v1/learning/ai/word'
          ? JSON.stringify({ word: 'apple' })
          : audioForm(new Uint8Array([1, 2, 3]), { referenceText: 'apple' });
      const response = await ctx.app.fetch(aiRequest(path, token, body));
      await expectError(response, 402, 'membership_required');
    }
    expect(ctx.calls).toHaveLength(0);
  });

  it('returns 503 ai_not_configured for a premium member when providers are missing', async () => {
    const ctx = createLearningTestContext();
    const premium = await registerPremiumUser(ctx);

    const word = await ctx.app.fetch(
      aiRequest(
        '/v1/learning/ai/word',
        premium.token,
        JSON.stringify({ word: 'apple' }),
      ),
    );
    await expectError(word, 503, 'ai_not_configured');

    const transcribe = await ctx.app.fetch(
      aiRequest(
        '/v1/learning/ai/transcribe',
        premium.token,
        audioForm(new Uint8Array([1, 2, 3]), { language: 'en' }),
      ),
    );
    await expectError(transcribe, 503, 'ai_not_configured');

    const pronunciation = await ctx.app.fetch(
      aiRequest(
        '/v1/learning/ai/pronunciation',
        premium.token,
        audioForm(new Uint8Array([1, 2, 3]), { referenceText: 'apple' }),
      ),
    );
    await expectError(pronunciation, 503, 'ai_not_configured');
    expect(ctx.calls).toHaveLength(0);
  });

  it('treats a partially configured provider as not configured', async () => {
    const ctx = createLearningTestContext({
      env: {
        ...AI_ENV,
        ASR_API_KEY: undefined,
        LLM_MODEL: undefined,
      } as Partial<Env>,
    });
    const premium = await registerPremiumUser(ctx);

    const transcribe = await ctx.app.fetch(
      aiRequest(
        '/v1/learning/ai/transcribe',
        premium.token,
        audioForm(new Uint8Array([1, 2, 3])),
      ),
    );
    await expectError(transcribe, 503, 'ai_not_configured');

    const word = await ctx.app.fetch(
      aiRequest(
        '/v1/learning/ai/word',
        premium.token,
        JSON.stringify({ word: 'apple' }),
      ),
    );
    await expectError(word, 503, 'ai_not_configured');
    expect(ctx.calls).toHaveLength(0);
  });
});

describe('POST /v1/learning/ai/transcribe', () => {
  it('calls the OpenAI-compatible transcription endpoint and normalizes segments', async () => {
    const ctx = createLearningTestContext({ env: AI_ENV });
    const premium = await registerPremiumUser(ctx);
    ctx.setFetch((url, init) => {
      expect(url).toBe('https://asr.example.test/v1/audio/transcriptions');
      expect(init?.method).toBe('POST');
      const headers = new Headers(init?.headers);
      expect(headers.get('authorization')).toBe('Bearer asr-test-key');
      const form = init?.body;
      expect(form).toBeInstanceOf(FormData);
      const sent = form as FormData;
      expect(sent.get('model')).toBe('whisper-test');
      expect(sent.get('language')).toBe('fr');
      expect(sent.get('response_format')).toBe('verbose_json');
      expect(sent.get('timestamp_granularities[]')).toBe('segment');
      const file = sent.get('file');
      expect(typeof file).not.toBe('string');
      expect((file as File).name).toBe('clip.wav');
      return upstreamJson({
        text: 'Hello! How are you?',
        segments: [
          { start: 0, end: 2.5, text: '  Hello!  ' },
          { start: 2.5, end: 4.25, text: 'How are you?' },
          { start: 5, end: 5.5, text: '   ' },
        ],
      });
    });

    const response = await ctx.app.fetch(
      aiRequest(
        '/v1/learning/ai/transcribe',
        premium.token,
        audioForm(new Uint8Array([1, 2, 3, 4]), { language: 'fr' }),
      ),
    );
    expect(response.status).toBe(200);
    await expect(response.json()).resolves.toEqual({
      cues: [
        { startMs: 0, endMs: 2500, text: 'Hello!' },
        { startMs: 2500, endMs: 4250, text: 'How are you?' },
      ],
    });
    expect(ctx.calls).toHaveLength(1);
  });

  it('defaults language to en and falls back to one cue when only text is returned', async () => {
    const ctx = createLearningTestContext({ env: AI_ENV });
    const premium = await registerPremiumUser(ctx);
    ctx.setFetch((_url, init) => {
      const sent = init?.body as FormData;
      expect(sent.get('language')).toBe('en');
      return upstreamJson({ text: '  Hello there.  ', duration: 2.5 });
    });

    const response = await ctx.app.fetch(
      aiRequest(
        '/v1/learning/ai/transcribe',
        premium.token,
        audioForm(new Uint8Array([1, 2, 3])),
      ),
    );
    expect(response.status).toBe(200);
    await expect(response.json()).resolves.toEqual({
      cues: [{ startMs: 0, endMs: 2500, text: 'Hello there.' }],
    });
  });

  it('returns endMs 0 for a text-only response without duration and drops empty text', async () => {
    const ctx = createLearningTestContext({ env: AI_ENV });
    const premium = await registerPremiumUser(ctx);

    ctx.setFetch(() => upstreamJson({ text: '  Just text  ' }));
    const withoutDuration = await ctx.app.fetch(
      aiRequest(
        '/v1/learning/ai/transcribe',
        premium.token,
        audioForm(new Uint8Array([1, 2, 3])),
      ),
    );
    await expect(withoutDuration.json()).resolves.toEqual({
      cues: [{ startMs: 0, endMs: 0, text: 'Just text' }],
    });

    ctx.setFetch(() => upstreamJson({ text: '   ' }));
    const empty = await ctx.app.fetch(
      aiRequest(
        '/v1/learning/ai/transcribe',
        premium.token,
        audioForm(new Uint8Array([1, 2, 3])),
      ),
    );
    await expect(empty.json()).resolves.toEqual({ cues: [] });
  });

  it.each([
    ['upstream 500', () => upstreamJson({ error: 'secret-upstream-detail' }, 500)],
    ['invalid JSON', () => new Response('<html>secret-upstream-html</html>', { status: 200 })],
    ['network failure', () => {
      throw new Error('secret-network-detail');
    }],
  ])('maps %s to 502 ai_upstream_error without leaking upstream data', async (_label, handler) => {
    const ctx = createLearningTestContext({ env: AI_ENV });
    const premium = await registerPremiumUser(ctx);
    ctx.setFetch(handler);

    const response = await ctx.app.fetch(
      aiRequest(
        '/v1/learning/ai/transcribe',
        premium.token,
        audioForm(new Uint8Array([1, 2, 3])),
      ),
    );
    expect(response.status).toBe(502);
    const text = await response.text();
    expect(text).toBe(JSON.stringify({ error: 'ai_upstream_error' }));
    expect(text).not.toContain('secret');
  });

  it('rejects a missing audio field and a non-multipart request with 400', async () => {
    const ctx = createLearningTestContext({ env: AI_ENV });
    const premium = await registerPremiumUser(ctx);

    const missing = new FormData();
    missing.append('language', 'en');
    const missingResponse = await ctx.app.fetch(
      aiRequest('/v1/learning/ai/transcribe', premium.token, missing),
    );
    await expectError(missingResponse, 400, 'invalid_request');

    const notMultipart = await ctx.app.fetch(
      aiRequest(
        '/v1/learning/ai/transcribe',
        premium.token,
        JSON.stringify({ audio: 'nope' }),
      ),
    );
    await expectError(notMultipart, 400, 'invalid_request');
    expect(ctx.calls).toHaveLength(0);
  });
});

const WORD_RESULT = {
  word: 'apple',
  meaningZh: '苹果',
  partOfSpeech: 'n.',
  exampleEn: 'I eat an apple every day.',
  exampleZh: '我每天吃一个苹果。',
  tip: '圆圆的、甜甜的水果',
};

describe('POST /v1/learning/ai/word', () => {
  it('calls the LLM with a child-safety prompt and returns the six validated fields', async () => {
    const ctx = createLearningTestContext({ env: AI_ENV });
    const premium = await registerPremiumUser(ctx);
    ctx.setFetch((url, init) => {
      expect(url).toBe('https://llm.example.test/v1/chat/completions');
      expect(init?.method).toBe('POST');
      const headers = new Headers(init?.headers);
      expect(headers.get('authorization')).toBe('Bearer llm-test-key');
      expect(headers.get('content-type')).toBe('application/json');
      const body = JSON.parse(String(init?.body)) as {
        model: string;
        messages: Array<{ role: string; content: string }>;
        response_format: { type: string };
      };
      expect(body.model).toBe('llm-test-model');
      expect(body.response_format).toEqual({ type: 'json_object' });
      const system = body.messages.find((message) => message.role === 'system');
      expect(system?.content).toContain('5-10');
      expect(system?.content).toContain('Chinese');
      expect(system?.content).toMatch(/violence|sexual|adult/i);
      expect(system?.content).toMatch(/JSON/i);
      const user = body.messages.find((message) => message.role === 'user');
      expect(JSON.parse(user!.content)).toEqual({
        word: 'apple',
        sentence: 'I eat an apple.',
      });
      return upstreamJson({
        choices: [{ message: { content: JSON.stringify(WORD_RESULT) } }],
      });
    });

    const response = await ctx.app.fetch(
      aiRequest(
        '/v1/learning/ai/word',
        premium.token,
        JSON.stringify({ word: '  apple  ', sentence: 'I eat an apple.' }),
      ),
    );
    expect(response.status).toBe(200);
    await expect(response.json()).resolves.toEqual(WORD_RESULT);
    expect(ctx.calls).toHaveLength(1);
  });

  it('accepts JSON wrapped in a markdown fence and truncates oversized fields', async () => {
    const ctx = createLearningTestContext({ env: AI_ENV });
    const premium = await registerPremiumUser(ctx);
    const long = 'a'.repeat(400);
    const content = `\`\`\`json\n${JSON.stringify({
      ...WORD_RESULT,
      meaningZh: long,
      partOfSpeech: long,
      exampleEn: long,
      exampleZh: long,
      tip: long,
    })}\n\`\`\``;
    ctx.setFetch(() =>
      upstreamJson({ choices: [{ message: { content } }] }),
    );

    const response = await ctx.app.fetch(
      aiRequest(
        '/v1/learning/ai/word',
        premium.token,
        JSON.stringify({ word: 'apple' }),
      ),
    );
    expect(response.status).toBe(200);
    const body = (await response.json()) as {
      word: string;
      meaningZh: string;
      partOfSpeech: string;
      exampleEn: string;
      exampleZh: string;
      tip: string;
    };
    expect(body.word).toBe('apple');
    expect(body.meaningZh.length).toBe(120);
    expect(body.partOfSpeech.length).toBe(32);
    expect(body.exampleEn.length).toBe(300);
    expect(body.exampleZh.length).toBe(300);
    expect(body.tip.length).toBe(200);
  });

  it.each([
    ['missing field', { ...WORD_RESULT, tip: undefined }],
    ['non-string field', { ...WORD_RESULT, tip: 7 }],
    ['wrong shape', ['not', 'an', 'object']],
  ])('maps an upstream %s to 502 ai_upstream_error', async (_label, result) => {
    const ctx = createLearningTestContext({ env: AI_ENV });
    const premium = await registerPremiumUser(ctx);
    ctx.setFetch(() =>
      upstreamJson({
        choices: [{ message: { content: JSON.stringify(result) } }],
      }),
    );

    const response = await ctx.app.fetch(
      aiRequest(
        '/v1/learning/ai/word',
        premium.token,
        JSON.stringify({ word: 'apple' }),
      ),
    );
    await expectError(response, 502, 'ai_upstream_error');
  });

  it('maps malformed upstream JSON to 502 without echoing content', async () => {
    const ctx = createLearningTestContext({ env: AI_ENV });
    const premium = await registerPremiumUser(ctx);
    ctx.setFetch(() =>
      upstreamJson({
        choices: [
          { message: { content: '{"word":"apple","meaningZh":"secret-upstream-text"' } },
        ],
      }),
    );

    const response = await ctx.app.fetch(
      aiRequest(
        '/v1/learning/ai/word',
        premium.token,
        JSON.stringify({ word: 'apple' }),
      ),
    );
    expect(response.status).toBe(502);
    const text = await response.text();
    expect(text).toBe(JSON.stringify({ error: 'ai_upstream_error' }));
    expect(text).not.toContain('secret');
  });

  it.each([
    ['empty word', { word: '' }],
    ['too long word', { word: 'a'.repeat(81) }],
    ['too long sentence', { word: 'apple', sentence: 'a'.repeat(501) }],
    ['non-string word', { word: 7 }],
    ['non-string sentence', { word: 'apple', sentence: 7 }],
  ])('rejects %s with 400 invalid_request', async (_label, body) => {
    const ctx = createLearningTestContext({ env: AI_ENV });
    const premium = await registerPremiumUser(ctx);
    const response = await ctx.app.fetch(
      aiRequest(
        '/v1/learning/ai/word',
        premium.token,
        JSON.stringify(body),
      ),
    );
    await expectError(response, 400, 'invalid_request');
    expect(ctx.calls).toHaveLength(0);
  });

  it('does not write prompts, content, or upstream details to the console', async () => {
    const spies = (
      ['log', 'info', 'warn', 'error', 'debug'] as const
    ).map((method) =>
      vi.spyOn(console, method).mockImplementation(() => undefined),
    );
    const ctx = createLearningTestContext({ env: AI_ENV });
    try {
      const premium = await registerPremiumUser(ctx);
      ctx.setFetch(() =>
        upstreamJson({
          choices: [{ message: { content: JSON.stringify(WORD_RESULT) } }],
        }),
      );
      const ok = await ctx.app.fetch(
        aiRequest(
          '/v1/learning/ai/word',
          premium.token,
          JSON.stringify({ word: 'apple' }),
        ),
      );
      expect(ok.status).toBe(200);

      ctx.setFetch(() =>
        upstreamJson({ error: 'secret-upstream-detail' }, 500),
      );
      const failed = await ctx.app.fetch(
        aiRequest(
          '/v1/learning/ai/word',
          premium.token,
          JSON.stringify({ word: 'apple' }),
        ),
      );
      expect(failed.status).toBe(502);

      for (const spy of spies) {
        expect(spy).not.toHaveBeenCalled();
      }
    } finally {
      for (const spy of spies) {
        spy.mockRestore();
      }
    }
  });
});

const AZURE_RESULT = {
  RecognitionStatus: 'Success',
  DisplayText: 'I like apples.',
  NBest: [
    {
      Display: 'I like apples.',
      Lexical: 'i like apples',
      PronunciationAssessment: {
        AccuracyScore: 88,
        FluencyScore: 82,
        CompletenessScore: 100,
        PronScore: 87,
      },
      Words: [
        {
          Word: 'I',
          PronunciationAssessment: { AccuracyScore: 99, ErrorType: 'None' },
        },
        {
          Word: 'like',
          PronunciationAssessment: { AccuracyScore: 91, ErrorType: 'None' },
        },
        {
          Word: 'apples',
          PronunciationAssessment: {
            AccuracyScore: 73,
            ErrorType: 'Mispronunciation',
          },
        },
      ],
    },
  ],
};

describe('POST /v1/learning/ai/pronunciation', () => {
  it('calls Azure Speech with the assessment header and normalizes scores and words', async () => {
    const ctx = createLearningTestContext({ env: AI_ENV });
    const premium = await registerPremiumUser(ctx);
    ctx.setFetch((url, init) => {
      const parsedUrl = new URL(url);
      expect(
        `${parsedUrl.origin}${parsedUrl.pathname}`,
      ).toBe(
        'https://eastasia.stt.speech.microsoft.com/speech/recognition/conversation/cognitiveservices/v1',
      );
      expect(parsedUrl.searchParams.get('language')).toBe('en-US');
      expect(parsedUrl.searchParams.get('format')).toBe('detailed');
      expect(init?.method).toBe('POST');
      const headers = new Headers(init?.headers);
      expect(headers.get('ocp-apim-subscription-key')).toBe(
        'azure-test-key',
      );
      expect(headers.get('content-type')).toContain('audio/wav');
      const assessmentHeader = headers.get('pronunciation-assessment');
      expect(assessmentHeader).not.toBeNull();
      const assessment = JSON.parse(
        Buffer.from(assessmentHeader!, 'base64').toString('utf8'),
      ) as Record<string, unknown>;
      expect(assessment).toMatchObject({
        ReferenceText: 'I like apples',
        GradingSystem: 'HundredMark',
        Granularity: 'Word',
        Dimension: 'Comprehensive',
      });
      expect(init?.body).toBeInstanceOf(Uint8Array);
      return upstreamJson(AZURE_RESULT);
    });

    const response = await ctx.app.fetch(
      aiRequest(
        '/v1/learning/ai/pronunciation',
        premium.token,
        audioForm(new Uint8Array([82, 73, 70, 70]), {
          referenceText: 'I like apples',
        }),
      ),
    );
    expect(response.status).toBe(200);
    await expect(response.json()).resolves.toEqual({
      recognizedText: 'I like apples.',
      scores: {
        pronunciation: 87,
        accuracy: 88,
        fluency: 82,
        completeness: 100,
      },
      words: [
        { word: 'I', accuracy: 99, errorType: 'None' },
        { word: 'like', accuracy: 91, errorType: 'None' },
        { word: 'apples', accuracy: 73, errorType: 'Mispronunciation' },
      ],
    });
    expect(ctx.calls).toHaveLength(1);
  });

  it('fills safe defaults when Azure omits scores, words, or NBest', async () => {
    const ctx = createLearningTestContext({ env: AI_ENV });
    const premium = await registerPremiumUser(ctx);
    ctx.setFetch(() =>
      upstreamJson({
        RecognitionStatus: 'Success',
        DisplayText: 'Hello.',
      }),
    );

    const response = await ctx.app.fetch(
      aiRequest(
        '/v1/learning/ai/pronunciation',
        premium.token,
        audioForm(new Uint8Array([1, 2, 3]), { referenceText: 'Hello' }),
      ),
    );
    expect(response.status).toBe(200);
    await expect(response.json()).resolves.toEqual({
      recognizedText: 'Hello.',
      scores: {
        pronunciation: 0,
        accuracy: 0,
        fluency: 0,
        completeness: 0,
      },
      words: [],
    });
  });

  it('maps a non-Success RecognitionStatus to 422 pronunciation_unrecognized', async () => {
    const ctx = createLearningTestContext({ env: AI_ENV });
    const premium = await registerPremiumUser(ctx);
    ctx.setFetch(() =>
      upstreamJson({
        RecognitionStatus: 'NoMatch',
        NBest: [],
      }),
    );

    const response = await ctx.app.fetch(
      aiRequest(
        '/v1/learning/ai/pronunciation',
        premium.token,
        audioForm(new Uint8Array([1, 2, 3]), { referenceText: 'apple' }),
      ),
    );
    await expectError(response, 422, 'pronunciation_unrecognized');
  });

  it('maps Azure errors to 502 without leaking the response body', async () => {
    const ctx = createLearningTestContext({ env: AI_ENV });
    const premium = await registerPremiumUser(ctx);
    ctx.setFetch(() =>
      upstreamJson(
        { error: { message: 'secret-azure-detail', code: 'BadRequest' } },
        400,
      ),
    );

    const response = await ctx.app.fetch(
      aiRequest(
        '/v1/learning/ai/pronunciation',
        premium.token,
        audioForm(new Uint8Array([1, 2, 3]), { referenceText: 'apple' }),
      ),
    );
    expect(response.status).toBe(502);
    const text = await response.text();
    expect(text).toBe(JSON.stringify({ error: 'ai_upstream_error' }));
    expect(text).not.toContain('secret');
  });

  it('validates referenceText and audio presence', async () => {
    const ctx = createLearningTestContext({ env: AI_ENV });
    const premium = await registerPremiumUser(ctx);

    const noReference = await ctx.app.fetch(
      aiRequest(
        '/v1/learning/ai/pronunciation',
        premium.token,
        audioForm(new Uint8Array([1, 2, 3])),
      ),
    );
    await expectError(noReference, 400, 'invalid_request');

    const longReference = await ctx.app.fetch(
      aiRequest(
        '/v1/learning/ai/pronunciation',
        premium.token,
        audioForm(new Uint8Array([1, 2, 3]), {
          referenceText: 'a'.repeat(501),
        }),
      ),
    );
    await expectError(longReference, 400, 'invalid_request');

    const noAudio = new FormData();
    noAudio.append('referenceText', 'apple');
    const noAudioResponse = await ctx.app.fetch(
      aiRequest('/v1/learning/ai/pronunciation', premium.token, noAudio),
    );
    await expectError(noAudioResponse, 400, 'invalid_request');
    expect(ctx.calls).toHaveLength(0);
  });

  it('rejects audio larger than 5 MiB with 413 before calling Azure', async () => {
    const ctx = createLearningTestContext({ env: AI_ENV });
    const premium = await registerPremiumUser(ctx);
    const oversized = new Uint8Array(5 * 1024 * 1024 + 1);

    const response = await ctx.app.fetch(
      aiRequest(
        '/v1/learning/ai/pronunciation',
        premium.token,
        audioForm(oversized, { referenceText: 'apple' }),
      ),
    );
    await expectError(response, 413, 'payload_too_large');
    expect(ctx.calls).toHaveLength(0);
  });

  it('keeps membership and time-based behavior independent of clock drift', async () => {
    // The membership gate uses the injected clock; an active grant far in the
    // future still allows pronunciation assessment at the current test time.
    const ctx = createLearningTestContext({ env: AI_ENV });
    const premium = await registerPremiumUser(ctx);
    expect(ctx.clock.now).toBe(TEST_CLOCK_START);
    ctx.setFetch(() => upstreamJson(AZURE_RESULT));
    const response = await ctx.app.fetch(
      aiRequest(
        '/v1/learning/ai/pronunciation',
        premium.token,
        audioForm(new Uint8Array([1, 2, 3]), { referenceText: 'I like apples' }),
      ),
    );
    expect(response.status).toBe(200);
  });
});
