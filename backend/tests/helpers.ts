import { createApp } from '../src/app';
import type { FetchLike } from '../src/app';
import type { RandomBytes } from '../src/crypto';
import type { Env } from '../src/env';
import type {
  AcquireRefreshLockInput,
  CompleteRefreshInput,
  CreateSessionInput,
  MarkAuthorizedInput,
  MarkNeedsReauthInput,
  SessionRecord,
  SessionStore,
} from '../src/store';

export const TEST_CLIENT_ID = 'meow-test-client-id';
export const TEST_CLIENT_SECRET = 'meow-test-client-secret';
export const TEST_PUBLIC_BASE_URL = 'https://api.meow.test';
export const TEST_REDIRECT_URI =
  'https://api.meow.test/oauth/baidu/callback';
export const TEST_APP_DEEPLINK = 'meowlisten://baidu-oauth/complete';
export const TEST_CLOCK_START = 1_760_000_000_000;

export const TEST_ENCRYPTION_KEY_BYTES = Uint8Array.from(
  { length: 32 },
  (_unused, index) => index + 1,
);

function cloneSession(session: SessionRecord): SessionRecord {
  return { ...session, authorizedPaths: [...session.authorizedPaths] };
}

/**
 * A deterministic implementation of the same SessionStore contract as the D1
 * store. Its conditional logic mirrors the WHERE clauses in store.ts so tests
 * exercise refresh locking, rotation, and lost-lock behavior realistically.
 */
export class InMemorySessionStore implements SessionStore {
  private readonly sessions = new Map<string, SessionRecord>();

  async createSession(input: CreateSessionInput): Promise<void> {
    if (this.sessions.has(input.id)) {
      throw new Error('UNIQUE constraint failed: sessions.id');
    }
    for (const session of this.sessions.values()) {
      if (session.oauthState === input.oauthState) {
        throw new Error('UNIQUE constraint failed: sessions.oauth_state');
      }
    }

    this.sessions.set(input.id, {
      id: input.id,
      secretHash: input.secretHash,
      oauthState: input.oauthState,
      status: 'pending',
      encryptedAccessToken: null,
      encryptedRefreshToken: null,
      tokenExpiresAt: null,
      scope: null,
      authorizedPaths: [],
      profileName: null,
      profileAvatarUrl: null,
      refreshLockAt: null,
      createdAt: input.now,
      updatedAt: input.now,
    });
  }

  async getSessionById(id: string): Promise<SessionRecord | null> {
    const session = this.sessions.get(id);
    return session === undefined ? null : cloneSession(session);
  }

  async getSessionByOAuthState(
    oauthState: string,
  ): Promise<SessionRecord | null> {
    for (const session of this.sessions.values()) {
      if (session.oauthState === oauthState) {
        return cloneSession(session);
      }
    }
    return null;
  }

  async markAuthorized(input: MarkAuthorizedInput): Promise<boolean> {
    const session = this.sessions.get(input.id);
    if (session === undefined || session.status === 'authorized') {
      return false;
    }

    Object.assign(session, {
      status: 'authorized',
      encryptedAccessToken: input.encryptedAccessToken,
      encryptedRefreshToken: input.encryptedRefreshToken,
      tokenExpiresAt: input.tokenExpiresAt,
      scope: input.scope,
      authorizedPaths: [...input.authorizedPaths],
      profileName: input.profileName,
      profileAvatarUrl: input.profileAvatarUrl,
      refreshLockAt: null,
      updatedAt: input.now,
    } satisfies Partial<SessionRecord>);
    return true;
  }

  async acquireRefreshLock(
    input: AcquireRefreshLockInput,
  ): Promise<boolean> {
    const session = this.sessions.get(input.id);
    if (
      session === undefined ||
      session.secretHash !== input.secretHash ||
      session.status !== 'authorized'
    ) {
      return false;
    }
    if (
      session.refreshLockAt !== null &&
      session.refreshLockAt > input.staleBefore
    ) {
      return false;
    }

    session.refreshLockAt = input.lockAt;
    return true;
  }

  async completeRefresh(input: CompleteRefreshInput): Promise<boolean> {
    const session = this.sessions.get(input.id);
    if (
      session === undefined ||
      session.secretHash !== input.secretHash ||
      session.status !== 'authorized' ||
      session.refreshLockAt !== input.lockAt
    ) {
      return false;
    }

    Object.assign(session, {
      encryptedAccessToken: input.encryptedAccessToken,
      encryptedRefreshToken: input.encryptedRefreshToken,
      tokenExpiresAt: input.tokenExpiresAt,
      scope: input.scope,
      authorizedPaths: [...input.authorizedPaths],
      refreshLockAt: null,
      updatedAt: input.now,
    } satisfies Partial<SessionRecord>);
    return true;
  }

