export type SessionStatus = 'pending' | 'authorized' | 'needs_reauth';

export interface SessionRecord {
  id: string;
  secretHash: string;
  oauthState: string;
  status: SessionStatus;
  encryptedAccessToken: string | null;
  encryptedRefreshToken: string | null;
  tokenExpiresAt: number | null;
  scope: string | null;
  authorizedPaths: string[];
  profileName: string | null;
  profileAvatarUrl: string | null;
  refreshLockAt: number | null;
  createdAt: number;
  updatedAt: number;
}

export interface CreateSessionInput {
  id: string;
  secretHash: string;
  oauthState: string;
  now: number;
}

export interface MarkAuthorizedInput {
  id: string;
  encryptedAccessToken: string;
  encryptedRefreshToken: string;
  tokenExpiresAt: number;
  scope: string;
  authorizedPaths: string[];
  profileName: string | null;
  profileAvatarUrl: string | null;
  now: number;
}

export interface AcquireRefreshLockInput {
  id: string;
  secretHash: string;
  lockAt: number;
  staleBefore: number;
}

export interface CompleteRefreshInput {
  id: string;
  secretHash: string;
  lockAt: number;
  encryptedAccessToken: string;
  encryptedRefreshToken: string;
  tokenExpiresAt: number;
  scope: string;
  authorizedPaths: string[];
  now: number;
}

export interface MarkNeedsReauthInput {
  id: string;
  secretHash: string;
  lockAt: number;
  now: number;
}

/**
 * Persistence boundary shared by the production D1 store and the deterministic
 * in-memory store used by unit tests.
 *
 * Every write that changes token state is a single conditional SQL UPDATE.
 * D1 has no interactive transactions, so those conditions (status, secret
 * hash, and lock ownership) are the concurrency control.
 */
export interface SessionStore {
  createSession(input: CreateSessionInput): Promise<void>;
  getSessionById(id: string): Promise<SessionRecord | null>;
  getSessionByOAuthState(oauthState: string): Promise<SessionRecord | null>;

  /**
   * Stores the result of a successful authorization. Returns false if another
   * callback already authorized this row or the row disappeared.
   */
  markAuthorized(input: MarkAuthorizedInput): Promise<boolean>;

  /**
   * Atomically sets refresh_lock_at when the row is authorized, the secret
   * hash matches, and the current lock is absent or stale.
   */
  acquireRefreshLock(input: AcquireRefreshLockInput): Promise<boolean>;

  /**
   * Persists BOTH rotated tokens, expiry, scope, and paths and clears the lock
   * in one UPDATE. Requires the caller to still own the lock.
   */
  completeRefresh(input: CompleteRefreshInput): Promise<boolean>;

  /**
   * Marks needs_reauth, erases both encrypted tokens, clears token expiry,
   * and clears the lock. Requires the caller to still own the lock.
   */
  markNeedsReauth(input: MarkNeedsReauthInput): Promise<boolean>;

  /** Clears the lock only if its value still identifies the caller's lock. */
  releaseRefreshLock(input: { id: string; lockAt: number }): Promise<void>;

  deleteSession(id: string): Promise<void>;
}

interface SessionRow {
  id: string;
  secret_hash: string;
  oauth_state: string;
  status: string;
  encrypted_access_token: string | null;
  encrypted_refresh_token: string | null;
  token_expires_at: number | null;
  scope: string | null;
  authorized_paths: string | null;
  profile_name: string | null;
  profile_avatar_url: string | null;
  refresh_lock_at: number | null;
  created_at: number;
  updated_at: number;
}

const SESSION_COLUMNS = `
  id,
  secret_hash,
  oauth_state,
  status,
  encrypted_access_token,
  encrypted_refresh_token,
  token_expires_at,
  scope,
  authorized_paths,
  profile_name,
  profile_avatar_url,
  refresh_lock_at,
  created_at,
  updated_at
`;

function parseStatus(value: string): SessionStatus {
  if (value === 'pending' || value === 'authorized' || value === 'needs_reauth') {
    return value;
  }
  throw new Error('Unexpected session status');
}

function parseAuthorizedPaths(value: string | null): string[] {
  if (value === null || value.length === 0) {
    return [];
  }
  try {
    const parsed: unknown = JSON.parse(value);
    if (!Array.isArray(parsed)) {
      return [];
    }
    return parsed.filter((item): item is string => typeof item === 'string');
  } catch {
    return [];
  }
}

function toSessionRecord(row: SessionRow): SessionRecord {
  return {
    id: row.id,
    secretHash: row.secret_hash,
    oauthState: row.oauth_state,
    status: parseStatus(row.status),
    encryptedAccessToken: row.encrypted_access_token,
    encryptedRefreshToken: row.encrypted_refresh_token,
    tokenExpiresAt: row.token_expires_at,
    scope: row.scope,
    authorizedPaths: parseAuthorizedPaths(row.authorized_paths),
    profileName: row.profile_name,
    profileAvatarUrl: row.profile_avatar_url,
    refreshLockAt: row.refresh_lock_at,
    createdAt: row.created_at,
    updatedAt: row.updated_at,
  };
}

