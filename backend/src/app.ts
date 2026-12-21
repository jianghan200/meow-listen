import {
  buildBaiduAuthorizeUrl,
  exchangeBaiduAuthorizationCode,
  fetchBaiduUserProfile,
  refreshBaiduAccessToken,
} from './baidu';
import type { AppConfig } from './config';
import { ConfigError, loadConfig } from './config';
import type { RandomBytes } from './crypto';
import {
  constantTimeEqual,
  decryptToken,
  defaultRandomBytes,
  encryptToken,
  isValidSecretHash,
  sha256Base64Url,
} from './crypto';
import { base64UrlEncode } from './encoding';
import type { Env } from './env';
import {
  errorResponse,
  isRecord,
  jsonResponse,
  methodNotAllowed,
  noContentResponse,
  readJsonBody,
  redirectResponse,
  textResponse,
} from './http';
import { handleLearningRequest } from './learning/router';
import type { SessionRecord, SessionStatus, SessionStore } from './store';
import { D1SessionStore } from './store';

export const SESSION_SECRET_HEADER = 'X-Meow-Session-Secret';
export const REFRESH_LOCK_STALE_MS = 30_000;

const SESSION_ID_BYTES = 24; // 32 base64url characters
const OAUTH_STATE_BYTES = 32; // 43 base64url characters
const MAX_SESSION_ID_LENGTH = 128;
const MAX_OAUTH_STATE_LENGTH = 128;
const MAX_SESSION_SECRET_LENGTH = 1024;
const MAX_AUTHORIZATION_CODE_LENGTH = 4096;
const MAX_SESSION_REQUEST_BYTES = 4096;

const SESSION_ID_PATTERN = /^[A-Za-z0-9_-]{1,128}$/;
const OAUTH_STATE_PATTERN = /^[A-Za-z0-9_-]{1,128}$/;

// Used only to keep the not-found authentication path roughly constant-time.
const DUMMY_SECRET_HASH =
  'AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA';

export type FetchLike = (
  input: string,
  init?: RequestInit,
) => Promise<Response>;

export interface AppOptions {
  /** Injectable for deterministic tests. Defaults to the global fetch. */
  fetch?: FetchLike;
  /** Injectable millisecond clock. Defaults to Date.now. */
  now?: () => number;
  /** Injectable CSPRNG for tests. Defaults to crypto.getRandomValues. */
  randomBytes?: RandomBytes;
  /** Injectable persistence for tests. Defaults to a D1-backed store. */
  store?: SessionStore;
}

interface Runtime {
  fetch: FetchLike;
  now: () => number;
  randomBytes: RandomBytes;
  store?: SessionStore;
}

interface AuthenticatedSession {
  session: SessionRecord;
  presentedHash: string;
}

type AppErrorReason = 'invalid_state' | 'access_denied' | 'exchange_failed';

type AppResult =
  | { status: 'success' }
  | { status: 'error'; reason: AppErrorReason };

const defaultFetch: FetchLike = (input, init) =>
  globalThis.fetch(input, init);

function resolveRuntime(options: AppOptions): Runtime {
  const runtime: Runtime = {
    fetch: options.fetch ?? defaultFetch,
    now: options.now ?? Date.now,
    randomBytes: options.randomBytes ?? defaultRandomBytes,
  };
  if (options.store !== undefined) {
    runtime.store = options.store;
  }
  return runtime;
}

function requireStore(env: Env, runtime: Runtime): SessionStore {
  if (runtime.store !== undefined) {
    return runtime.store;
  }
  if (env.DB === undefined) {
    throw new ConfigError(['DB']);
  }
  return new D1SessionStore(env.DB);
}

/**
 * Appends the fixed result to the configured app deeplink without allowing
 * any upstream value into the URL. URL preserves the configured scheme, host,
 * and /complete path.
 */
export function buildAppResultDeeplink(
  baseDeeplink: string,
  result: AppResult,
): string {
  const url = new URL(baseDeeplink);
  url.searchParams.set('status', result.status);
  if (result.status === 'error') {
    url.searchParams.set('reason', result.reason);
  } else {
    url.searchParams.delete('reason');
  }
  return url.toString();
}

function successRedirect(config: AppConfig): Response {
  return redirectResponse(
    buildAppResultDeeplink(config.appResultDeeplink, { status: 'success' }),
  );
}

