import { describe, expect, it, vi } from 'vitest';
import {
  BAIDU_DEFAULT_EXPIRES_IN_SECONDS,
  BAIDU_CODE2TOKEN_URL,
  BAIDU_USER_AGENT,
  BAIDU_USER_INFO_URL,
} from '../src/baidu';
import { decryptToken } from '../src/crypto';
import type { FetchHandler } from './helpers';
import {
  TEST_CLIENT_ID,
  TEST_CLIENT_SECRET,
  TEST_CLOCK_START,
  TEST_ENCRYPTION_KEY_BYTES,
  TEST_REDIRECT_URI,
  createTestContext,
  parseRequestBody,
  upstreamJson,
} from './helpers';
import {
  ACCESS_OLD,
  AUTH_CODE,
  INITIAL_PATHS,
  INITIAL_SCOPE,
  PROFILE_AVATAR_URL,
  PROFILE_NAME,
  RAW_SECRET,
  REFRESH_OLD,
  SUCCESS_DEEPLINK,
  authorizeSessionViaApi,
  baiduOAuthHandler,
  createSessionViaApi,
  errorDeeplink,
  oauthCallbackRequest,
  tokenRequest,
} from './flows';

describe('GET /oauth/baidu/callback', () => {
  it('completes authorization, stores encrypted tokens, and returns only a safe deeplink', async () => {
    const ctx = createTestContext();
    const created = await createSessionViaApi(ctx);
    ctx.setFetch(baiduOAuthHandler());

    const response = await ctx.app.fetch(
      oauthCallbackRequest({
        code: AUTH_CODE,
        state: created.session.oauthState,
      }),
    );

    expect(response.status).toBe(302);
    expect(response.headers.get('cache-control')).toBe('no-store');
    expect(response.headers.get('access-control-allow-origin')).toBeNull();
    expect(response.headers.get('location')).toBe(SUCCESS_DEEPLINK);
    expect(await response.text()).toBe('');

    const location = response.headers.get('location') ?? '';
    for (const sensitive of [
      AUTH_CODE,
      ACCESS_OLD,
      REFRESH_OLD,
      RAW_SECRET,
      created.session.oauthState,
    ]) {
      expect(location).not.toContain(sensitive);
      for (const value of response.headers.values()) {
        expect(value).not.toContain(sensitive);
      }
    }

    expect(ctx.calls).toHaveLength(2);

    const exchangeCall = ctx.calls[0]!;
    expect(exchangeCall.url).toBe(BAIDU_CODE2TOKEN_URL);
    expect(exchangeCall.init?.method).toBe('POST');
    const exchangeHeaders = new Headers(exchangeCall.init?.headers);
    expect(exchangeHeaders.get('content-type')).toBe('application/json');
    expect(exchangeHeaders.get('user-agent')).toBe(BAIDU_USER_AGENT);
    expect(parseRequestBody(exchangeCall.init)).toEqual({
      client_id: TEST_CLIENT_ID,
      client_secret: TEST_CLIENT_SECRET,
      code: AUTH_CODE,
      redirect_uri: TEST_REDIRECT_URI,
      state: created.session.oauthState,
    });

    const profileCall = ctx.calls[1]!;
    expect(profileCall.init?.method).toBe('GET');
    const profileUrl = new URL(profileCall.url);
    expect(`${profileUrl.origin}${profileUrl.pathname}`).toBe(
      BAIDU_USER_INFO_URL,
    );
    expect(profileUrl.searchParams.get('method')).toBe('uinfo');
    expect(profileUrl.searchParams.get('access_token')).toBe(ACCESS_OLD);
    expect(profileUrl.searchParams.get('vip_version')).toBe('v2');
    expect(new Headers(profileCall.init?.headers).get('user-agent')).toBe(
      BAIDU_USER_AGENT,
    );

    const session = await ctx.store.getSessionById(created.sessionId);
    expect(session).not.toBeNull();
    expect(session).toMatchObject({
      status: 'authorized',
      tokenExpiresAt: TEST_CLOCK_START + 3600 * 1000,
      scope: INITIAL_SCOPE,
      authorizedPaths: INITIAL_PATHS,
      profileName: PROFILE_NAME,
      profileAvatarUrl: PROFILE_AVATAR_URL,
      refreshLockAt: null,
    });
    expect(session!.encryptedAccessToken).toMatch(/^v1\./);
    expect(session!.encryptedRefreshToken).toMatch(/^v1\./);
    expect(session!.encryptedAccessToken).not.toContain(ACCESS_OLD);
    expect(session!.encryptedRefreshToken).not.toContain(REFRESH_OLD);
    expect(JSON.stringify(session)).not.toContain(ACCESS_OLD);
    expect(JSON.stringify(session)).not.toContain(REFRESH_OLD);
    expect(JSON.stringify(session)).not.toContain(AUTH_CODE);
    expect(JSON.stringify(session)).not.toContain(RAW_SECRET);

    await expect(
      decryptToken(
        session!.encryptedAccessToken!,
        TEST_ENCRYPTION_KEY_BYTES,
        { sessionId: created.sessionId, kind: 'access' },
      ),
    ).resolves.toBe(ACCESS_OLD);
    await expect(
      decryptToken(
        session!.encryptedRefreshToken!,
        TEST_ENCRYPTION_KEY_BYTES,
        { sessionId: created.sessionId, kind: 'refresh' },
      ),
    ).resolves.toBe(REFRESH_OLD);

    // The access token is available to the authenticated app, but the Baidu
    // refresh token is never returned.
    const tokenResponse = await ctx.app.fetch(
      tokenRequest(created.sessionId),
    );
    expect(tokenResponse.status).toBe(200);
    const tokenBody = (await tokenResponse.json()) as Record<string, unknown>;
    expect(tokenBody).toEqual({
      sessionId: created.sessionId,
      accessToken: ACCESS_OLD,
      expiresAt: TEST_CLOCK_START + 3600 * 1000,
      scope: INITIAL_SCOPE,
      authorizedPaths: INITIAL_PATHS,
      profile: { name: PROFILE_NAME, avatarUrl: PROFILE_AVATAR_URL },
    });
    expect(tokenBody).not.toHaveProperty('refreshToken');
  });

  it('treats a repeated callback for an authorized session as idempotent', async () => {
    const ctx = createTestContext();
    const authorized = await authorizeSessionViaApi(ctx);

    ctx.setFetch(() => {
      throw new Error('Unexpected upstream request');
    });
    const response = await ctx.app.fetch(
      oauthCallbackRequest({
        code: 'a-different-code',
        state: authorized.session.oauthState,
      }),
    );

    expect(response.status).toBe(302);
    expect(response.headers.get('location')).toBe(SUCCESS_DEEPLINK);
    expect(ctx.calls).toHaveLength(0);
  });

  it('still authorizes when the best-effort profile fetch fails', async () => {
    const ctx = createTestContext();
    const created = await createSessionViaApi(ctx);
    ctx.setFetch(baiduOAuthHandler({ profileStatus: 503 }));

    const response = await ctx.app.fetch(
      oauthCallbackRequest({
        code: AUTH_CODE,
        state: created.session.oauthState,
      }),
    );

    expect(response.status).toBe(302);
    expect(response.headers.get('location')).toBe(SUCCESS_DEEPLINK);
    expect(ctx.calls).toHaveLength(2);

    const session = await ctx.store.getSessionById(created.sessionId);
    expect(session).toMatchObject({
      status: 'authorized',
      profileName: null,
      profileAvatarUrl: null,
    });

    const tokenResponse = await ctx.app.fetch(
      tokenRequest(created.sessionId),
    );
    await expect(tokenResponse.json()).resolves.toMatchObject({
      accessToken: ACCESS_OLD,
      profile: { name: null, avatarUrl: null },
    });
  });

  it('defaults a missing expires_in to 30 days and falls back to baidu_name', async () => {
    const ctx = createTestContext();
    const created = await createSessionViaApi(ctx);
    ctx.setFetch(
      baiduOAuthHandler({
        tokenResponse: {
          errno: 0,
          access_token: ACCESS_OLD,
          refresh_token: REFRESH_OLD,
          scope: 'basic',
          authorized_paths: [],
        },
        profileResponse: {
          errno: 0,
          baidu_name: 'BaiduOnlyName',
          avatar_url: '',
        },
      }),
    );

    const response = await ctx.app.fetch(
      oauthCallbackRequest({
        code: AUTH_CODE,
        state: created.session.oauthState,
      }),
    );
    expect(response.status).toBe(302);
    expect(response.headers.get('location')).toBe(SUCCESS_DEEPLINK);

    const session = await ctx.store.getSessionById(created.sessionId);
    expect(session).toMatchObject({
      status: 'authorized',
      tokenExpiresAt:
        TEST_CLOCK_START + BAIDU_DEFAULT_EXPIRES_IN_SECONDS * 1000,
      scope: 'basic',
      authorizedPaths: [],
      profileName: 'BaiduOnlyName',
      profileAvatarUrl: null,
    });
  });

  it('maps Baidu denials and missing codes to access_denied without leaking query values', async () => {
    const ctx = createTestContext();
    const created = await createSessionViaApi(ctx);
    const state = created.session.oauthState;
    const deniedQueries: Array<Record<string, string>> = [
      {
        state,
        errno: '100',
        errmsg: 'user-denied-secret-detail',
        code: AUTH_CODE,
      },
      { state },
      { state, code: '' },
    ];

    for (const query of deniedQueries) {
      const response = await ctx.app.fetch(oauthCallbackRequest(query));
      expect(response.status).toBe(302);
      expect(response.headers.get('location')).toBe(
        errorDeeplink('access_denied'),
      );
      expect(response.headers.get('cache-control')).toBe('no-store');
      expect(response.headers.get('location')).not.toContain(AUTH_CODE);
      expect(response.headers.get('location')).not.toContain(
        'user-denied-secret-detail',
      );
      expect(await response.text()).toBe('');
    }

    expect(ctx.calls).toHaveLength(0);
    const session = await ctx.store.getSessionById(created.sessionId);
    expect(session?.status).toBe('pending');
  });

  const invalidStateScenarios: Array<[string, Record<string, string>]> = [
    ['missing state', { code: AUTH_CODE }],
    [
      'unknown state',
      { code: AUTH_CODE, state: 'unknown-state-that-was-never-issued' },
    ],
    ['oversized state', { code: AUTH_CODE, state: 'A'.repeat(500) }],
  ];

  it.each(invalidStateScenarios)('maps %s to invalid_state without exchanging the code', async (_label, query) => {
    const ctx = createTestContext();
    await createSessionViaApi(ctx);

    const response = await ctx.app.fetch(oauthCallbackRequest(query));

    expect(response.status).toBe(302);
    expect(response.headers.get('location')).toBe(
      errorDeeplink('invalid_state'),
    );
    expect(response.headers.get('location')).not.toContain(AUTH_CODE);
    expect(ctx.calls).toHaveLength(0);
  });

  const exchangeFailureScenarios: Array<[string, FetchHandler]> = [
    [
      'Baidu errno rejection',
      (url) => {
        if (url === BAIDU_CODE2TOKEN_URL) {
          return upstreamJson({
            errno: 111,
            errmsg: 'code-was-rejected-secret-detail',
          });
        }
        throw new Error('Unexpected upstream request');
      },
    ],
    [
      'network failure',
      () => {
        throw new Error('network unavailable');
      },
    ],
    [
      'success without a refresh token',
      (url) => {
        if (url === BAIDU_CODE2TOKEN_URL) {
          return upstreamJson({
            errno: 0,
            access_token: 'token-without-refresh',
            expires_in: 3600,
          });
        }
        throw new Error('Unexpected upstream request');
      },
    ],
  ];

  it.each(exchangeFailureScenarios)(
    'returns exchange_failed for %s and leaves the session pending',
    async (_label, handler) => {
      const ctx = createTestContext();
      const created = await createSessionViaApi(ctx);
      ctx.setFetch(handler);

      const response = await ctx.app.fetch(
        oauthCallbackRequest({
          code: AUTH_CODE,
          state: created.session.oauthState,
        }),
      );

      expect(response.status).toBe(302);
      expect(response.headers.get('location')).toBe(
        errorDeeplink('exchange_failed'),
      );
      expect(response.headers.get('location')).not.toContain(AUTH_CODE);
      expect(response.headers.get('location')).not.toContain(
        'code-was-rejected-secret-detail',
      );
      expect(ctx.calls).toHaveLength(1);

      const session = await ctx.store.getSessionById(created.sessionId);
      expect(session?.status).toBe('pending');
      expect(session?.encryptedAccessToken).toBeNull();
      expect(session?.encryptedRefreshToken).toBeNull();
      expect(JSON.stringify(session)).not.toContain(AUTH_CODE);
    },
  );
});

