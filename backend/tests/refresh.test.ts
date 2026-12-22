import { describe, expect, it } from 'vitest';
import { REFRESH_LOCK_STALE_MS } from '../src/app';
import {
  BAIDU_REFRESH_TOKEN_URL,
  BAIDU_USER_AGENT,
} from '../src/baidu';
import { decryptToken } from '../src/crypto';
import type { FetchHandler } from './helpers';
import {
  TEST_CLIENT_ID,
  TEST_CLIENT_SECRET,
  TEST_CLOCK_START,
  TEST_ENCRYPTION_KEY_BYTES,
  createTestContext,
  deferred,
  parseRequestBody,
  upstreamJson,
} from './helpers';
import {
  ACCESS_NEW,
  ACCESS_NEWER,
  ACCESS_OLD,
  FIRST_REFRESH_RESPONSE,
  PROFILE_AVATAR_URL,
  PROFILE_NAME,
  RAW_SECRET,
  REFRESH_NEW,
  REFRESH_NEWER,
  REFRESH_OLD,
  REFRESHED_PATHS,
  REFRESHED_SCOPE,
  SECOND_REFRESH_RESPONSE,
  authorizeSessionViaApi,
  createSessionViaApi,
  tokenRequest,
} from './flows';

async function expectError(
  response: Response,
  status: number,
  error: string,
): Promise<void> {
  expect(response.status).toBe(status);
  expect(response.headers.get('cache-control')).toBe('no-store');
  await expect(response.json()).resolves.toEqual({ error });
}

function refreshRequest(
  sessionId: string,
  rawSecret: string | null = RAW_SECRET,
): Request {
  return tokenRequest(sessionId, rawSecret, 'refresh');
}