function errorRedirect(config: AppConfig, reason: AppErrorReason): Response {
  return redirectResponse(
    buildAppResultDeeplink(config.appResultDeeplink, {
      status: 'error',
      reason,
    }),
  );
}

function isValidSessionId(value: string | null): value is string {
  return (
    value !== null &&
    value.length > 0 &&
    value.length <= MAX_SESSION_ID_LENGTH &&
    SESSION_ID_PATTERN.test(value)
  );
}

function isValidOAuthState(value: string | null): value is string {
  return (
    value !== null &&
    value.length > 0 &&
    value.length <= MAX_OAUTH_STATE_LENGTH &&
    OAUTH_STATE_PATTERN.test(value)
  );
}

function decodePathSessionId(raw: string): string | null {
  // Generated ids are base64url and never need encoding, but decode valid
  // percent-encoding defensively and refuse anything outside the id grammar.
  if (raw.length === 0 || raw.length > MAX_SESSION_ID_LENGTH * 3) {
    return null;
  }
  let decoded: string;
  try {
    decoded = decodeURIComponent(raw);
  } catch {
    return null;
  }
  return isValidSessionId(decoded) ? decoded : null;
}

function randomToken(runtime: Runtime, byteLength: number): string {
  const bytes = runtime.randomBytes(byteLength);
  if (bytes.byteLength !== byteLength) {
    throw new Error('Invalid random source');
  }
  return base64UrlEncode(bytes);
}

function buildStartUrl(publicBaseUrl: string, sessionId: string): string {
  return `${publicBaseUrl}/oauth/baidu/start?session=${encodeURIComponent(
    sessionId,
  )}`;
}

function statusGateResponse(status: SessionStatus): Response | null {
  if (status === 'authorized') {
    return null;
  }
  if (status === 'pending') {
    return errorResponse('authorization_pending', 409);
  }
  if (status === 'needs_reauth') {
    return errorResponse('reauth_required', 401);
  }
  return errorResponse('internal_error', 500);
}

function refreshInProgressResponse(): Response {
  return errorResponse('refresh_in_progress', 429, { 'Retry-After': '2' });
}

async function authenticateSession(
  request: Request,
  store: SessionStore,
  sessionId: string,
): Promise<AuthenticatedSession | null> {
  if (!isValidSessionId(sessionId)) {
    return null;
  }

  const rawSecret = request.headers.get(SESSION_SECRET_HEADER);
  if (
    rawSecret === null ||
    rawSecret.length === 0 ||
    rawSecret.length > MAX_SESSION_SECRET_LENGTH
  ) {
    return null;
  }

  const presentedHash = await sha256Base64Url(rawSecret);
  const session = await store.getSessionById(sessionId);

  if (session === null) {
    // Touch the comparison so an unknown id and a wrong secret are less
    // distinguishable by timing. The result is intentionally discarded.
    constantTimeEqual(presentedHash, DUMMY_SECRET_HASH);
    return null;
  }
  if (!constantTimeEqual(presentedHash, session.secretHash)) {
    return null;
  }

  return { session, presentedHash };
}

interface TokenPayloadInput {
  sessionId: string;
  accessToken: string;
  expiresAt: number;
  scope: string;
  authorizedPaths: string[];
  profileName: string | null;
  profileAvatarUrl: string | null;
}

function tokenPayload(input: TokenPayloadInput): Record<string, unknown> {
  return {
    sessionId: input.sessionId,
    accessToken: input.accessToken,
    expiresAt: input.expiresAt,
    scope: input.scope,
    authorizedPaths: input.authorizedPaths,
    // Always an object; individual fields are nullable. This avoids a
    // separate profile-absent branch in the Android client.
    profile: {
      name: input.profileName,
      avatarUrl: input.profileAvatarUrl,
    },
  };
}

async function handleCreateSession(
  request: Request,
  config: AppConfig,
  store: SessionStore,
  runtime: Runtime,
): Promise<Response> {
  const body = await readJsonBody(request, MAX_SESSION_REQUEST_BYTES);
  if (!body.ok) {
    return errorResponse(body.error, body.status);
  }
  if (!isRecord(body.value) || !isValidSecretHash(body.value.secretHash)) {
    return errorResponse('invalid_request', 400);
  }

  const now = runtime.now();
  const sessionId = randomToken(runtime, SESSION_ID_BYTES);
  const oauthState = randomToken(runtime, OAUTH_STATE_BYTES);

  await store.createSession({
    id: sessionId,
    secretHash: body.value.secretHash,
    oauthState,
    now,
  });

  return jsonResponse(
    {
      sessionId,
      authorizeUrl: buildStartUrl(config.publicBaseUrl, sessionId),
    },
    201,
  );
}

