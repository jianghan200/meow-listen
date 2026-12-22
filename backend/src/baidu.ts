import type { FetchLike } from './app';
import { isRecord, readResponseTextLimited } from './http';

export const BAIDU_AUTHORIZE_URL =
  'https://pan.baidu.com/union/oauth/authorize';
export const BAIDU_CODE2TOKEN_URL =
  'https://pan.baidu.com/xpan/oauth/code2token';
export const BAIDU_REFRESH_TOKEN_URL =
  'https://pan.baidu.com/xpan/oauth/refreshtoken';
export const BAIDU_USER_INFO_URL =
  'https://pan.baidu.com/rest/2.0/xpan/nas';
export const BAIDU_USER_AGENT = 'pan.baidu.com';
export const BAIDU_DEFAULT_EXPIRES_IN_SECONDS = 30 * 24 * 60 * 60;

const UPSTREAM_TIMEOUT_MS = 10_000;
const PROFILE_TIMEOUT_MS = 5_000;
const MAX_UPSTREAM_RESPONSE_BYTES = 1024 * 1024;
const MAX_AUTHORIZED_PATHS = 1000;
const MAX_EXPIRES_IN_SECONDS = 10 * 365 * 24 * 60 * 60;

export interface BaiduTokenGrant {
  accessToken: string;
  refreshToken: string;
  expiresInSeconds: number;
  /** Null when Baidu omitted the field; callers may preserve prior state. */
  scope: string | null;
  /** Null when Baidu omitted or malformed the field; callers may preserve prior state. */
  authorizedPaths: string[] | null;
}

export type BaiduGrantResult =
  | { ok: true; grant: BaiduTokenGrant }
  | { ok: false; reason: 'auth' | 'upstream' };

export interface BaiduProfile {
  name: string | null;
  avatarUrl: string | null;
}

interface TokenResponse {
  status: number;
  body: unknown;
}

function readNonEmptyString(value: unknown): string | null {
  return typeof value === 'string' && value.length > 0 ? value : null;
}

function errnoOf(body: Record<string, unknown>): number | null {
  const value = body.errno;
  if (typeof value === 'number' && Number.isFinite(value)) {
    return value;
  }
  if (typeof value === 'string') {
    const trimmed = value.trim();
    if (trimmed.length > 0 && /^-?\d+$/.test(trimmed)) {
      const parsed = Number(trimmed);
      return Number.isSafeInteger(parsed) ? parsed : null;
    }
  }
  return null;
}

function normalizeExpiresIn(value: unknown): number {
  const seconds =
    typeof value === 'number'
      ? value
      : typeof value === 'string' && value.trim().length > 0
        ? Number(value)
        : Number.NaN;

  if (!Number.isFinite(seconds) || seconds <= 0) {
    return BAIDU_DEFAULT_EXPIRES_IN_SECONDS;
  }
  return Math.min(Math.floor(seconds), MAX_EXPIRES_IN_SECONDS);
}

function readAuthorizedPaths(value: unknown): string[] | null {
  if (!Array.isArray(value)) {
    return null;
  }
  return value
    .filter((item): item is string => typeof item === 'string')
    .slice(0, MAX_AUTHORIZED_PATHS);
}

function readTokenGrant(
  body: Record<string, unknown>,
): BaiduTokenGrant | null {
  const accessToken = readNonEmptyString(body.access_token);
  const refreshToken = readNonEmptyString(body.refresh_token);
  if (accessToken === null || refreshToken === null) {
    return null;
  }

  return {
    accessToken,
    refreshToken,
    expiresInSeconds: normalizeExpiresIn(body.expires_in),
    scope: typeof body.scope === 'string' ? body.scope : null,
    authorizedPaths: readAuthorizedPaths(body.authorized_paths),
  };
}

// Fetch + read the body under one timeout so a stalled body cannot outlive the
// abort timer. The request never throws; failures are represented explicitly.
async function requestJson(
  fetchImpl: FetchLike,
  url: string,
  init: RequestInit,
  timeoutMs: number,
): Promise<TokenResponse | null> {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);

  try {
    const response = await fetchImpl(url, {
      ...init,
      redirect: 'error',
      signal: controller.signal,
    });

    const text = await readResponseTextLimited(
      response,
      MAX_UPSTREAM_RESPONSE_BYTES,
    );

    let body: unknown;
    if (text !== null) {
      try {
        body = JSON.parse(text) as unknown;
      } catch {
        body = undefined;
      }
    }

    return { status: response.status, body };
  } catch {
    return null;
  } finally {
    clearTimeout(timer);
  }
}