describe('POST /v1/sessions/:id/refresh', () => {
  it('rotates the refresh token, persists both tokens atomically, and clears the lock', async () => {
    const ctx = createTestContext();
    const authorized = await authorizeSessionViaApi(ctx);
    const initial = await ctx.store.getSessionById(authorized.sessionId);
    expect(initial).not.toBeNull();

    ctx.clock.now = TEST_CLOCK_START + 5_000;
    const responses = [FIRST_REFRESH_RESPONSE, SECOND_REFRESH_RESPONSE];
    let callIndex = 0;
    ctx.setFetch((url, init) => {
      expect(url).toBe(BAIDU_REFRESH_TOKEN_URL);
      expect(init?.method).toBe('POST');
      const headers = new Headers(init?.headers);
      expect(headers.get('content-type')).toBe('application/json');
      expect(headers.get('user-agent')).toBe(BAIDU_USER_AGENT);
      const response = responses[callIndex];
      callIndex += 1;
      if (response === undefined) {
        throw new Error('Unexpected extra refresh request');
      }
      return upstreamJson(response);
    });

    const first = await ctx.app.fetch(
      refreshRequest(authorized.sessionId),
    );
    expect(first.status).toBe(200);
    expect(first.headers.get('cache-control')).toBe('no-store');
    expect(first.headers.get('access-control-allow-origin')).toBeNull();

    const firstBody = (await first.json()) as Record<string, unknown>;
    expect(firstBody).toEqual({
      sessionId: authorized.sessionId,
      accessToken: ACCESS_NEW,
      expiresAt: TEST_CLOCK_START + 5_000 + 7200 * 1000,
      scope: REFRESHED_SCOPE,
      authorizedPaths: REFRESHED_PATHS,
      profile: { name: PROFILE_NAME, avatarUrl: PROFILE_AVATAR_URL },
    });
    expect(firstBody).not.toHaveProperty('refreshToken');
    expect(ctx.calls).toHaveLength(1);
    expect(parseRequestBody(ctx.calls[0]!.init)).toEqual({
      client_id: TEST_CLIENT_ID,
      client_secret: TEST_CLIENT_SECRET,
      refresh_token: REFRESH_OLD,
    });

    const afterFirst = await ctx.store.getSessionById(authorized.sessionId);
    expect(afterFirst).not.toBeNull();
    expect(afterFirst!.refreshLockAt).toBeNull();
    expect(afterFirst!.updatedAt).toBe(ctx.clock.now);
    expect(afterFirst!.encryptedAccessToken).not.toBe(
      initial!.encryptedAccessToken,
    );
    expect(afterFirst!.encryptedRefreshToken).not.toBe(
      initial!.encryptedRefreshToken,
    );
    expect(afterFirst!.encryptedAccessToken).not.toContain(ACCESS_NEW);
    expect(afterFirst!.encryptedRefreshToken).not.toContain(REFRESH_NEW);
    for (const oldToken of [ACCESS_OLD, REFRESH_OLD]) {
      expect(JSON.stringify(afterFirst)).not.toContain(oldToken);
    }
    expect(JSON.stringify(afterFirst)).not.toContain(ACCESS_NEW);
    expect(JSON.stringify(afterFirst)).not.toContain(REFRESH_NEW);

    await expect(
      decryptToken(
        afterFirst!.encryptedAccessToken!,
        TEST_ENCRYPTION_KEY_BYTES,
        { sessionId: authorized.sessionId, kind: 'access' },
      ),
    ).resolves.toBe(ACCESS_NEW);
    await expect(
      decryptToken(
        afterFirst!.encryptedRefreshToken!,
        TEST_ENCRYPTION_KEY_BYTES,
        { sessionId: authorized.sessionId, kind: 'refresh' },
      ),
    ).resolves.toBe(REFRESH_NEW);

    const tokenAfterFirst = await ctx.app.fetch(
      tokenRequest(authorized.sessionId),
    );
    await expect(tokenAfterFirst.json()).resolves.toMatchObject({
      accessToken: ACCESS_NEW,
      expiresAt: TEST_CLOCK_START + 5_000 + 7200 * 1000,
      scope: REFRESHED_SCOPE,
      authorizedPaths: REFRESHED_PATHS,
    });

    ctx.clock.now += 1_000;
    const second = await ctx.app.fetch(
      refreshRequest(authorized.sessionId),
    );
    expect(second.status).toBe(200);
    await expect(second.json()).resolves.toEqual({
      sessionId: authorized.sessionId,
      accessToken: ACCESS_NEWER,
      expiresAt: TEST_CLOCK_START + 6_000 + 1800 * 1000,
      scope: 'scope after second rotation',
      authorizedPaths: ['/apps/meow-listen', '/second-rotation'],
      profile: { name: PROFILE_NAME, avatarUrl: PROFILE_AVATAR_URL },
    });

    expect(ctx.calls).toHaveLength(2);
    // The second refresh must present the rotated refresh token, not the old
    // single-use one. This proves the new token was persisted, not just
    // returned by the upstream response.
    expect(parseRequestBody(ctx.calls[1]!.init)).toEqual({
      client_id: TEST_CLIENT_ID,
      client_secret: TEST_CLIENT_SECRET,
      refresh_token: REFRESH_NEW,
    });

    const afterSecond = await ctx.store.getSessionById(authorized.sessionId);
    expect(afterSecond?.refreshLockAt).toBeNull();
    await expect(
      decryptToken(
        afterSecond!.encryptedRefreshToken!,
        TEST_ENCRYPTION_KEY_BYTES,
        { sessionId: authorized.sessionId, kind: 'refresh' },
      ),
    ).resolves.toBe(REFRESH_NEWER);

    const tokenAfterSecond = await ctx.app.fetch(
      tokenRequest(authorized.sessionId),
    );
    await expect(tokenAfterSecond.json()).resolves.toMatchObject({
      accessToken: ACCESS_NEWER,
    });
  });

  it('marks the session needs_reauth and erases tokens when Baidu rejects the refresh token', async () => {
    const ctx = createTestContext();
    const authorized = await authorizeSessionViaApi(ctx);
    ctx.setFetch(() =>
      upstreamJson({
        errno: 111,
        errmsg: 'refresh-token-rejected-secret-detail',
      }),
    );

    const response = await ctx.app.fetch(
      refreshRequest(authorized.sessionId),
    );

    expect(response.status).toBe(401);
    expect(response.headers.get('cache-control')).toBe('no-store');
    const rawBody = await response.text();
    expect(rawBody).toBe(JSON.stringify({ error: 'reauth_required' }));
    expect(rawBody).not.toContain('refresh-token-rejected-secret-detail');
    expect(ctx.calls).toHaveLength(1);

    const session = await ctx.store.getSessionById(authorized.sessionId);
    expect(session).toMatchObject({
      status: 'needs_reauth',
      encryptedAccessToken: null,
      encryptedRefreshToken: null,
      tokenExpiresAt: null,
      refreshLockAt: null,
    });

    const tokenResponse = await ctx.app.fetch(
      tokenRequest(authorized.sessionId),
    );
    await expectError(tokenResponse, 401, 'reauth_required');

    const secondRefresh = await ctx.app.fetch(
      refreshRequest(authorized.sessionId),
    );
    await expectError(secondRefresh, 401, 'reauth_required');
    expect(ctx.calls).toHaveLength(1);
  });

  it('rejects wrong, missing, and unknown credentials without acquiring the lock', async () => {
    const ctx = createTestContext();
    const authorized = await authorizeSessionViaApi(ctx);

    await expectError(
      await ctx.app.fetch(
        refreshRequest(authorized.sessionId, 'wrong-secret'),
      ),
      401,
      'session_unauthorized',
    );
    await expectError(
      await ctx.app.fetch(refreshRequest(authorized.sessionId, null)),
      401,
      'session_unauthorized',
    );
    await expectError(
      await ctx.app.fetch(refreshRequest('D'.repeat(32))),
      401,
      'session_unauthorized',
    );

    expect(ctx.calls).toHaveLength(0);
    const session = await ctx.store.getSessionById(authorized.sessionId);
    expect(session?.status).toBe('authorized');
    expect(session?.refreshLockAt).toBeNull();
  });

  it('rejects a pending session with 409 authorization_pending', async () => {
    const ctx = createTestContext();
    const pending = await createSessionViaApi(ctx);

    await expectError(
      await ctx.app.fetch(refreshRequest(pending.sessionId)),
      409,
      'authorization_pending',
    );
    expect(ctx.calls).toHaveLength(0);
    const session = await ctx.store.getSessionById(pending.sessionId);
    expect(session?.refreshLockAt).toBeNull();
  });
});

