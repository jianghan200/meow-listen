import { readFileSync, readdirSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';
import { createApp } from '../src/app';
import type { FetchLike } from '../src/app';
import type { Env } from '../src/env';
import { createD1Shim } from '../src/node-d1';
import {
  TEST_CLOCK_START,
  createDeterministicRandom,
  makeRequest,
  upstreamJson,
} from './helpers';
import type { FetchHandler } from './helpers';

export { TEST_CLOCK_START, makeRequest, upstreamJson };

const MIGRATIONS_DIR = new URL('../migrations/', import.meta.url);
const MIGRATION_FILES = readdirSync(MIGRATIONS_DIR)
  .filter((name) => name.endsWith('.sql'))
  .sort();
if (MIGRATION_FILES.length === 0) {
  throw new Error('No migrations found');
}
export const MIGRATIONS_SQL = MIGRATION_FILES.map((name) =>
  readFileSync(new URL(name, MIGRATIONS_DIR), 'utf8'),
).join('\n');

export const TEST_ADMIN_KEY = 'test-admin-key-that-is-not-a-real-secret';
export const TEST_SERVICE_KEY = 'test-service-key-that-is-not-a-real-secret';
export const TEST_WEBHOOK_SECRET = 'test-webhook-hmac-secret';
export const TEST_WEBHOOK_URL = 'https://game.example.test/webhooks/rewards';

export const TEST_EMAIL = 'parent@example.com';
export const TEST_PASSWORD = 'correct-horse-battery';
export const TEST_DISPLAY_NAME = '小明的妈妈';

export interface LearningTestContextOptions {
  env?: Partial<Env>;
  fetch?: FetchHandler;
  now?: number;
}

export interface LearningTestContext {
  db: DatabaseSync;
  env: Env;
  clock: { now: number };
  calls: Array<{ url: string; init: RequestInit | undefined }>;
  app: { fetch(request: Request): Promise<Response> };
  setFetch(handler: FetchHandler): void;
}

export function createLearningTestContext(
  options: LearningTestContextOptions = {},
): LearningTestContext {
  const db = new DatabaseSync(':memory:');
  db.exec(MIGRATIONS_SQL);

  const clock = { now: options.now ?? TEST_CLOCK_START };
  const calls: Array<{ url: string; init: RequestInit | undefined }> = [];
  const randomBytes = createDeterministicRandom();
  const env: Env = {
    DB: createD1Shim(db),
    ...options.env,
  };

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
    fetch: fetchImpl,
    now: () => clock.now,
    randomBytes,
  });

  return {
    db,
    env,
    clock,
    calls,
    app,
    setFetch(nextHandler: FetchHandler): void {
      handler = nextHandler;
    },
  };
}

export function jsonHeaders(
  token: string | null = null,
  extra: Record<string, string> = {},
): Headers {
  const headers = new Headers(extra);
  headers.set('Content-Type', 'application/json');
  if (token !== null) {
    headers.set('Authorization', `Bearer ${token}`);
  }
  return headers;
}

export function learningRequest(
  path: string,
  init?: RequestInit,
): Request {
  return makeRequest(path, init);
}

export async function registerUser(
  ctx: LearningTestContext,
  overrides: {
    email?: string;
    password?: string;
    displayName?: string;
    consentVersion?: string;
  } = {},
): Promise<{
  status: number;
  body: {
    user: {
      id: string;
      email: string;
      displayName: string;
      createdAt: number;
    };
    session: { token: string; expiresAt: number };
    membership: { tier: string; active: boolean; expiresAt: number | null };
  };
}> {
  const response = await ctx.app.fetch(
    learningRequest('/v1/learning/auth/register', {
      method: 'POST',
      headers: jsonHeaders(),
      body: JSON.stringify({
        email: overrides.email ?? TEST_EMAIL,
        password: overrides.password ?? TEST_PASSWORD,
        displayName: overrides.displayName ?? TEST_DISPLAY_NAME,
        ...(overrides.consentVersion === undefined
          ? {}
          : { consentVersion: overrides.consentVersion }),
      }),
    }),
  );
  return {
    status: response.status,
    body: (await response.json()) as {
      user: {
        id: string;
        email: string;
        displayName: string;
        createdAt: number;
      };
      session: { token: string; expiresAt: number };
      membership: { tier: string; active: boolean; expiresAt: number | null };
    },
  };
}

