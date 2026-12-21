import { expect } from 'vitest';
import { SESSION_SECRET_HEADER } from '../src/app';
import {
  BAIDU_CODE2TOKEN_URL,
  BAIDU_USER_INFO_URL,
} from '../src/baidu';
import { sha256Base64Url } from '../src/crypto';
import type { SessionRecord } from '../src/store';
import {
  TEST_APP_DEEPLINK,
  makeRequest,
  upstreamJson,
} from './helpers';
import type {
  FetchHandler,
  TestContext,
} from './helpers';

export const RAW_SECRET = 'test-device-raw-session-secret';
export const AUTH_CODE = 'baidu-authorization-code-SECRET';

export const ACCESS_OLD = 'baidu-access-OLD-SECRET';
export const REFRESH_OLD = 'baidu-refresh-OLD-SECRET';
export const ACCESS_NEW = 'baidu-access-NEW-SECRET';
export const REFRESH_NEW = 'baidu-refresh-NEW-SECRET';
export const ACCESS_NEWER = 'baidu-access-NEWER-SECRET';
export const REFRESH_NEWER = 'baidu-refresh-NEWER-SECRET';

export const INITIAL_SCOPE = 'basic netdisk';
export const INITIAL_PATHS = ['/apps/meow-listen', '/'];
export const REFRESHED_SCOPE = 'scope after rotation';
export const REFRESHED_PATHS = ['/apps/meow-listen', '/new-path'];

export const PROFILE_NAME = 'MeowDisk';
export const PROFILE_AVATAR_URL = 'https://example.test/avatar.png';

export const INITIAL_TOKEN_RESPONSE: Record<string, unknown> = {
  errno: 0,
  access_token: ACCESS_OLD,
  expires_in: 3600,
  refresh_token: REFRESH_OLD,
  scope: INITIAL_SCOPE,
  authorized_paths: INITIAL_PATHS,
};

export const PROFILE_RESPONSE: Record<string, unknown> = {
  errno: 0,
  netdisk_name: PROFILE_NAME,
  baidu_name: 'BaiduUser',
  avatar_url: PROFILE_AVATAR_URL,
};

export const FIRST_REFRESH_RESPONSE: Record<string, unknown> = {
  errno: 0,
  access_token: ACCESS_NEW,
  expires_in: 7200,
  refresh_token: REFRESH_NEW,
  scope: REFRESHED_SCOPE,
  authorized_paths: REFRESHED_PATHS,
};

export const SECOND_REFRESH_RESPONSE: Record<string, unknown> = {
  errno: 0,
  access_token: ACCESS_NEWER,
  expires_in: 1800,
  refresh_token: REFRESH_NEWER,
  scope: 'scope after second rotation',
  authorized_paths: ['/apps/meow-listen', '/second-rotation'],
};

export const SUCCESS_DEEPLINK = `${TEST_APP_DEEPLINK}?status=success`;

export type OAuthErrorReason =
  | 'invalid_state'
  | 'access_denied'
  | 'exchange_failed';

export function errorDeeplink(reason: OAuthErrorReason): string {
  return `${TEST_APP_DEEPLINK}?status=error&reason=${reason}`;
}

export interface CreatedSession {
  sessionId: string;
  authorizeUrl: string;
  rawSecret: string;
  secretHash: string;
  session: SessionRecord;
}

export async function createSessionViaApi(
  ctx: TestContext,
  rawSecret: string = RAW_SECRET,
): Promise<CreatedSession> {
  const secretHash = await sha256Base64Url(rawSecret);
  const response = await ctx.app.fetch(
    makeRequest('/v1/sessions', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ secretHash }),
    }),
  );
  expect(response.status).toBe(201);

  const body = (await response.json()) as {
    sessionId: string;
    authorizeUrl: string;
  };
  const session = await ctx.store.getSessionById(body.sessionId);
  expect(session).not.toBeNull();

  return {
    sessionId: body.sessionId,
    authorizeUrl: body.authorizeUrl,
    rawSecret,
    secretHash,
    session: session!,
  };
}

export function oauthCallbackRequest(
  params: Record<string, string>,
): Request {
  const url = new URL('/oauth/baidu/callback', 'https://api.meow.test');
  for (const [key, value] of Object.entries(params)) {
    url.searchParams.set(key, value);
  }
  return new Request(url.toString());
}

export function baiduOAuthHandler(
  options: {
    tokenResponse?: Record<string, unknown>;
    profileResponse?: unknown;
    profileStatus?: number;
  } = {},
): FetchHandler {
  return (url) => {
    if (url === BAIDU_CODE2TOKEN_URL) {
      return upstreamJson(options.tokenResponse ?? INITIAL_TOKEN_RESPONSE);
    }
    if (url.startsWith(BAIDU_USER_INFO_URL)) {
      return upstreamJson(
        options.profileResponse ?? PROFILE_RESPONSE,
        options.profileStatus ?? 200,
      );
    }
    throw new Error('Unexpected upstream request');
  };
}

/**
 * Creates a session and completes OAuth with the default fake Baidu handler.
 * Clears recorded calls and restores an unexpected-fetch handler afterward so
 * tests can assert only the requests made by the code under test.
 */
export async function authorizeSessionViaApi(
  ctx: TestContext,
  rawSecret: string = RAW_SECRET,
): Promise<CreatedSession> {
  const created = await createSessionViaApi(ctx, rawSecret);
  ctx.setFetch(baiduOAuthHandler());

  const response = await ctx.app.fetch(
    oauthCallbackRequest({
      code: AUTH_CODE,
      state: created.session.oauthState,
    }),
  );
  expect(response.status).toBe(302);
  expect(response.headers.get('location')).toBe(SUCCESS_DEEPLINK);

  const session = await ctx.store.getSessionById(created.sessionId);
  expect(session).not.toBeNull();

  ctx.calls.length = 0;
  ctx.setFetch(() => {
    throw new Error('Unexpected upstream request');
  });

  return { ...created, session: session! };
}

export function sessionApiRequest(
  method: 'POST' | 'DELETE',
  path: string,
  rawSecret: string | null = RAW_SECRET,
  body?: unknown,
): Request {
  const headers = new Headers();
  if (rawSecret !== null) {
    headers.set(SESSION_SECRET_HEADER, rawSecret);
  }
  const init: RequestInit = { method, headers };
  if (body !== undefined) {
    headers.set('Content-Type', 'application/json');
    init.body = JSON.stringify(body);
  }
  return makeRequest(path, init);
}

export function tokenRequest(
  sessionId: string,
  rawSecret: string | null = RAW_SECRET,
  action: 'token' | 'refresh' = 'token',
): Request {
  return sessionApiRequest(
    'POST',
    `/v1/sessions/${sessionId}/${action}`,
    rawSecret,
  );
}

export function logoutRequest(
  sessionId: string,
  rawSecret: string | null = RAW_SECRET,
): Request {
  return sessionApiRequest(
    'DELETE',
    `/v1/sessions/${sessionId}`,
    rawSecret,
  );
}
