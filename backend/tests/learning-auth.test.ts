import { describe, expect, it } from 'vitest';
import {
  TEST_CLOCK_START,
  TEST_DISPLAY_NAME,
  TEST_EMAIL,
  TEST_PASSWORD,
  createLearningTestContext,
  jsonHeaders,
  learningRequest,
  loginUser,
  queryRow,
  registerUser,
} from './learning-helpers';

async function expectError(
  response: Response,
  status: number,
  error: string,
): Promise<void> {
  expect(response.status).toBe(status);
  expect(response.headers.get('cache-control')).toBe('no-store');
  await expect(response.json()).resolves.toEqual({ error });
}

describe('learning account registration', () => {
  it('registers a user without Baidu configuration, stores only hashes, and returns a 30-day session', async () => {
    const ctx = createLearningTestContext();
    // Only DB is configured; no Baidu or AI variables are present.
    expect(ctx.env.BAIDU_CLIENT_ID).toBeUndefined();

    const registered = await registerUser(ctx, {
      email: '  Parent@Example.COM ',
      consentVersion: '2026-12',
    });

    expect(registered.status).toBe(201);
    expect(registered.body.user).toMatchObject({
      email: 'parent@example.com',
      displayName: TEST_DISPLAY_NAME,
      createdAt: TEST_CLOCK_START,
    });
    expect(registered.body.user.id).toMatch(
      /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/,
    );
    expect(registered.body.session.token).toMatch(/^[A-Za-z0-9_-]{43}$/);
    expect(registered.body.session.expiresAt).toBe(
      TEST_CLOCK_START + 30 * 24 * 60 * 60 * 1000,
    );
    expect(registered.body.membership).toEqual({
      tier: 'free',
      active: false,
      expiresAt: null,
    });

    const row = queryRow<{
      email: string;
      password_hash: string;
      consent_version: string | null;
      consent_accepted_at: number | null;
    }>(
      ctx,
      'SELECT email, password_hash, consent_version, consent_accepted_at FROM learning_users WHERE id = ?',
      registered.body.user.id,
    );
    expect(row).toBeDefined();
    expect(row!.email).toBe('parent@example.com');
    expect(row!.password_hash).toMatch(
      /^pbkdf2_sha256\$210000\$[A-Za-z0-9_-]{22}\$[A-Za-z0-9_-]{43}$/,
    );
    expect(row!.password_hash).not.toContain(TEST_PASSWORD);
    expect(row!.consent_version).toBe('2026-12');
    expect(row!.consent_accepted_at).toBe(TEST_CLOCK_START);

    const session = queryRow<{ token_hash: string; expires_at: number }>(
      ctx,
      'SELECT token_hash, expires_at FROM learning_account_sessions WHERE user_id = ?',
      registered.body.user.id,
    );
    expect(session).toBeDefined();
    expect(session!.token_hash).not.toBe(registered.body.session.token);
    expect(session!.token_hash).toMatch(/^[A-Za-z0-9_-]{43}$/);
    expect(session!.expires_at).toBe(registered.body.session.expiresAt);
  });

  it('stores null consent when the client does not send a version', async () => {
    const ctx = createLearningTestContext();
    const registered = await registerUser(ctx);
    expect(registered.status).toBe(201);
    const row = queryRow<{
      consent_version: string | null;
      consent_accepted_at: number | null;
    }>(
      ctx,
      'SELECT consent_version, consent_accepted_at FROM learning_users WHERE id = ?',
      registered.body.user.id,
    );
    expect(row).toEqual({
      consent_version: null,
      consent_accepted_at: null,
    });
  });

  it('rejects a duplicate email after normalization', async () => {
    const ctx = createLearningTestContext();
    const first = await registerUser(ctx);
    expect(first.status).toBe(201);

    const duplicate = await registerUser(ctx, {
      email: 'PARENT@EXAMPLE.COM',
    });
    expect(duplicate.status).toBe(409);
    expect(duplicate.body).toEqual({ error: 'email_taken' });

    const count = queryRow<{ count: number }>(
      ctx,
      'SELECT COUNT(*) AS count FROM learning_users',
    );
    expect(count?.count).toBe(1);
  });

  it.each([
    ['missing email', { email: undefined }],
    ['invalid email', { email: 'not-an-email' }],
    ['short password', { password: 'short' }],
    ['overlong password', { password: 'a'.repeat(257) }],
    ['empty display name', { displayName: '   ' }],
    ['overlong display name', { displayName: 'a'.repeat(41) }],
    ['non-string display name', { displayName: 7 }],
    ['invalid consent version', { consentVersion: '' }],
  ])('rejects %s with 400 invalid_request', async (_label, overrides) => {
    const ctx = createLearningTestContext();
    const body: Record<string, unknown> = {
      email: TEST_EMAIL,
      password: TEST_PASSWORD,
      displayName: TEST_DISPLAY_NAME,
      ...overrides,
    };
    const response = await ctx.app.fetch(
      learningRequest('/v1/learning/auth/register', {
        method: 'POST',
        headers: jsonHeaders(),
        body: JSON.stringify(body),
      }),
    );
    await expectError(response, 400, 'invalid_request');
  });
});

