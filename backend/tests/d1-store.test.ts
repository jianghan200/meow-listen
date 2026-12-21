import { readFileSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { D1SessionStore } from '../src/store';

type SqlValue = string | number | null;

/**
 * Minimal D1Database shim backed by Node's built-in SQLite. Only the methods
 * used by D1SessionStore are implemented. This lets the production SQL and the
 * migration run against a real SQLite engine without network or Miniflare.
 */
function createD1Shim(db: DatabaseSync): D1Database {
  return {
    prepare(query: string) {
      let params: SqlValue[] = [];
      const statement = {
        bind(...values: SqlValue[]) {
          params = values;
          return statement;
        },
        async first<T = unknown>(columnName?: string): Promise<T | null> {
          const row = db.prepare(query).get(...params) as
            | Record<string, unknown>
            | undefined;
          if (row === undefined) {
            return null;
          }
          if (columnName !== undefined) {
            return (row[columnName] ?? null) as T | null;
          }
          return { ...row } as T;
        },
        async run(): Promise<D1Result> {
          const result = db.prepare(query).run(...params);
          return {
            success: true,
            meta: { changes: Number(result.changes) },
          } as unknown as D1Result;
        },
      };
      return statement;
    },
  } as unknown as D1Database;
}

const MIGRATION_SQL = readFileSync(
  new URL('../migrations/0001_init.sql', import.meta.url),
  'utf8',
);

const SECRET_HASH = 'A'.repeat(43);
const OTHER_SECRET_HASH = 'B'.repeat(43);

describe('D1SessionStore against SQLite and migrations/0001_init.sql', () => {
  let db: DatabaseSync;
  let store: D1SessionStore;

  beforeEach(() => {
    db = new DatabaseSync(':memory:');
    db.exec(MIGRATION_SQL);
    store = new D1SessionStore(createD1Shim(db));
  });

  afterEach(() => {
    db.close();
  });

  async function seedPending(now = 1_000): Promise<void> {
    await store.createSession({
      id: 'session-1',
      secretHash: SECRET_HASH,
      oauthState: 'oauth-state-1',
      now,
    });
  }

  async function seedAuthorized(now = 2_000): Promise<void> {
    await seedPending(now - 1_000);
    await store.markAuthorized({
      id: 'session-1',
      encryptedAccessToken: 'v1.access-initial',
      encryptedRefreshToken: 'v1.refresh-initial',
      tokenExpiresAt: 86_400_000,
      scope: 'basic',
      authorizedPaths: ['/initial'],
      profileName: 'MeowDisk',
      profileAvatarUrl: 'https://example.test/a.png',
      now,
    });
  }

  it('creates a pending row and reads it by id and OAuth state', async () => {
    await seedPending(1_234);

    const byId = await store.getSessionById('session-1');
    expect(byId).toEqual({
      id: 'session-1',
      secretHash: SECRET_HASH,
      oauthState: 'oauth-state-1',
      status: 'pending',
      encryptedAccessToken: null,
      encryptedRefreshToken: null,
      tokenExpiresAt: null,
      scope: null,
      authorizedPaths: [],
      profileName: null,
      profileAvatarUrl: null,
      refreshLockAt: null,
      createdAt: 1_234,
      updatedAt: 1_234,
    });
    await expect(store.getSessionByOAuthState('oauth-state-1')).resolves.toEqual(
      byId,
    );
    await expect(store.getSessionById('missing')).resolves.toBeNull();
    await expect(
      store.getSessionByOAuthState('missing'),
    ).resolves.toBeNull();
  });

  it('enforces the unique id and OAuth state constraints', async () => {
    await seedPending();

    await expect(seedPending(2_000)).rejects.toThrow();
    await expect(
      store.createSession({
        id: 'session-2',
        secretHash: SECRET_HASH,
        oauthState: 'oauth-state-1',
        now: 2_000,
      }),
    ).rejects.toThrow();
  });

  it('marks authorized once and persists all token and profile fields', async () => {
    await seedPending();

    const first = await store.markAuthorized({
      id: 'session-1',
      encryptedAccessToken: 'v1.access',
      encryptedRefreshToken: 'v1.refresh',
      tokenExpiresAt: 86_400_000,
      scope: 'basic netdisk',
      authorizedPaths: ['/apps/meow-listen', '/'],
      profileName: 'MeowDisk',
      profileAvatarUrl: 'https://example.test/avatar.png',
      now: 2_000,
    });
    expect(first).toBe(true);

    const second = await store.markAuthorized({
      id: 'session-1',
      encryptedAccessToken: 'v1.other-access',
      encryptedRefreshToken: 'v1.other-refresh',
      tokenExpiresAt: 1,
      scope: 'overwrite attempt',
      authorizedPaths: [],
      profileName: 'Wrong',
      profileAvatarUrl: null,
      now: 3_000,
    });
    expect(second).toBe(false);

    const session = await store.getSessionById('session-1');
    expect(session).toMatchObject({
      status: 'authorized',
      encryptedAccessToken: 'v1.access',
      encryptedRefreshToken: 'v1.refresh',
      tokenExpiresAt: 86_400_000,
      scope: 'basic netdisk',
      authorizedPaths: ['/apps/meow-listen', '/'],
      profileName: 'MeowDisk',
      profileAvatarUrl: 'https://example.test/avatar.png',
      refreshLockAt: null,
      createdAt: 1_000,
      updatedAt: 2_000,
    });
  });

  it('acquires only a free or stale lock and requires lock ownership to complete', async () => {
    await seedAuthorized();

    await expect(
      store.acquireRefreshLock({
        id: 'session-1',
        secretHash: SECRET_HASH,
        lockAt: 3_000,
        staleBefore: 0,
      }),
    ).resolves.toBe(true);
    await expect(
      store.acquireRefreshLock({
        id: 'session-1',
        secretHash: SECRET_HASH,
        lockAt: 4_000,
        staleBefore: 2_999,
      }),
    ).resolves.toBe(false);
    await expect(
      store.acquireRefreshLock({
        id: 'session-1',
        secretHash: OTHER_SECRET_HASH,
        lockAt: 4_000,
        staleBefore: 2_999,
      }),
    ).resolves.toBe(false);

    const rotated = {
      id: 'session-1',
      secretHash: SECRET_HASH,
      encryptedAccessToken: 'v1.access-new',
      encryptedRefreshToken: 'v1.refresh-new',
      tokenExpiresAt: 172_800_000,
      scope: 'rotated',
      authorizedPaths: ['/rotated'],
      now: 5_000,
    };

    // Wrong lock owner cannot commit.
    await expect(
      store.completeRefresh({ ...rotated, lockAt: 3_001 }),
    ).resolves.toBe(false);
    await expect(
      store.completeRefresh({ ...rotated, lockAt: 3_000 }),
    ).resolves.toBe(true);

    const afterComplete = await store.getSessionById('session-1');
    expect(afterComplete).toMatchObject({
      status: 'authorized',
      encryptedAccessToken: 'v1.access-new',
      encryptedRefreshToken: 'v1.refresh-new',
      tokenExpiresAt: 172_800_000,
      scope: 'rotated',
      authorizedPaths: ['/rotated'],
      profileName: 'MeowDisk',
      profileAvatarUrl: 'https://example.test/a.png',
      refreshLockAt: null,
      updatedAt: 5_000,
    });

    // A lock at exactly the stale boundary is considered stale and acquirable.
    await expect(
      store.acquireRefreshLock({
        id: 'session-1',
        secretHash: SECRET_HASH,
        lockAt: 50_000,
        staleBefore: 49_999,
      }),
    ).resolves.toBe(true);
    await expect(
      store.acquireRefreshLock({
        id: 'session-1',
        secretHash: SECRET_HASH,
        lockAt: 60_000,
        staleBefore: 50_000,
      }),
    ).resolves.toBe(true);
  });

  it('releases only the matching lock', async () => {
    await seedAuthorized();
    await store.acquireRefreshLock({
      id: 'session-1',
      secretHash: SECRET_HASH,
      lockAt: 3_000,
      staleBefore: 0,
    });

    await store.releaseRefreshLock({ id: 'session-1', lockAt: 2_999 });
    expect((await store.getSessionById('session-1'))?.refreshLockAt).toBe(
      3_000,
    );

    await store.releaseRefreshLock({ id: 'session-1', lockAt: 3_000 });
    expect((await store.getSessionById('session-1'))?.refreshLockAt).toBeNull();
  });

  it('marks needs_reauth, erases token material, and clears the lock', async () => {
    await seedAuthorized();
    await store.acquireRefreshLock({
      id: 'session-1',
      secretHash: SECRET_HASH,
      lockAt: 3_000,
      staleBefore: 0,
    });

    await expect(
      store.markNeedsReauth({
        id: 'session-1',
        secretHash: SECRET_HASH,
        lockAt: 3_001,
        now: 4_000,
      }),
    ).resolves.toBe(false);
    await expect(
      store.markNeedsReauth({
        id: 'session-1',
        secretHash: SECRET_HASH,
        lockAt: 3_000,
        now: 4_000,
      }),
    ).resolves.toBe(true);

    const session = await store.getSessionById('session-1');
    expect(session).toMatchObject({
      status: 'needs_reauth',
      encryptedAccessToken: null,
      encryptedRefreshToken: null,
      tokenExpiresAt: null,
      refreshLockAt: null,
      profileName: 'MeowDisk',
      updatedAt: 4_000,
    });
    await expect(
      store.acquireRefreshLock({
        id: 'session-1',
        secretHash: SECRET_HASH,
        lockAt: 5_000,
        staleBefore: 4_000,
      }),
    ).resolves.toBe(false);
  });

  it('deletes a session row', async () => {
    await seedAuthorized();

    await store.deleteSession('session-1');

    await expect(store.getSessionById('session-1')).resolves.toBeNull();
    await expect(
      store.getSessionByOAuthState('oauth-state-1'),
    ).resolves.toBeNull();
    await expect(store.deleteSession('missing')).resolves.toBeUndefined();
  });
});
