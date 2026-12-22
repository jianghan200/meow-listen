import { describe, expect, it } from 'vitest';
import { sha256Base64Url } from '../src/crypto';
import {
  TEST_CLIENT_ID,
  TEST_CLIENT_SECRET,
  TEST_CLOCK_START,
  TEST_ENCRYPTION_KEY,
  TEST_PUBLIC_BASE_URL,
  TEST_REDIRECT_URI,
  createTestContext,
  makeRequest,
  standardBase64,
} from './helpers';
import {
  ACCESS_OLD,
  INITIAL_PATHS,
  INITIAL_SCOPE,
  PROFILE_AVATAR_URL,
  PROFILE_NAME,
  RAW_SECRET,
  SUCCESS_DEEPLINK,
  authorizeSessionViaApi,
  createSessionViaApi,
  logoutRequest,
  sessionApiRequest,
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

function expectJsonTransport(response: Response): void {
  expect(response.headers.get('content-type')).toContain('application/json');
  expect(response.headers.get('cache-control')).toBe('no-store');
  expect(response.headers.get('access-control-allow-origin')).toBeNull();
}

describe('health and routing', () => {
  it('reports healthy JSON with no-store and no permissive CORS', async () => {
    const ctx = createTestContext();
    const response = await ctx.app.fetch(makeRequest('/health'));

    expect(response.status).toBe(200);
    expectJsonTransport(response);
    await expect(response.json()).resolves.toEqual({ ok: true });
  });

  it('returns 405 with Allow for the wrong method', async () => {
    const ctx = createTestContext();
    const response = await ctx.app.fetch(
      makeRequest('/health', { method: 'POST' }),
    );

    expect(response.status).toBe(405);
    expect(response.headers.get('allow')).toBe('GET');
    await expectError(response, 405, 'method_not_allowed');
  });

  it('returns a JSON 404 for an unknown path', async () => {
    const ctx = createTestContext();
    const response = await ctx.app.fetch(makeRequest('/nope'));

    await expectError(response, 404, 'not_found');
  });
});

describe('POST /v1/sessions', () => {
  it('creates a pending session and returns the authorize URL', async () => {
    const ctx = createTestContext();
    const secretHash = await sha256Base64Url(RAW_SECRET);
    const response = await ctx.app.fetch(
      sessionApiRequest('POST', '/v1/sessions', null, { secretHash }),
    );

    expect(response.status).toBe(201);
    expectJsonTransport(response);

    const body = (await response.json()) as {
      sessionId: string;
      authorizeUrl: string;
    };
    expect(body.sessionId).toMatch(/^[A-Za-z0-9_-]{32}$/);
    expect(body.authorizeUrl).toBe(
      `${TEST_PUBLIC_BASE_URL}/oauth/baidu/start?session=${body.sessionId}`,
    );
    expect(Object.keys(body).sort()).toEqual(['authorizeUrl', 'sessionId']);

    const session = await ctx.store.getSessionById(body.sessionId);
    expect(session).not.toBeNull();
    expect(session).toMatchObject({
      id: body.sessionId,
      secretHash,
      oauthState: expect.stringMatching(/^[A-Za-z0-9_-]{43}$/),
      status: 'pending',
      encryptedAccessToken: null,
      encryptedRefreshToken: null,
      tokenExpiresAt: null,
      scope: null,
      authorizedPaths: [],
      profileName: null,
      profileAvatarUrl: null,
      refreshLockAt: null,
      createdAt: TEST_CLOCK_START,
      updatedAt: TEST_CLOCK_START,
    });

    // Only the SHA-256 hash is stored, never the raw device secret.
    expect(JSON.stringify(session)).not.toContain(RAW_SECRET);
  });

  it.each([
    ['empty body', ''],
    ['malformed JSON', '{'],
    ['JSON array', '[]'],
    ['missing secretHash', '{}'],
    ['non-string secretHash', JSON.stringify({ secretHash: 7 })],
    ['short secretHash', JSON.stringify({ secretHash: 'abc' })],
    ['padded secretHash', JSON.stringify({ secretHash: `${'A'.repeat(43)}=` })],
    [
      'non-canonical final character',
      JSON.stringify({ secretHash: `${'A'.repeat(42)}B` }),
    ],
  ])('rejects %s with 400 invalid_request', async (_label, body) => {
    const ctx = createTestContext();
    const response = await ctx.app.fetch(
      makeRequest('/v1/sessions', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body,
      }),
    );

    expect(response.status).toBe(400);
    await expectError(response, 400, 'invalid_request');
  });

  it('limits request bodies and returns 413 payload_too_large', async () => {
    const ctx = createTestContext();
    const response = await ctx.app.fetch(
      makeRequest('/v1/sessions', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ secretHash: 'A'.repeat(5000) }),
      }),
    );

    expect(response.status).toBe(413);
    await expectError(response, 413, 'payload_too_large');
  });

  it('normalizes a trailing slash on PUBLIC_BASE_URL', async () => {
    const ctx = createTestContext({
      env: { PUBLIC_BASE_URL: `${TEST_PUBLIC_BASE_URL}/` },
    });
    const secretHash = await sha256Base64Url(RAW_SECRET);
    const response = await ctx.app.fetch(
      sessionApiRequest('POST', '/v1/sessions', null, { secretHash }),
    );
    const body = (await response.json()) as {
      sessionId: string;
      authorizeUrl: string;
    };

    expect(body.authorizeUrl).toBe(
      `${TEST_PUBLIC_BASE_URL}/oauth/baidu/start?session=${body.sessionId}`,
    );
  });

  const invalidKeyCases: Array<[string, string | undefined]> = [
    ['missing TOKEN_ENCRYPTION_KEY', undefined],
    ['non-base64 TOKEN_ENCRYPTION_KEY', 'not-a-b64-key'],
    ['short TOKEN_ENCRYPTION_KEY', standardBase64(new Uint8Array(16))],
  ];

  it.each(invalidKeyCases)(
    'fails closed with 503 for a %s',
    async (_label, badKey) => {
      const ctx = createTestContext({
        env: { TOKEN_ENCRYPTION_KEY: badKey },
      });

      const health = await ctx.app.fetch(makeRequest('/health'));
      expect(health.status).toBe(200);

      const secretHash = await sha256Base64Url(RAW_SECRET);
      const response = await ctx.app.fetch(
        sessionApiRequest('POST', '/v1/sessions', null, { secretHash }),
      );

      expect(response.status).toBe(503);
      expect(response.headers.get('cache-control')).toBe('no-store');
      const text = await response.text();
      expect(text).toBe(JSON.stringify({ error: 'server_misconfigured' }));
      expect(text).not.toContain(TEST_CLIENT_SECRET);
      expect(text).not.toContain(TEST_ENCRYPTION_KEY);
      if (badKey !== undefined) {
        expect(text).not.toContain(badKey);
      }
    },
  );

  it('rejects an unsafe APP_RESULT_DEEPLINK scheme at runtime', async () => {
    const ctx = createTestContext({
      env: { APP_RESULT_DEEPLINK: 'javascript:alert(1)' },
    });
    const secretHash = await sha256Base64Url(RAW_SECRET);
    const response = await ctx.app.fetch(
      sessionApiRequest('POST', '/v1/sessions', null, { secretHash }),
    );

    await expectError(response, 503, 'server_misconfigured');
  });
});