export class D1SessionStore implements SessionStore {
  constructor(private readonly db: D1Database) {}

  async createSession(input: CreateSessionInput): Promise<void> {
    await this.db
      .prepare(
        `INSERT INTO sessions (
          id, secret_hash, oauth_state, status,
          encrypted_access_token, encrypted_refresh_token, token_expires_at,
          scope, authorized_paths, profile_name, profile_avatar_url,
          refresh_lock_at, created_at, updated_at
        ) VALUES (?, ?, ?, 'pending', NULL, NULL, NULL, NULL, '[]', NULL, NULL, NULL, ?, ?)`,
      )
      .bind(input.id, input.secretHash, input.oauthState, input.now, input.now)
      .run();
  }

  async getSessionById(id: string): Promise<SessionRecord | null> {
    const row = await this.db
      .prepare(`SELECT ${SESSION_COLUMNS} FROM sessions WHERE id = ?`)
      .bind(id)
      .first<SessionRow>();
    return row === null ? null : toSessionRecord(row);
  }

  async getSessionByOAuthState(
    oauthState: string,
  ): Promise<SessionRecord | null> {
    const row = await this.db
      .prepare(`SELECT ${SESSION_COLUMNS} FROM sessions WHERE oauth_state = ?`)
      .bind(oauthState)
      .first<SessionRow>();
    return row === null ? null : toSessionRecord(row);
  }

  async markAuthorized(input: MarkAuthorizedInput): Promise<boolean> {
    const result = await this.db
      .prepare(
        `UPDATE sessions
         SET status = 'authorized',
             encrypted_access_token = ?,
             encrypted_refresh_token = ?,
             token_expires_at = ?,
             scope = ?,
             authorized_paths = ?,
             profile_name = ?,
             profile_avatar_url = ?,
             refresh_lock_at = NULL,
             updated_at = ?
         WHERE id = ? AND status <> 'authorized'`,
      )
      .bind(
        input.encryptedAccessToken,
        input.encryptedRefreshToken,
        input.tokenExpiresAt,
        input.scope,
        JSON.stringify(input.authorizedPaths),
        input.profileName,
        input.profileAvatarUrl,
        input.now,
        input.id,
      )
      .run();

    return (result.meta.changes ?? 0) > 0;
  }

  async acquireRefreshLock(input: AcquireRefreshLockInput): Promise<boolean> {
    const result = await this.db
      .prepare(
        `UPDATE sessions
         SET refresh_lock_at = ?
         WHERE id = ?
           AND secret_hash = ?
           AND status = 'authorized'
           AND (refresh_lock_at IS NULL OR refresh_lock_at <= ?)`,
      )
      .bind(input.lockAt, input.id, input.secretHash, input.staleBefore)
      .run();

    return (result.meta.changes ?? 0) > 0;
  }

  async completeRefresh(input: CompleteRefreshInput): Promise<boolean> {
    const result = await this.db
      .prepare(
        `UPDATE sessions
         SET encrypted_access_token = ?,
             encrypted_refresh_token = ?,
             token_expires_at = ?,
             scope = ?,
             authorized_paths = ?,
             refresh_lock_at = NULL,
             updated_at = ?
         WHERE id = ?
           AND secret_hash = ?
           AND status = 'authorized'
           AND refresh_lock_at = ?`,
      )
      .bind(
        input.encryptedAccessToken,
        input.encryptedRefreshToken,
        input.tokenExpiresAt,
        input.scope,
        JSON.stringify(input.authorizedPaths),
        input.now,
        input.id,
        input.secretHash,
        input.lockAt,
      )
      .run();

    return (result.meta.changes ?? 0) > 0;
  }

  async markNeedsReauth(input: MarkNeedsReauthInput): Promise<boolean> {
    const result = await this.db
      .prepare(
        `UPDATE sessions
         SET status = 'needs_reauth',
             encrypted_access_token = NULL,
             encrypted_refresh_token = NULL,
             token_expires_at = NULL,
             refresh_lock_at = NULL,
             updated_at = ?
         WHERE id = ?
           AND secret_hash = ?
           AND status = 'authorized'
           AND refresh_lock_at = ?`,
      )
      .bind(input.now, input.id, input.secretHash, input.lockAt)
      .run();

    return (result.meta.changes ?? 0) > 0;
  }

  async releaseRefreshLock(input: {
    id: string;
    lockAt: number;
  }): Promise<void> {
    await this.db
      .prepare(
        `UPDATE sessions
         SET refresh_lock_at = NULL
         WHERE id = ? AND refresh_lock_at = ?`,
      )
      .bind(input.id, input.lockAt)
      .run();
  }

  async deleteSession(id: string): Promise<void> {
    await this.db.prepare('DELETE FROM sessions WHERE id = ?').bind(id).run();
  }
}