async function handleOAuthStart(
  url: URL,
  config: AppConfig,
  store: SessionStore,
): Promise<Response> {
  const sessionId = url.searchParams.get('session');
  if (!isValidSessionId(sessionId)) {
    return textResponse('Session not found.', 404);
  }

  const session = await store.getSessionById(sessionId);
  if (session === null) {
    return textResponse('Session not found.', 404);
  }

  // Reopening /start after a successful callback is idempotent and never
  // triggers another code exchange.
  if (session.status === 'authorized') {
    return successRedirect(config);
  }

  return redirectResponse(
    buildBaiduAuthorizeUrl({
      clientId: config.clientId,
      redirectUri: config.redirectUri,
      state: session.oauthState,
    }),
  );
}

async function handleOAuthCallback(
  url: URL,
  config: AppConfig,
  store: SessionStore,
  runtime: Runtime,
): Promise<Response> {
  const state = url.searchParams.get('state');
  const code = url.searchParams.get('code');

  if (!isValidOAuthState(state)) {
    return errorRedirect(config, 'invalid_state');
  }

  const session = await store.getSessionByOAuthState(state);
  if (session === null) {
    return errorRedirect(config, 'invalid_state');
  }

  // Error params, missing code, and absurdly long codes are all user-facing
  // access failures. Never echo Baidu's errmsg or any query value back.
  if (
    url.searchParams.has('errno') ||
    code === null ||
    code.length === 0 ||
    code.length > MAX_AUTHORIZATION_CODE_LENGTH
  ) {
    return errorRedirect(config, 'access_denied');
  }

  if (session.status === 'authorized') {
    return successRedirect(config);
  }

  try {
    const exchange = await exchangeBaiduAuthorizationCode({
      clientId: config.clientId,
      clientSecret: config.clientSecret,
      redirectUri: config.redirectUri,
      code,
      state,
      fetchImpl: runtime.fetch,
    });

    if (!exchange.ok) {
      // A concurrent callback may have completed the same session between our
      // read and this failed exchange. Report success in that case.
      const latest = await store.getSessionByOAuthState(state);
      if (latest !== null && latest.status === 'authorized') {
        return successRedirect(config);
      }
      return errorRedirect(config, 'exchange_failed');
    }

    const profile = await fetchBaiduUserProfile({
      accessToken: exchange.grant.accessToken,
      fetchImpl: runtime.fetch,
    });

    const scope = exchange.grant.scope ?? '';
    const authorizedPaths = exchange.grant.authorizedPaths ?? [];
    const now = runtime.now();
    const tokenExpiresAt = now + exchange.grant.expiresInSeconds * 1000;

    const encryptedAccessToken = await encryptToken(
      exchange.grant.accessToken,
      config.encryptionKey,
      { sessionId: session.id, kind: 'access' },
      runtime.randomBytes,
    );
    const encryptedRefreshToken = await encryptToken(
      exchange.grant.refreshToken,
      config.encryptionKey,
      { sessionId: session.id, kind: 'refresh' },
      runtime.randomBytes,
    );

    const updated = await store.markAuthorized({
      id: session.id,
      encryptedAccessToken,
      encryptedRefreshToken,
      tokenExpiresAt,
      scope,
      authorizedPaths,
      profileName: profile?.name ?? null,
      profileAvatarUrl: profile?.avatarUrl ?? null,
      now,
    });

    if (!updated) {
      const latest = await store.getSessionByOAuthState(state);
      if (latest !== null && latest.status === 'authorized') {
        return successRedirect(config);
      }
      return errorRedirect(config, 'exchange_failed');
    }

    return successRedirect(config);
  } catch {
    // Fixed error code only. Never surface an upstream body, errno, errmsg,
    // token, code, or internal exception through the deeplink.
    return errorRedirect(config, 'exchange_failed');
  }
}