describe('refresh upstream failures', () => {
  const scenarios: Array<[string, FetchHandler]> = [
    [
      'network errors',
      () => {
        throw new Error('network unavailable');
      },
    ],
    [
      'HTTP 5xx responses even with an errno-like JSON body',
      () => upstreamJson({ errno: 999, errmsg: 'upstream-down' }, 503),
    ],
    [
      'invalid JSON responses',
      () =>
        new Response('<html>not json</html>', {
          status: 200,
          headers: { 'Content-Type': 'text/html' },
        }),
    ],
    [
      'successful responses that omit the new refresh token',
      () =>
        upstreamJson({
          errno: 0,
          access_token: ACCESS_NEW,
          expires_in: 3600,
        }),
    ],
    [
      'successful responses that omit errno',
      () =>
        upstreamJson({
          access_token: ACCESS_NEW,
          refresh_token: REFRESH_NEW,
          expires_in: 3600,
        }),
    ],
  ];

  it.each(scenarios)(
    'clears the lock, preserves tokens, and returns 502 for %s',
    async (_label, handler) => {
      const ctx = createTestContext();
      const authorized = await authorizeSessionViaApi(ctx);
      const before = await ctx.store.getSessionById(authorized.sessionId);
      expect(before).not.toBeNull();
      ctx.setFetch(handler);

      const response = await ctx.app.fetch(
        refreshRequest(authorized.sessionId),
      );

      expect(response.status).toBe(502);
      expect(response.headers.get('cache-control')).toBe('no-store');
      const text = await response.text();
      expect(text).toBe(JSON.stringify({ error: 'upstream_unavailable' }));
      expect(ctx.calls).toHaveLength(1);

      const after = await ctx.store.getSessionById(authorized.sessionId);
      expect(after).toMatchObject({
        status: 'authorized',
        encryptedAccessToken: before!.encryptedAccessToken,
        encryptedRefreshToken: before!.encryptedRefreshToken,
        tokenExpiresAt: before!.tokenExpiresAt,
        refreshLockAt: null,
      });

      const tokenResponse = await ctx.app.fetch(
        tokenRequest(authorized.sessionId),
      );
      expect(tokenResponse.status).toBe(200);
      await expect(tokenResponse.json()).resolves.toMatchObject({
        accessToken: ACCESS_OLD,
      });
      expect(ctx.calls).toHaveLength(1);

      // A retry succeeds, proving the failed attempt left no lock and no
      // unusable half-rotated token state behind.
      ctx.setFetch(() => upstreamJson(FIRST_REFRESH_RESPONSE));
      const retry = await ctx.app.fetch(
        refreshRequest(authorized.sessionId),
      );
      expect(retry.status).toBe(200);
      await expect(retry.json()).resolves.toMatchObject({
        accessToken: ACCESS_NEW,
      });
    },
  );
});