describe('learning login, me, and logout', () => {
  it('logs in with the same response shape and a fresh session', async () => {
    const ctx = createLearningTestContext();
    const registered = await registerUser(ctx);
    ctx.clock.now += 5_000;

    const response = await loginUser(ctx, ' PARENT@example.com ');
    expect(response.status).toBe(200);
    const body = (await response.json()) as {
      user: { id: string; email: string; displayName: string; createdAt: number };
      session: { token: string; expiresAt: number };
      membership: { tier: string; active: boolean; expiresAt: number | null };
    };
    expect(body.user).toEqual(registered.body.user);
    expect(body.session.token).not.toBe(registered.body.session.token);
    expect(body.session.expiresAt).toBe(
      ctx.clock.now + 30 * 24 * 60 * 60 * 1000,
    );
    expect(body.membership).toEqual({
      tier: 'free',
      active: false,
      expiresAt: null,
    });
  });

  it('returns the same invalid_credentials error for an unknown email and a wrong password', async () => {
    const ctx = createLearningTestContext();
    await registerUser(ctx);

    const unknown = await loginUser(ctx, 'nobody@example.com', TEST_PASSWORD);
    const wrong = await loginUser(ctx, TEST_EMAIL, 'wrong-password');
    await expectError(unknown, 401, 'invalid_credentials');
    await expectError(wrong, 401, 'invalid_credentials');

    const text = await (await loginUser(ctx, 'nobody@example.com')).text();
    expect(text).not.toContain('nobody@example.com');
    expect(text).not.toContain(TEST_PASSWORD);
  });

  it.each([
    ['empty body', ''],
    ['malformed JSON', '{'],
    ['JSON array', '[]'],
    ['missing password', JSON.stringify({ email: TEST_EMAIL })],
    ['non-string email', JSON.stringify({ email: 1, password: TEST_PASSWORD })],
    ['invalid email', JSON.stringify({ email: 'nope', password: TEST_PASSWORD })],
  ])('rejects login %s with 400 invalid_request', async (_label, body) => {
    const ctx = createLearningTestContext();
    const response = await ctx.app.fetch(
      learningRequest('/v1/learning/auth/login', {
        method: 'POST',
        headers: jsonHeaders(),
        body,
      }),
    );
    await expectError(response, 400, 'invalid_request');
  });

  it('returns the account and membership for a valid Bearer token', async () => {
    const ctx = createLearningTestContext();
    const registered = await registerUser(ctx);

    const response = await ctx.app.fetch(
      learningRequest('/v1/learning/me', {
        headers: { Authorization: `Bearer ${registered.body.session.token}` },
      }),
    );
    expect(response.status).toBe(200);
    await expect(response.json()).resolves.toEqual({
      user: registered.body.user,
      membership: { tier: 'free', active: false, expiresAt: null },
    });
  });

  it.each([
    ['missing Authorization', undefined],
    ['non-Bearer scheme', 'Basic abc'],
    ['short token', 'Bearer abc'],
    ['wrong token', `Bearer ${'A'.repeat(43)}`],
  ])('rejects /me with 401 for %s', async (_label, authorization) => {
    const ctx = createLearningTestContext();
    await registerUser(ctx);
    const headers = new Headers();
    if (authorization !== undefined) {
      headers.set('Authorization', authorization);
    }
    const response = await ctx.app.fetch(
      learningRequest('/v1/learning/me', { headers }),
    );
    await expectError(response, 401, 'session_unauthorized');
  });

  it('rejects an expired session and revokes on logout', async () => {
    const ctx = createLearningTestContext();
    const registered = await registerUser(ctx);
    const token = registered.body.session.token;

    ctx.clock.now = registered.body.session.expiresAt + 1;
    const expired = await ctx.app.fetch(
      learningRequest('/v1/learning/me', {
        headers: { Authorization: `Bearer ${token}` },
      }),
    );
    await expectError(expired, 401, 'session_unauthorized');

    // Login again after expiry to get a live session, then log out.
    const login = await loginUser(ctx);
    expect(login.status).toBe(200);
    const loginBody = (await login.json()) as {
      session: { token: string };
    };

    const logout = await ctx.app.fetch(
      learningRequest('/v1/learning/auth/logout', {
        method: 'POST',
        headers: { Authorization: `Bearer ${loginBody.session.token}` },
      }),
    );
    expect(logout.status).toBe(204);
    expect(logout.headers.get('cache-control')).toBe('no-store');
    expect(await logout.text()).toBe('');

    const afterLogout = await ctx.app.fetch(
      learningRequest('/v1/learning/me', {
        headers: { Authorization: `Bearer ${loginBody.session.token}` },
      }),
    );
    await expectError(afterLogout, 401, 'session_unauthorized');

    const revokeAgain = await ctx.app.fetch(
      learningRequest('/v1/learning/auth/logout', {
        method: 'POST',
        headers: { Authorization: `Bearer ${loginBody.session.token}` },
      }),
    );
    await expectError(revokeAgain, 401, 'session_unauthorized');

    const row = queryRow<{ revoked_at: number | null }>(
      ctx,
      'SELECT revoked_at FROM learning_account_sessions WHERE user_id = ? AND revoked_at IS NOT NULL',
      registered.body.user.id,
    );
    expect(row?.revoked_at).toBe(ctx.clock.now);
  });
});