async function handleToken(
  request: Request,
  sessionId: string,
  config: AppConfig,
  store: SessionStore,
): Promise<Response> {
  const auth = await authenticateSession(request, store, sessionId);
  if (auth === null) {
    return errorResponse('session_unauthorized', 401);
  }

  const gate = statusGateResponse(auth.session.status);
  if (gate !== null) {
    return gate;
  }

  const { session } = auth;
  if (
    session.encryptedAccessToken === null ||
    session.tokenExpiresAt === null
  ) {
    return errorResponse('internal_error', 500);
  }

  try {
    const accessToken = await decryptToken(
      session.encryptedAccessToken,
      config.encryptionKey,
      { sessionId: session.id, kind: 'access' },
    );
    return jsonResponse(
      tokenPayload({
        sessionId: session.id,
        accessToken,
        expiresAt: session.tokenExpiresAt,
        scope: session.scope ?? '',
        authorizedPaths: session.authorizedPaths,
        profileName: session.profileName,
        profileAvatarUrl: session.profileAvatarUrl,
      }),
    );
  } catch {
    return errorResponse('internal_error', 500);
  }
}

async function responseForLostRefreshState(
  store: SessionStore,
  runtime: Runtime,
  sessionId: string,
  presentedHash: string,
): Promise<Response> {
  const observed = await store.getSessionById(sessionId);
  if (
    observed === null ||
    !constantTimeEqual(presentedHash, observed.secretHash)
  ) {
    return errorResponse('session_unauthorized', 401);
  }
  if (observed.status === 'pending') {
    return errorResponse('authorization_pending', 409);
  }
  if (observed.status === 'needs_reauth') {
    return errorResponse('reauth_required', 401);
  }
  if (observed.status !== 'authorized') {
    return errorResponse('internal_error', 500);
  }

  const observedAt = runtime.now();
  if (
    observed.refreshLockAt !== null &&
    observed.refreshLockAt > observedAt - REFRESH_LOCK_STALE_MS
  ) {
    return refreshInProgressResponse();
  }
  return errorResponse('internal_error', 500);
}