function classifyTokenResponse(
  response: TokenResponse,
): BaiduGrantResult {
  // 5xx responses are always transient upstream failures, even if a proxy
  // injected an errno-looking JSON body.
  if (response.status >= 500) {
    return { ok: false, reason: 'upstream' };
  }

  if (!isRecord(response.body)) {
    return { ok: false, reason: 'upstream' };
  }

  const errno = errnoOf(response.body);
  if (errno === null) {
    return { ok: false, reason: 'upstream' };
  }
  if (errno !== 0) {
    return { ok: false, reason: 'auth' };
  }
  if (response.status < 200 || response.status >= 300) {
    return { ok: false, reason: 'upstream' };
  }

  const grant = readTokenGrant(response.body);
  if (grant === null) {
    return { ok: false, reason: 'upstream' };
  }

  return { ok: true, grant };
}

export function buildBaiduAuthorizeUrl(input: {
  clientId: string;
  redirectUri: string;
  state: string;
}): string {
  const url = new URL(BAIDU_AUTHORIZE_URL);
  // URLSearchParams percent-encodes values and preserves the order below,
  // including the required literal show_dir=1.
  url.searchParams.set('client_id', input.clientId);
  url.searchParams.set('redirect_uri', input.redirectUri);
  url.searchParams.set('state', input.state);
  url.searchParams.set('show_dir', '1');
  return url.toString();
}

export async function exchangeBaiduAuthorizationCode(input: {
  clientId: string;
  clientSecret: string;
  redirectUri: string;
  code: string;
  state: string;
  fetchImpl: FetchLike;
}): Promise<BaiduGrantResult> {
  const response = await requestJson(
    input.fetchImpl,
    BAIDU_CODE2TOKEN_URL,
    {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'User-Agent': BAIDU_USER_AGENT,
      },
      body: JSON.stringify({
        client_id: input.clientId,
        client_secret: input.clientSecret,
        code: input.code,
        redirect_uri: input.redirectUri,
        state: input.state,
      }),
    },
    UPSTREAM_TIMEOUT_MS,
  );

  if (response === null) {
    return { ok: false, reason: 'upstream' };
  }
  return classifyTokenResponse(response);
}

export async function refreshBaiduAccessToken(input: {
  clientId: string;
  clientSecret: string;
  refreshToken: string;
  fetchImpl: FetchLike;
}): Promise<BaiduGrantResult> {
  const response = await requestJson(
    input.fetchImpl,
    BAIDU_REFRESH_TOKEN_URL,
    {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'User-Agent': BAIDU_USER_AGENT,
      },
      body: JSON.stringify({
        client_id: input.clientId,
        client_secret: input.clientSecret,
        refresh_token: input.refreshToken,
      }),
    },
    UPSTREAM_TIMEOUT_MS,
  );

  if (response === null) {
    return { ok: false, reason: 'upstream' };
  }
  return classifyTokenResponse(response);
}

/**
 * Best-effort profile lookup. All failures, including timeouts and malformed
 * JSON, collapse to null. The access token only ever appears in the request
 * URL and is never logged or included in an error.
 */
export async function fetchBaiduUserProfile(input: {
  accessToken: string;
  fetchImpl: FetchLike;
}): Promise<BaiduProfile | null> {
  const url = new URL(BAIDU_USER_INFO_URL);
  url.searchParams.set('method', 'uinfo');
  url.searchParams.set('access_token', input.accessToken);
  url.searchParams.set('vip_version', 'v2');

  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), PROFILE_TIMEOUT_MS);

  try {
    const response = await input.fetchImpl(url.toString(), {
      method: 'GET',
      headers: { 'User-Agent': BAIDU_USER_AGENT },
      redirect: 'error',
      signal: controller.signal,
    });

    if (!response.ok) {
      try {
        await response.body?.cancel();
      } catch {
        // Ignore body-cancellation failures on an already-failed request.
      }
      return null;
    }

    const text = await readResponseTextLimited(
      response,
      MAX_UPSTREAM_RESPONSE_BYTES,
    );
    if (text === null) {
      return null;
    }

    let body: unknown;
    try {
      body = JSON.parse(text) as unknown;
    } catch {
      return null;
    }

    if (!isRecord(body)) {
      return null;
    }

    const errno = errnoOf(body);
    if (errno !== null && errno !== 0) {
      return null;
    }

    const name =
      readNonEmptyString(body.netdisk_name) ??
      readNonEmptyString(body.baidu_name) ??
      null;
    const avatarUrl = readNonEmptyString(body.avatar_url) ?? null;

    if (name === null && avatarUrl === null) {
      return null;
    }
    return { name, avatarUrl };
  } catch {
    return null;
  } finally {
    clearTimeout(timer);
  }
}