describe('DELETE /v1/learning/me', () => {
  it('deletes the user and all associated learning data in one batch', async () => {
    const ctx = createLearningTestContext();
    ctx.env.ADMIN_API_KEY = 'admin-key-for-delete-test';
    const registered = await registerUser(ctx);
    const token = registered.body.session.token;
    const userId = registered.body.user.id;

    const grant = await ctx.app.fetch(
      learningRequest('/v1/learning/admin/grant', {
        method: 'POST',
        headers: jsonHeaders(null, {
          'X-Meow-Admin-Key': 'admin-key-for-delete-test',
        }),
        body: JSON.stringify({
          email: TEST_EMAIL,
          durationDays: 30,
          source: 'delete-test',
        }),
      }),
    );
    expect(grant.status).toBe(200);

    const sync = await ctx.app.fetch(
      learningRequest('/v1/learning/sync', {
        method: 'PUT',
        headers: jsonHeaders(token),
        body: JSON.stringify({ baseRevision: 0, data: { words: [] } }),
      }),
    );
    expect(sync.status).toBe(200);

    const pairCode = await ctx.app.fetch(
      learningRequest('/v1/learning/integration/pair-code', {
        method: 'POST',
        headers: { Authorization: `Bearer ${token}` },
      }),
    );
    expect(pairCode.status).toBe(200);

    const reward = await ctx.app.fetch(
      learningRequest('/v1/learning/rewards/emit', {
        method: 'POST',
        headers: jsonHeaders(token),
        body: JSON.stringify({
          events: [
            { id: 'seg:1', type: 'STAR', title: 'done', stars: 3 },
          ],
        }),
      }),
    );
    expect(reward.status).toBe(200);

    const deleted = await ctx.app.fetch(
      learningRequest('/v1/learning/me', {
        method: 'DELETE',
        headers: { Authorization: `Bearer ${token}` },
      }),
    );
    expect(deleted.status).toBe(204);
    expect(deleted.headers.get('cache-control')).toBe('no-store');
    expect(await deleted.text()).toBe('');

    for (const table of [
      'learning_users',
      'learning_account_sessions',
      'learning_memberships',
      'learning_snapshots',
      'learning_pair_codes',
      'learning_reward_events',
    ]) {
      const row = queryRow<{ count: number }>(
        ctx,
        `SELECT COUNT(*) AS count FROM ${table} WHERE ${
          table === 'learning_users' ? 'id' : 'user_id'
        } = ?`,
        userId,
      );
      expect(row?.count).toBe(0);
    }

    // The old session token no longer authenticates.
    const me = await ctx.app.fetch(
      learningRequest('/v1/learning/me', {
        headers: { Authorization: `Bearer ${token}` },
      }),
    );
    await expectError(me, 401, 'session_unauthorized');

    // Login now fails as well.
    const login = await loginUser(ctx);
    await expectError(login, 401, 'invalid_credentials');
  });

  it('rolls back every delete when the batch fails partway through', async () => {
    const ctx = createLearningTestContext();
    const registered = await registerUser(ctx);
    const token = registered.body.session.token;
    const userId = registered.body.user.id;

    const sync = await ctx.app.fetch(
      learningRequest('/v1/learning/sync', {
        method: 'PUT',
        headers: jsonHeaders(token),
        body: JSON.stringify({ baseRevision: 0, data: { words: ['apple'] } }),
      }),
    );
    expect(sync.status).toBe(200);

    // Force the final DELETE FROM learning_users to fail after the earlier
    // statements in the batch have already run.
    ctx.db.exec(
      `CREATE TRIGGER fail_user_delete BEFORE DELETE ON learning_users
       BEGIN SELECT RAISE(ABORT, 'forced delete failure'); END`,
    );

    const failed = await ctx.app.fetch(
      learningRequest('/v1/learning/me', {
        method: 'DELETE',
        headers: { Authorization: `Bearer ${token}` },
      }),
    );
    await expectError(failed, 500, 'internal_error');

    const sessions = queryRow<{ count: number }>(
      ctx,
      'SELECT COUNT(*) AS count FROM learning_account_sessions WHERE user_id = ?',
      userId,
    );
    const snapshots = queryRow<{ count: number }>(
      ctx,
      'SELECT COUNT(*) AS count FROM learning_snapshots WHERE user_id = ?',
      userId,
    );
    expect(sessions?.count).toBe(1);
    expect(snapshots?.count).toBe(1);

    // Removing the fault lets the same request complete.
    ctx.db.exec('DROP TRIGGER fail_user_delete');
    const retried = await ctx.app.fetch(
      learningRequest('/v1/learning/me', {
        method: 'DELETE',
        headers: { Authorization: `Bearer ${token}` },
      }),
    );
    expect(retried.status).toBe(204);
  });

  it('requires a valid Bearer token', async () => {
    const ctx = createLearningTestContext();
    const response = await ctx.app.fetch(
      learningRequest('/v1/learning/me', { method: 'DELETE' }),
    );
    await expectError(response, 401, 'session_unauthorized');
  });
});
