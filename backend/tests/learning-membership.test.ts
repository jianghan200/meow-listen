import { describe, expect, it } from 'vitest';
import { sha256Base64Url } from '../src/crypto';
import {
  TEST_ADMIN_KEY,
  TEST_CLOCK_START,
  TEST_EMAIL,
  createLearningTestContext,
  jsonHeaders,
  learningRequest,
  loginUser,
  queryRow,
  registerUser,
} from './learning-helpers';

const DAY_MS = 24 * 60 * 60 * 1000;

async function expectError(
  response: Response,
  status: number,
  error: string,
): Promise<void> {
  expect(response.status).toBe(status);
  expect(response.headers.get('cache-control')).toBe('no-store');
  await expect(response.json()).resolves.toEqual({ error });
}

describe('admin membership codes', () => {
  it('fails closed with 503 when ADMIN_API_KEY is not configured', async () => {
    const ctx = createLearningTestContext();
    const response = await ctx.app.fetch(
      learningRequest('/v1/learning/admin/codes', {
        method: 'POST',
        headers: jsonHeaders(null, { 'X-Meow-Admin-Key': TEST_ADMIN_KEY }),
        body: JSON.stringify({ durationDays: 30, count: 1 }),
      }),
    );
    await expectError(response, 503, 'server_misconfigured');
  });

  it('rejects a wrong admin key without leaking the configured key', async () => {
    const ctx = createLearningTestContext();
    ctx.env.ADMIN_API_KEY = TEST_ADMIN_KEY;
    const response = await ctx.app.fetch(
      learningRequest('/v1/learning/admin/codes', {
        method: 'POST',
        headers: jsonHeaders(null, { 'X-Meow-Admin-Key': 'wrong-key' }),
        body: JSON.stringify({ durationDays: 30, count: 1 }),
      }),
    );
    expect(response.status).toBe(401);
    const text = await response.text();
    expect(text).toBe(JSON.stringify({ error: 'admin_unauthorized' }));
    expect(text).not.toContain(TEST_ADMIN_KEY);
  });

  it('creates 12-character codes, returns them once, and stores only SHA-256 hashes', async () => {
    const ctx = createLearningTestContext();
    ctx.env.ADMIN_API_KEY = TEST_ADMIN_KEY;
    const response = await ctx.app.fetch(
      learningRequest('/v1/learning/admin/codes', {
        method: 'POST',
        headers: jsonHeaders(null, { 'X-Meow-Admin-Key': TEST_ADMIN_KEY }),
        body: JSON.stringify({ durationDays: 30, count: 3, tier: 'premium' }),
      }),
    );
    expect(response.status).toBe(201);
    const body = (await response.json()) as {
      codes: string[];
      durationDays: number;
    };
    expect(body.durationDays).toBe(30);
    expect(body.codes).toHaveLength(3);
    expect(new Set(body.codes).size).toBe(3);
    for (const code of body.codes) {
      expect(code).toMatch(/^[A-Z0-9]{4}-[A-Z0-9]{4}-[A-Z0-9]{4}$/);
    }

    const rows = ctx.db
      .prepare(
        'SELECT code_hash, tier, duration_days, redeemed_by FROM learning_membership_codes',
      )
      .all() as Array<{
      code_hash: string;
      tier: string;
      duration_days: number;
      redeemed_by: string | null;
    }>;
    expect(rows).toHaveLength(3);
    const storedHashes = new Set(rows.map((row) => row.code_hash));
    for (const code of body.codes) {
      const normalized = code.replace(/-/g, '');
      const expectedHash = await sha256Base64Url(normalized);
      expect(storedHashes.has(expectedHash)).toBe(true);
      // The plaintext code must never be persisted.
      for (const row of rows) {
        expect(row.code_hash).not.toBe(normalized);
        expect(row.code_hash).not.toContain(normalized);
      }
    }
    for (const row of rows) {
      expect(row.tier).toBe('premium');
      expect(row.duration_days).toBe(30);
      expect(row.redeemed_by).toBeNull();
    }
  });

  it.each([
    ['zero count', { durationDays: 30, count: 0 }],
    ['too many codes', { durationDays: 30, count: 51 }],
    ['non-integer count', { durationDays: 30, count: 1.5 }],
    ['zero duration', { durationDays: 0, count: 1 }],
    ['too long duration', { durationDays: 3651, count: 1 }],
    ['non-premium tier', { durationDays: 30, count: 1, tier: 'gold' }],
  ])('rejects %s with 400 invalid_request', async (_label, body) => {
    const ctx = createLearningTestContext();
    ctx.env.ADMIN_API_KEY = TEST_ADMIN_KEY;
    const response = await ctx.app.fetch(
      learningRequest('/v1/learning/admin/codes', {
        method: 'POST',
        headers: jsonHeaders(null, { 'X-Meow-Admin-Key': TEST_ADMIN_KEY }),
        body: JSON.stringify(body),
      }),
    );
    await expectError(response, 400, 'invalid_request');
  });
});