describe('refresh concurrency control', () => {
  it('returns 429 refresh_in_progress while another refresh owns the session lock', async () => {
    const ctx = createTestContext();
    const authorized = await authorizeSessionViaApi(ctx);
    const upstreamStarted = deferred<void>();
    const upstreamResponse = deferred<Response>();
    let upstreamRequests = 0;

    ctx.setFetch((url) => {
      if (url !== BAIDU_REFRESH_TOKEN_URL) {
        throw new Error('Unexpected upstream request');
      }
      upstreamRequests += 1;
      upstreamStarted.resolve(undefined);
      return upstreamResponse.promise;
    });

    const firstPromise = ctx.app.fetch(
      refreshRequest(authorized.sessionId),
    );
    await upstreamStarted.promise;

    const during = await ctx.store.getSessionById(authorized.sessionId);
    expect(during?.refreshLockAt).toBe(ctx.clock.now);

    const second = await ctx.app.fetch(
      refreshRequest(authorized.sessionId),
    );
    expect(second.status).toBe(429);
    expect(second.headers.get('retry-after')).toBe('2');
    expect(second.headers.get('cache-control')).toBe('no-store');
    await expect(second.json()).resolves.toEqual({
      error: 'refresh_in_progress',
    });
    expect(upstreamRequests).toBe(1);

    const stillLocked = await ctx.store.getSessionById(authorized.sessionId);
    expect(stillLocked?.refreshLockAt).toBe(ctx.clock.now);

    upstreamResponse.resolve(upstreamJson(FIRST_REFRESH_RESPONSE));
    const first = await firstPromise;
    expect(first.status).toBe(200);
    await expect(first.json()).resolves.toMatchObject({
      accessToken: ACCESS_NEW,
    });

    const afterFirst = await ctx.store.getSessionById(authorized.sessionId);
    expect(afterFirst).toMatchObject({
      status: 'authorized',
      refreshLockAt: null,
    });
    await expect(
      decryptToken(
        afterFirst!.encryptedRefreshToken!,
        TEST_ENCRYPTION_KEY_BYTES,
        { sessionId: authorized.sessionId, kind: 'refresh' },
      ),
    ).resolves.toBe(REFRESH_NEW);

    // The completed refresh released the lock, so a later call can proceed.
    ctx.setFetch(() => upstreamJson(SECOND_REFRESH_RESPONSE));
    const third = await ctx.app.fetch(
      refreshRequest(authorized.sessionId),
    );
    expect(third.status).toBe(200);
    await expect(third.json()).resolves.toMatchObject({
      accessToken: ACCESS_NEWER,
    });
  });

  it('takes over a stale lock left by a crashed refresh', async () => {
    const ctx = createTestContext();
    const authorized = await authorizeSessionViaApi(ctx);
    const staleLockAt = ctx.clock.now - REFRESH_LOCK_STALE_MS - 1;
    await expect(
      ctx.store.acquireRefreshLock({
        id: authorized.sessionId,
        secretHash: authorized.secretHash,
        lockAt: staleLockAt,
        staleBefore: staleLockAt - 1,
      }),
    ).resolves.toBe(true);

    ctx.setFetch(() => upstreamJson(FIRST_REFRESH_RESPONSE));
    const response = await ctx.app.fetch(
      refreshRequest(authorized.sessionId),
    );

    expect(response.status).toBe(200);
    await expect(response.json()).resolves.toMatchObject({
      accessToken: ACCESS_NEW,
    });
    const after = await ctx.store.getSessionById(authorized.sessionId);
    expect(after?.refreshLockAt).toBeNull();
    expect(ctx.calls).toHaveLength(1);
  });
});