  async markNeedsReauth(input: MarkNeedsReauthInput): Promise<boolean> {
    const session = this.sessions.get(input.id);
    if (
      session === undefined ||
      session.secretHash !== input.secretHash ||
      session.status !== 'authorized' ||
      session.refreshLockAt !== input.lockAt
    ) {
      return false;
    }

    Object.assign(session, {
      status: 'needs_reauth',
      encryptedAccessToken: null,
      encryptedRefreshToken: null,
      tokenExpiresAt: null,
      refreshLockAt: null,
      updatedAt: input.now,
    } satisfies Partial<SessionRecord>);
    return true;
  }

  async releaseRefreshLock(input: {
    id: string;
    lockAt: number;
  }): Promise<void> {
    const session = this.sessions.get(input.id);
    if (session !== undefined && session.refreshLockAt === input.lockAt) {
      session.refreshLockAt = null;
    }
  }

  async deleteSession(id: string): Promise<void> {
    this.sessions.delete(id);
  }
}

export interface FetchCall {
  url: string;
  init: RequestInit | undefined;
}

export type FetchHandler = (
  url: string,
  init: RequestInit | undefined,
) => Response | Promise<Response>;

export interface TestContext {
  env: Env;
  store: InMemorySessionStore;
  clock: { now: number };
  calls: FetchCall[];
  app: { fetch(request: Request): Promise<Response> };
  setFetch(handler: FetchHandler): void;
}

export interface TestContextOptions {
  env?: Partial<Env>;
  fetch?: FetchHandler;
  now?: number;
}

export function standardBase64(bytes: Uint8Array): string {
  let binary = '';
  for (const byte of bytes) {
    binary += String.fromCharCode(byte);
  }
  return btoa(binary);
}

export function createDeterministicRandom(): RandomBytes {
  let counter = 0;

  return (length: number): Uint8Array => {
    counter += 1;
    const bytes = new Uint8Array(length);
    let state = (0x9e3779b9 ^ Math.imul(counter, 0x85ebca6b)) >>> 0;

    for (let index = 0; index < length; index += 1) {
      state ^= state << 13;
      state >>>= 0;
      state ^= state >>> 17;
      state ^= state << 5;
      state >>>= 0;
      bytes[index] = state & 0xff;
    }
    return bytes;
  };
}

export const TEST_ENCRYPTION_KEY = standardBase64(TEST_ENCRYPTION_KEY_BYTES);

const BASE_ENV: Env = {
  BAIDU_CLIENT_ID: TEST_CLIENT_ID,
  BAIDU_CLIENT_SECRET: TEST_CLIENT_SECRET,
  BAIDU_REDIRECT_URI: TEST_REDIRECT_URI,
  PUBLIC_BASE_URL: TEST_PUBLIC_BASE_URL,
  APP_RESULT_DEEPLINK: TEST_APP_DEEPLINK,
  TOKEN_ENCRYPTION_KEY: TEST_ENCRYPTION_KEY,
};

export function createTestContext(
  options: TestContextOptions = {},
): TestContext {
  const store = new InMemorySessionStore();
  const clock = { now: options.now ?? TEST_CLOCK_START };
  const calls: FetchCall[] = [];
  const randomBytes = createDeterministicRandom();
  const env: Env = { ...BASE_ENV, ...options.env };

  let handler: FetchHandler =
    options.fetch ??
    (() => {
      throw new Error('Unexpected upstream request');
    });

  const fetchImpl: FetchLike = async (url, init) => {
    calls.push({ url, init });
    return await handler(url, init);
  };

  const app = createApp(env, {
    store,
    fetch: fetchImpl,
    now: () => clock.now,
    randomBytes,
  });

  return {
    env,
    store,
    clock,
    calls,
    app,
    setFetch(nextHandler: FetchHandler): void {
      handler = nextHandler;
    },
  };
}

export function makeRequest(
  path: string,
  init?: RequestInit,
): Request {
  const url = /^https?:\/\//.test(path)
    ? path
    : `${TEST_PUBLIC_BASE_URL}${path}`;
  return new Request(url, init);
}

export function upstreamJson(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

export function parseRequestBody(init: RequestInit | undefined): unknown {
  if (typeof init?.body !== 'string') {
    throw new Error('Expected a string request body');
  }
  return JSON.parse(init.body) as unknown;
}

export interface Deferred<T> {
  promise: Promise<T>;
  resolve(value: T): void;
  reject(reason?: unknown): void;
}

export function deferred<T>(): Deferred<T> {
  let resolve!: (value: T) => void;
  let reject!: (reason?: unknown) => void;
  const promise = new Promise<T>((resolvePromise, rejectPromise) => {
    resolve = resolvePromise;
    reject = rejectPromise;
  });
  return { promise, resolve, reject };
}