describe('GET /oauth/baidu/start', () => {
  it('redirects a pending session to Baidu directory authorization', async () => {
    const ctx = createTestContext();
    const created = await createSessionViaApi(ctx);

    const response = await ctx.app.fetch(
      makeRequest(`/oauth/baidu/start?session=${created.sessionId}`),
    );

    expect(response.status).toBe(302);
    expect(response.headers.get('cache-control')).toBe('no-store');
    expect(response.headers.get('access-control-allow-origin')).toBeNull();
    expect(response.headers.get('location')).toBe(
      `https://pan.baidu.com/union/oauth/authorize?client_id=${encodeURIComponent(
        TEST_CLIENT_ID,
      )}&redirect_uri=${encodeURIComponent(
        TEST_REDIRECT_URI,
      )}&state=${created.session.oauthState}&show_dir=1`,
    );
    expect(ctx.calls).toHaveLength(0);
  });

  it.each([
    ['missing parameter', '/oauth/baidu/start'],
    ['unknown session', `/oauth/baidu/start?session=${'A'.repeat(32)}`],
    ['malformed session', '/oauth/baidu/start?session=not%20valid'],
    ['oversized session', `/oauth/baidu/start?session=${'A'.repeat(500)}`],
  ])('returns a plain 404 for %s', async (_label, path) => {
    const ctx = createTestContext();
    const response = await ctx.app.fetch(makeRequest(path));

    expect(response.status).toBe(404);
    expect(response.headers.get('location')).toBeNull();
    expect(response.headers.get('cache-control')).toBe('no-store');
    expect(response.headers.get('content-type')).toContain('text/plain');
    const text = await response.text();
    expect(text).toBe('Session not found.');
    expect(text).not.toContain('A'.repeat(20));
    expect(ctx.calls).toHaveLength(0);
  });

  it('redirects an already authorized session to the app success deeplink', async () => {
    const ctx = createTestContext();
    const authorized = await authorizeSessionViaApi(ctx);

    const response = await ctx.app.fetch(
      makeRequest(`/oauth/baidu/start?session=${authorized.sessionId}`),
    );

    expect(response.status).toBe(302);
    expect(response.headers.get('location')).toBe(SUCCESS_DEEPLINK);
    expect(response.headers.get('cache-control')).toBe('no-store');
    expect(ctx.calls).toHaveLength(0);
  });
});