describe('membership redemption', () => {
  async function createCode(
    ctx: ReturnType<typeof createLearningTestContext>,
    durationDays: number,
  ): Promise<string> {
    ctx.env.ADMIN_API_KEY = TEST_ADMIN_KEY;
    const response = await ctx.app.fetch(
      learningRequest('/v1/learning/admin/codes', {
        method: 'POST',
        headers: jsonHeaders(null, { 'X-Meow-Admin-Key': TEST_ADMIN_KEY }),
        body: JSON.stringify({ durationDays, count: 1 }),
      }),
    );
    expect(response.status).toBe(201);
    const body = (await response.json()) as { codes: string[] };
    return body.codes[0]!;
  }

  async function redeem(
    ctx: ReturnType<typeof createLearningTestContext>,
    token: string,
    code: string,
  ): Promise<Response> {
    return await ctx.app.fetch(
      learningRequest('/v1/learning/membership/redeem', {
        method: 'POST',
        headers: jsonHeaders(token),
        body: JSON.stringify({ code }),
      }),
    );
  }

  it('redeems a code atomically, extends from now, and reports an active membership', async () => {
    const ctx = createLearningTestContext();
    const registered = await registerUser(ctx);
    const token = registered.body.session.token;
    const code = await createCode(ctx, 30);

    const response = await redeem(ctx, token, code.toLowerCase());
    expect(response.status).toBe(200);
    const body = (await response.json()) as {
      membership: { tier: string; active: boolean; expiresAt: number };
    };
    expect(body.membership).toEqual({
      tier: 'premium',
      active: true,
      expiresAt: TEST_CLOCK_START + 30 * DAY_MS,
    });

    const codeRow = queryRow<{
      redeemed_by: string | null;
      redeemed_at: number | null;
    }>(
      ctx,
      'SELECT redeemed_by, redeemed_at FROM learning_membership_codes WHERE code_hash = ?',
      await sha256Base64Url(code.replace(/-/g, '')),
    );
    expect(codeRow).toEqual({
      redeemed_by: registered.body.user.id,
      redeemed_at: TEST_CLOCK_START,
    });

    const me = await ctx.app.fetch(
      learningRequest('/v1/learning/me', {
        headers: { Authorization: `Bearer ${token}` },
      }),
    );
    await expect(me.json()).resolves.toMatchObject({
      membership: {
        tier: 'premium',
        active: true,
        expiresAt: TEST_CLOCK_START + 30 * DAY_MS,
      },
    });
  });

  it('accepts codes with or without hyphens and spaces', async () => {
    const ctx = createLearningTestContext();
    const registered = await registerUser(ctx);
    const token = registered.body.session.token;
    const code = await createCode(ctx, 1);
    const spaced = `${code.slice(0, 4).toLowerCase()} ${code.slice(5, 9)} ${code.slice(10)}`;
    const response = await redeem(ctx, token, spaced);
    expect(response.status).toBe(200);
  });

  it('extends from the current active expiry and never shortens it', async () => {
    const ctx = createLearningTestContext();
    const registered = await registerUser(ctx);
    const token = registered.body.session.token;
    const firstCode = await createCode(ctx, 30);
    expect((await redeem(ctx, token, firstCode)).status).toBe(200);
    const firstExpiry = TEST_CLOCK_START + 30 * DAY_MS;

    ctx.clock.now += 5 * DAY_MS;
    const secondCode = await createCode(ctx, 10);
    const second = await redeem(ctx, token, secondCode);
    expect(second.status).toBe(200);
    await expect(second.json()).resolves.toEqual({
      membership: {
        tier: 'premium',
        active: true,
        expiresAt: firstExpiry + 10 * DAY_MS,
      },
    });
  });

  it('extends from now when the previous membership has expired', async () => {
    const ctx = createLearningTestContext();
    const registered = await registerUser(ctx);
    const token = registered.body.session.token;
    const firstCode = await createCode(ctx, 1);
    expect((await redeem(ctx, token, firstCode)).status).toBe(200);

    ctx.clock.now = TEST_CLOCK_START + 2 * DAY_MS;
    const secondCode = await createCode(ctx, 30);
    const response = await redeem(ctx, token, secondCode);
    await expect(response.json()).resolves.toEqual({
      membership: {
        tier: 'premium',
        active: true,
        expiresAt: ctx.clock.now + 30 * DAY_MS,
      },
    });
  });

  it('rejects a reused code with 409 and leaves the membership unchanged', async () => {
    const ctx = createLearningTestContext();
    const registered = await registerUser(ctx);
    const token = registered.body.session.token;
    const code = await createCode(ctx, 30);
    expect((await redeem(ctx, token, code)).status).toBe(200);

    const reused = await redeem(ctx, token, code);
    await expectError(reused, 409, 'code_already_used');

    const membership = queryRow<{ expires_at: number }>(
      ctx,
      'SELECT expires_at FROM learning_memberships WHERE user_id = ?',
      registered.body.user.id,
    );
    expect(membership?.expires_at).toBe(TEST_CLOCK_START + 30 * DAY_MS);
  });

  it('rejects an unknown or malformed code with 400 invalid_code', async () => {
    const ctx = createLearningTestContext();
    const registered = await registerUser(ctx);
    const token = registered.body.session.token;

    await expectError(
      await redeem(ctx, token, 'AAAA-BBBB-CCCC'),
      400,
      'invalid_code',
    );
    await expectError(await redeem(ctx, token, 'short'), 400, 'invalid_code');
  });

  it('requires a valid Bearer token', async () => {
    const ctx = createLearningTestContext();
    const response = await ctx.app.fetch(
      learningRequest('/v1/learning/membership/redeem', {
        method: 'POST',
        headers: jsonHeaders(),
        body: JSON.stringify({ code: 'AAAA-BBBB-CCCC' }),
      }),
    );
    await expectError(response, 401, 'session_unauthorized');
  });
});