describe('callback privacy', () => {
  it('does not write tokens, codes, errno details, or secrets to the console', async () => {
    const spies = (
      ['log', 'info', 'warn', 'error', 'debug'] as const
    ).map((method) =>
      vi.spyOn(console, method).mockImplementation(() => undefined),
    );
    const ctx = createTestContext();

    try {
      // Successful flow.
      const authorized = await authorizeSessionViaApi(ctx);
      expect(authorized.sessionId).toHaveLength(32);

      // Denied flow with sensitive-looking query values.
      const pending = await createSessionViaApi(ctx);
      const denied = await ctx.app.fetch(
        oauthCallbackRequest({
          state: pending.session.oauthState,
          errno: '100',
          errmsg: 'secret-errmsg-that-must-not-be-logged',
          code: AUTH_CODE,
        }),
      );
      expect(denied.status).toBe(302);

      // Upstream network failure.
      ctx.setFetch(() => {
        throw new Error('secret-network-detail');
      });
      const failed = await ctx.app.fetch(
        oauthCallbackRequest({
          state: pending.session.oauthState,
          code: AUTH_CODE,
        }),
      );
      expect(failed.status).toBe(302);
      expect(failed.headers.get('location')).toBe(
        errorDeeplink('exchange_failed'),
      );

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