async function handleRefresh(
  request: Request,
  sessionId: string,
  config: AppConfig,
  store: SessionStore,
  runtime: Runtime,
): Promise<Response> {
  const auth = await authenticateSession(request, store, sessionId);
  if (auth === null) {
    return errorResponse('session_unauthorized', 401);
  }

  const gate = statusGateResponse(auth.session.status);
  if (gate !== null) {
    return gate;
  }

  // Acquire the per-session DB lock atomically. On failure, distinguish a live
  // lock (429) from state that changed underneath us.
  let lockAt: number | null = null;
  for (let attempt = 0; attempt < 2 && lockAt === null; attempt += 1) {
    const now = runtime.now();
    const acquired = await store.acquireRefreshLock({
      id: auth.session.id,
      secretHash: auth.presentedHash,
      lockAt: now,
      staleBefore: now - REFRESH_LOCK_STALE_MS,
    });
    if (acquired) {
      lockAt = now;
      break;
    }

    const observed = await store.getSessionById(auth.session.id);
    if (
      observed === null ||
      !constantTimeEqual(auth.presentedHash, observed.secretHash)
    ) {
      return errorResponse('session_unauthorized', 401);
    }
    if (observed.status === 'pending') {
      return errorResponse('authorization_pending', 409);
    }
    if (observed.status === 'needs_reauth') {
      return errorResponse('reauth_required', 401);
    }
    if (observed.status !== 'authorized') {
      return errorResponse('internal_error', 500);
    }

    const observedAt = runtime.now();
    if (
      observed.refreshLockAt !== null &&
      observed.refreshLockAt > observedAt - REFRESH_LOCK_STALE_MS
    ) {
      return refreshInProgressResponse();
    }
    // The lock was stale or absent but another request won the race. Retry
    // once with fresh timestamps.
  }

  if (lockAt === null) {
    return errorResponse('internal_error', 500);
  }
  const ownedLockAt = lockAt;

  try {
    // Re-read under the lock. A refresh that completed between our initial
    // read and lock acquisition may have rotated the single-use refresh token;
    // using the pre-lock snapshot here would consume the wrong token.
    const session = await store.getSessionById(auth.session.id);
    if (
      session === null ||
      !constantTimeEqual(auth.presentedHash, session.secretHash)
    ) {
      return errorResponse('session_unauthorized', 401);
    }
    if (session.status === 'pending') {
      return errorResponse('authorization_pending', 409);
    }
    if (session.status === 'needs_reauth') {
      return errorResponse('reauth_required', 401);
    }
    if (session.status !== 'authorized') {
      return errorResponse('internal_error', 500);
    }
    if (session.refreshLockAt !== ownedLockAt) {
      return refreshInProgressResponse();
    }
    if (session.encryptedRefreshToken === null) {
      return errorResponse('internal_error', 500);
    }

    let refreshToken: string;
    try {
      refreshToken = await decryptToken(
        session.encryptedRefreshToken,
        config.encryptionKey,
        { sessionId: session.id, kind: 'refresh' },
      );
    } catch {
      return errorResponse('internal_error', 500);
    }

    const refreshResult = await refreshBaiduAccessToken({
      clientId: config.clientId,
      clientSecret: config.clientSecret,
      refreshToken,
      fetchImpl: runtime.fetch,
    });

    const now = runtime.now();

    if (!refreshResult.ok) {
      if (refreshResult.reason === 'auth') {
        // Baidu rejected the refresh token. Erase all token material, require
        // a fresh authorization, and release the lock atomically.
        const marked = await store.markNeedsReauth({
          id: session.id,
          secretHash: session.secretHash,
          lockAt: ownedLockAt,
          now,
        });
        if (marked) {
          return errorResponse('reauth_required', 401);
        }
        return await responseForLostRefreshState(
          store,
          runtime,
          session.id,
          auth.presentedHash,
        );
      }

      // Network error, 5xx, malformed success, 4xx without a Baidu errno, etc.
      // Leave the stored tokens in place so a later retry can succeed.
      return errorResponse('upstream_unavailable', 502);
    }

    const grant = refreshResult.grant;
    const encryptedAccessToken = await encryptToken(
      grant.accessToken,
      config.encryptionKey,
      { sessionId: session.id, kind: 'access' },
      runtime.randomBytes,
    );
    const encryptedRefreshToken = await encryptToken(
      grant.refreshToken,
      config.encryptionKey,
      { sessionId: session.id, kind: 'refresh' },
      runtime.randomBytes,
    );

    const completedAt = runtime.now();
    const expiresAt = completedAt + grant.expiresInSeconds * 1000;
    const scope = grant.scope ?? session.scope ?? '';
    const authorizedPaths =
      grant.authorizedPaths ?? session.authorizedPaths;

    // One UPDATE replaces access token, refresh token, expiry, scope, paths,
    // and clears the lock. There is no window where only one token is new.
    const completed = await store.completeRefresh({
      id: session.id,
      secretHash: session.secretHash,
      lockAt: ownedLockAt,
      encryptedAccessToken,
      encryptedRefreshToken,
      tokenExpiresAt: expiresAt,
      scope,
      authorizedPaths,
      now: completedAt,
    });

    if (!completed) {
      return await responseForLostRefreshState(
        store,
        runtime,
        session.id,
        auth.presentedHash,
      );
    }

    return jsonResponse(
      tokenPayload({
        sessionId: session.id,
        accessToken: grant.accessToken,
        expiresAt,
        scope,
        authorizedPaths,
        profileName: session.profileName,
        profileAvatarUrl: session.profileAvatarUrl,
      }),
    );
  } finally {
    // Covers decrypt/internal failures and every early return after the lock
    // was acquired. Success and needs_reauth paths already cleared the lock;
    // the conditional UPDATE only clears the lock if it is still ours, so it
    // can never steal a lock that timed out and was acquired by another call.
    try {
      await store.releaseRefreshLock({
        id: auth.session.id,
        lockAt: ownedLockAt,
      });
    } catch {
      // Stale-lock recovery still bounds the damage if D1 is unreachable here.
    }
  }
}

async function handleDeleteSession(
  request: Request,
  sessionId: string,
  store: SessionStore,
): Promise<Response> {
  const auth = await authenticateSession(request, store, sessionId);
  if (auth === null) {
    return errorResponse('session_unauthorized', 401);
  }

  await store.deleteSession(auth.session.id);
  return noContentResponse();
}