export async function loginUser(
  ctx: LearningTestContext,
  email: string = TEST_EMAIL,
  password: string = TEST_PASSWORD,
): Promise<Response> {
  return await ctx.app.fetch(
    learningRequest('/v1/learning/auth/login', {
      method: 'POST',
      headers: jsonHeaders(),
      body: JSON.stringify({ email, password }),
    }),
  );
}

export async function adminCreateCodes(
  ctx: LearningTestContext,
  body: Record<string, unknown>,
  adminKey: string = TEST_ADMIN_KEY,
): Promise<Response> {
  return await ctx.app.fetch(
    learningRequest('/v1/learning/admin/codes', {
      method: 'POST',
      headers: jsonHeaders(null, { 'X-Meow-Admin-Key': adminKey }),
      body: JSON.stringify(body),
    }),
  );
}

export async function adminGrant(
  ctx: LearningTestContext,
  body: Record<string, unknown>,
  adminKey: string = TEST_ADMIN_KEY,
): Promise<Response> {
  return await ctx.app.fetch(
    learningRequest('/v1/learning/admin/grant', {
      method: 'POST',
      headers: jsonHeaders(null, { 'X-Meow-Admin-Key': adminKey }),
      body: JSON.stringify(body),
    }),
  );
}

/** Registers a user and grants a premium membership through the admin API. */
export async function registerPremiumUser(
  ctx: LearningTestContext,
  overrides: {
    email?: string;
    password?: string;
    displayName?: string;
  } = {},
): Promise<{
  userId: string;
  token: string;
  email: string;
  password: string;
}> {
  const registered = await registerUser(ctx, overrides);
  if (registered.status !== 201) {
    throw new Error(`Registration failed with ${registered.status}`);
  }
  ctx.env.ADMIN_API_KEY = TEST_ADMIN_KEY;
  const granted = await adminGrant(ctx, {
    email: registered.body.user.email,
    durationDays: 30,
    source: 'test',
  });
  if (granted.status !== 200) {
    throw new Error(`Grant failed with ${granted.status}`);
  }
  return {
    userId: registered.body.user.id,
    token: registered.body.session.token,
    email: registered.body.user.email,
    password: overrides.password ?? TEST_PASSWORD,
  };
}

export async function pairUser(
  ctx: LearningTestContext,
  token: string,
  gamePlayerId: string,
): Promise<{ status: number; body: unknown }> {
  const pairCodeResponse = await ctx.app.fetch(
    learningRequest('/v1/learning/integration/pair-code', {
      method: 'POST',
      headers: { Authorization: `Bearer ${token}` },
    }),
  );
  const pairCodeBody = (await pairCodeResponse.json()) as { code: string };
  ctx.env.GAME_PLATFORM_SERVICE_KEY = TEST_SERVICE_KEY;
  const paired = await ctx.app.fetch(
    learningRequest('/v1/learning/integration/pair', {
      method: 'POST',
      headers: jsonHeaders(null, { 'X-Meow-Service-Key': TEST_SERVICE_KEY }),
      body: JSON.stringify({
        code: pairCodeBody.code,
        gamePlayerId,
      }),
    }),
  );
  return { status: paired.status, body: await paired.json() };
}

export function queryRows<T = Record<string, unknown>>(
  ctx: LearningTestContext,
  sql: string,
  ...params: Array<string | number | null>
): T[] {
  return ctx.db.prepare(sql).all(...params) as T[];
}

export function queryRow<T = Record<string, unknown>>(
  ctx: LearningTestContext,
  sql: string,
  ...params: Array<string | number | null>
): T | undefined {
  return ctx.db.prepare(sql).get(...params) as T | undefined;
}