describe('admin membership grant', () => {
  it('grants or extends a membership by normalized email', async () => {
    const ctx = createLearningTestContext();
    const registered = await registerUser(ctx);
    ctx.env.ADMIN_API_KEY = TEST_ADMIN_KEY;

    const first = await ctx.app.fetch(
      learningRequest('/v1/learning/admin/grant', {
        method: 'POST',
        headers: jsonHeaders(null, { 'X-Meow-Admin-Key': TEST_ADMIN_KEY }),
        body: JSON.stringify({
          email: ' PARENT@EXAMPLE.COM ',
          durationDays: 30,
          source: 'web_payment',
        }),
      }),
    );
    expect(first.status).toBe(200);
    await expect(first.json()).resolves.toEqual({
      membership: {
        tier: 'premium',
        active: true,
        expiresAt: TEST_CLOCK_START + 30 * DAY_MS,
      },
    });

    const membershipRow = queryRow<{ source: string }>(
      ctx,
      'SELECT source FROM learning_memberships WHERE user_id = ?',
      registered.body.user.id,
    );
    expect(membershipRow?.source).toBe('web_payment');

    ctx.clock.now += 10 * DAY_MS;
    const second = await ctx.app.fetch(
      learningRequest('/v1/learning/admin/grant', {
        method: 'POST',
        headers: jsonHeaders(null, { 'X-Meow-Admin-Key': TEST_ADMIN_KEY }),
        body: JSON.stringify({
          email: TEST_EMAIL,
          durationDays: 5,
          source: 'promo',
        }),
      }),
    );
    expect(second.status).toBe(200);
    await expect(second.json()).resolves.toEqual({
      membership: {
        tier: 'premium',
        active: true,
        expiresAt: TEST_CLOCK_START + 35 * DAY_MS,
      },
    });

    const login = await loginUser(ctx);
    expect(login.status).toBe(200);
    await expect(login.json()).resolves.toMatchObject({
      membership: {
        tier: 'premium',
        active: true,
        expiresAt: TEST_CLOCK_START + 35 * DAY_MS,
      },
    });
  });

  it('returns 404 user_not_found for an unknown email', async () => {
    const ctx = createLearningTestContext();
    ctx.env.ADMIN_API_KEY = TEST_ADMIN_KEY;
    const response = await ctx.app.fetch(
      learningRequest('/v1/learning/admin/grant', {
        method: 'POST',
        headers: jsonHeaders(null, { 'X-Meow-Admin-Key': TEST_ADMIN_KEY }),
        body: JSON.stringify({
          email: 'missing@example.com',
          durationDays: 30,
          source: 'web_payment',
        }),
      }),
    );
    await expectError(response, 404, 'user_not_found');
  });

  it('requires ADMIN_API_KEY and rejects a wrong key', async () => {
    const ctx = createLearningTestContext();
    await registerUser(ctx);
    const missingConfig = await ctx.app.fetch(
      learningRequest('/v1/learning/admin/grant', {
        method: 'POST',
        headers: jsonHeaders(null, { 'X-Meow-Admin-Key': TEST_ADMIN_KEY }),
        body: JSON.stringify({
          email: TEST_EMAIL,
          durationDays: 30,
          source: 'web_payment',
        }),
      }),
    );
    await expectError(missingConfig, 503, 'server_misconfigured');

    ctx.env.ADMIN_API_KEY = TEST_ADMIN_KEY;
    const wrongKey = await ctx.app.fetch(
      learningRequest('/v1/learning/admin/grant', {
        method: 'POST',
        headers: jsonHeaders(null, { 'X-Meow-Admin-Key': 'nope' }),
        body: JSON.stringify({
          email: TEST_EMAIL,
          durationDays: 30,
          source: 'web_payment',
        }),
      }),
    );
    await expectError(wrongKey, 401, 'admin_unauthorized');
  });

  it('reports an expired membership as inactive', async () => {
    const ctx = createLearningTestContext();
    const registered = await registerUser(ctx);
    const token = registered.body.session.token;
    ctx.env.ADMIN_API_KEY = TEST_ADMIN_KEY;
    const granted = await ctx.app.fetch(
      learningRequest('/v1/learning/admin/grant', {
        method: 'POST',
        headers: jsonHeaders(null, { 'X-Meow-Admin-Key': TEST_ADMIN_KEY }),
        body: JSON.stringify({
          email: TEST_EMAIL,
          durationDays: 1,
          source: 'test',
        }),
      }),
    );
    expect(granted.status).toBe(200);

    ctx.clock.now = TEST_CLOCK_START + 2 * DAY_MS;
    const me = await ctx.app.fetch(
      learningRequest('/v1/learning/me', {
        headers: { Authorization: `Bearer ${token}` },
      }),
    );
    expect(me.status).toBe(200);
    await expect(me.json()).resolves.toMatchObject({
      membership: {
        tier: 'free',
        active: false,
        expiresAt: TEST_CLOCK_START + DAY_MS,
      },
    });
  });
});