async function routeRequest(
  request: Request,
  env: Env,
  runtime: Runtime,
): Promise<Response> {
  const url = new URL(request.url);
  const path = url.pathname;
  const method = request.method.toUpperCase();

  if (path === '/health') {
    if (method !== 'GET') {
      return methodNotAllowed('GET');
    }
    return jsonResponse({ ok: true });
  }

  if (path.startsWith('/v1/learning/')) {
    // Learning routes share DB but are independent of the Baidu OAuth
    // configuration. They must never call loadConfig(env).
    return handleLearningRequest(request, env, {
      fetch: runtime.fetch,
      now: runtime.now,
      randomBytes: runtime.randomBytes,
    });
  }

  if (path === '/v1/sessions') {
    if (method !== 'POST') {
      return methodNotAllowed('POST');
    }
    const config = loadConfig(env);
    const store = requireStore(env, runtime);
    return handleCreateSession(request, config, store, runtime);
  }

  if (path === '/oauth/baidu/start') {
    if (method !== 'GET') {
      return methodNotAllowed('GET');
    }
    const config = loadConfig(env);
    const store = requireStore(env, runtime);
    return handleOAuthStart(url, config, store);
  }

  if (path === '/oauth/baidu/callback') {
    // Local loopback testing: browsers send a private-network/CORS preflight
    // before navigating from Baidu's public origin to http://localhost.
    if (method === 'OPTIONS') {
      const origin = request.headers.get('Origin');
      const allowOrigin =
        origin !== null && /^https:\/\/([a-z0-9-]+\.)*baidu\.com$/i.test(origin)
          ? origin
          : null;
      if (allowOrigin === null) {
        return methodNotAllowed('GET, OPTIONS');
      }
      const headers = new Headers({
        'Cache-Control': 'no-store',
        'X-Content-Type-Options': 'nosniff',
        'Access-Control-Allow-Origin': allowOrigin,
        'Access-Control-Allow-Methods': 'GET, OPTIONS',
        'Access-Control-Allow-Private-Network': 'true',
        'Access-Control-Max-Age': '600',
        Vary: 'Origin',
      });
      const requestedHeaders = request.headers.get(
        'Access-Control-Request-Headers',
      );
      if (requestedHeaders !== null) {
        headers.set('Access-Control-Allow-Headers', requestedHeaders);
      }
      return new Response(null, { status: 204, headers });
    }
    if (method !== 'GET') {
      return methodNotAllowed('GET');
    }
    const config = loadConfig(env);
    const store = requireStore(env, runtime);
    return handleOAuthCallback(url, config, store, runtime);
  }

  const tokenRoute = /^\/v1\/sessions\/([^/]+)\/(token|refresh)$/.exec(path);
  if (tokenRoute !== null) {
    if (method !== 'POST') {
      return methodNotAllowed('POST');
    }
    const rawSessionId = tokenRoute[1]!;
    const action = tokenRoute[2]!;
    const config = loadConfig(env);
    const store = requireStore(env, runtime);
    const sessionId = decodePathSessionId(rawSessionId);
    if (sessionId === null) {
      return errorResponse('session_unauthorized', 401);
    }
    if (action === 'token') {
      return handleToken(request, sessionId, config, store);
    }
    return handleRefresh(request, sessionId, config, store, runtime);
  }

  const sessionRoute = /^\/v1\/sessions\/([^/]+)$/.exec(path);
  if (sessionRoute !== null) {
    if (method !== 'DELETE') {
      return methodNotAllowed('DELETE');
    }
    // Logout does not need encryption configuration, so it still erases data
    // even if another variable is misconfigured. Only the DB is required.
    const store = requireStore(env, runtime);
    const sessionId = decodePathSessionId(sessionRoute[1]!);
    if (sessionId === null) {
      return errorResponse('session_unauthorized', 401);
    }
    return handleDeleteSession(request, sessionId, store);
  }

  return errorResponse('not_found', 404);
}

async function handleRequest(
  request: Request,
  env: Env,
  runtime: Runtime,
): Promise<Response> {
  try {
    return await routeRequest(request, env, runtime);
  } catch (error) {
    if (error instanceof ConfigError) {
      return errorResponse('server_misconfigured', 503);
    }
    // Deliberately no logging here: request URLs can contain OAuth codes and
    // internal errors can include upstream request details. Callers get a
    // fixed, non-sensitive error.
    return errorResponse('internal_error', 500);
  }
}

/**
 * Creates an app bound to a fixed environment. Useful for local harnesses and
 * tests; production Worker requests use createWorkerHandler below.
 */
export function createApp(
  env: Env,
  options: AppOptions = {},
): { fetch(request: Request): Promise<Response> } {
  const runtime = resolveRuntime(options);
  return {
    fetch: (request: Request) => handleRequest(request, env, runtime),
  };
}

/**
 * Builds the Cloudflare Worker fetch handler. Runtime dependencies are created
 * once per isolate, while env (including the request-specific DB binding) is
 * supplied per request by the platform.
 */
export function createWorkerHandler(
  options: AppOptions = {},
): (request: Request, env: Env) => Promise<Response> {
  const runtime = resolveRuntime(options);
  return (request: Request, env: Env) => handleRequest(request, env, runtime);
}