describe('POST /v1/sessions/:id/token', () => {
  it('rejects a pending session with 409 authorization_pending', async () => {
    const ctx = createTestContext();
    const created = await createSessionViaApi(ctx);
    const response = await ctx.app.fetch(tokenRequest(created.sessionId));

    expect(response.status).toBe(409);
    await expectError(response, 409, 'authorization_pending');
  });

  it('returns 401 session_unauthorized for missing, wrong, or unknown auth', async () => {
    const ctx = createTestContext();
    const created = await createSessionViaApi(ctx);

    const wrongSecret = await ctx.app.fetch(
      tokenRequest(created.sessionId, 'not-the-device-secret'),
    );
    const missingSecret = await ctx.app.fetch(
      tokenRequest(created.sessionId, null),
    );
    const unknownSession = await ctx.app.fetch(
      tokenRequest('B'.repeat(32)),
    );
    const malformedSessionId = await ctx.app.fetch(
      tokenRequest('not%20valid'),
    );

    await expectError(wrongSecret, 401, 'session_unauthorized');
    await expectError(missingSecret, 401, 'session_unauthorized');
    await expectError(unknownSession, 401, 'session_unauthorized');
    await expectError(malformedSessionId, 401, 'session_unauthorized');
  });

  it('returns the decrypted access token for an authorized session', async () => {
    const ctx = createTestContext();
    const authorized = await authorizeSessionViaApi(ctx);

    const response = await ctx.app.fetch(
      tokenRequest(authorized.sessionId),
    );

    expect(response.status).toBe(200);
    expectJsonTransport(response);
    const body = (await response.json()) as Record<string, unknown>;
    expect(body).toEqual({
      sessionId: authorized.sessionId,
      accessToken: ACCESS_OLD,
      expiresAt: TEST_CLOCK_START + 3600 * 1000,
      scope: INITIAL_SCOPE,
      authorizedPaths: INITIAL_PATHS,
      profile: {
        name: PROFILE_NAME,
        avatarUrl: PROFILE_AVATAR_URL,
      },
    });
    expect(body).not.toHaveProperty('refreshToken');
    expect(ctx.calls).toHaveLength(0);

    const wrongSecret = await ctx.app.fetch(
      tokenRequest(authorized.sessionId, 'wrong-secret-again'),
    );
    await expectError(wrongSecret, 401, 'session_unauthorized');
  });
});

describe('DELETE /v1/sessions/:id', () => {
  it('deletes an authorized session and invalidates both token endpoints', async () => {
    const ctx = createTestContext();
    const authorized = await authorizeSessionViaApi(ctx);

    const response = await ctx.app.fetch(
      logoutRequest(authorized.sessionId),
    );
    expect(response.status).toBe(204);
    expect(response.headers.get('cache-control')).toBe('no-store');
    expect(await response.text()).toBe('');
    await expect(
      ctx.store.getSessionById(authorized.sessionId),
    ).resolves.toBeNull();

    const token = await ctx.app.fetch(tokenRequest(authorized.sessionId));
    const refresh = await ctx.app.fetch(
      tokenRequest(authorized.sessionId, RAW_SECRET, 'refresh'),
    );
    await expectError(token, 401, 'session_unauthorized');
    await expectError(refresh, 401, 'session_unauthorized');
    expect(ctx.calls).toHaveLength(0);
  });

  it('rejects missing, wrong, and unknown session credentials', async () => {
    const ctx = createTestContext();
    const created = await createSessionViaApi(ctx);

    const wrong = await ctx.app.fetch(
      logoutRequest(created.sessionId, 'wrong-secret'),
    );
    const missing = await ctx.app.fetch(
      logoutRequest(created.sessionId, null),
    );
    const unknown = await ctx.app.fetch(
      logoutRequest('C'.repeat(32)),
    );

    await expectError(wrong, 401, 'session_unauthorized');
    await expectError(missing, 401, 'session_unauthorized');
    await expectError(unknown, 401, 'session_unauthorized');
    await expect(
      ctx.store.getSessionById(created.sessionId),
    ).resolves.not.toBeNull();
  });
});
