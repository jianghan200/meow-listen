export interface LearningUser {
  id: string;
  email: string;
  displayName: string;
  passwordHash: string;
  createdAt: number;
  updatedAt: number;
  consentVersion: string | null;
  consentAcceptedAt: number | null;
  gamePlayerId: string | null;
  gameLinkedAt: number | null;
}

export interface CreateLearningUserInput {
  id: string;
  email: string;
  displayName: string;
  passwordHash: string;
  now: number;
  consentVersion: string | null;
  consentAcceptedAt: number | null;
}

export interface AccountSessionRecord {
  tokenHash: string;
  userId: string;
  createdAt: number;
  expiresAt: number;
  revokedAt: number | null;
}

export interface MembershipRecord {
  userId: string;
  tier: string;
  expiresAt: number;
  source: string | null;
  updatedAt: number;
}

export interface MembershipCodeRecord {
  codeHash: string;
  tier: string;
  durationDays: number;
  createdAt: number;
  redeemedBy: string | null;
  redeemedAt: number | null;
}

export interface SnapshotRecord {
  userId: string;
  revision: number;
  updatedAt: number;
  dataJson: string;
}

export interface PairCodeRecord {
  codeHash: string;
  userId: string;
  createdAt: number;
  expiresAt: number;
  consumedBy: string | null;
  consumedAt: number | null;
}

export interface RewardEventRecord {
  userId: string;
  eventId: string;
  payloadJson: string;
  createdAt: number;
  dispatchedAt: number | null;
}

interface UserRow {
  id: string;
  email: string;
  display_name: string;
  password_hash: string;
  created_at: number;
  updated_at: number;
  consent_version: string | null;
  consent_accepted_at: number | null;
  game_player_id: string | null;
  game_linked_at: number | null;
}

interface AccountSessionRow {
  token_hash: string;
  user_id: string;
  created_at: number;
  expires_at: number;
  revoked_at: number | null;
}

interface MembershipRow {
  user_id: string;
  tier: string;
  expires_at: number;
  source: string | null;
  updated_at: number;
}

interface MembershipCodeRow {
  code_hash: string;
  tier: string;
  duration_days: number;
  created_at: number;
  redeemed_by: string | null;
  redeemed_at: number | null;
}

interface SnapshotRow {
  user_id: string;
  revision: number;
  updated_at: number;
  data_json: string;
}

interface PairCodeRow {
  code_hash: string;
  user_id: string;
  created_at: number;
  expires_at: number;
  consumed_by: string | null;
  consumed_at: number | null;
}

interface RewardEventRow {
  user_id: string;
  event_id: string;
  payload_json: string;
  created_at: number;
  dispatched_at: number | null;
}

const USER_COLUMNS = `
  id, email, display_name, password_hash, created_at, updated_at,
  consent_version, consent_accepted_at, game_player_id, game_linked_at
`;

function toUser(row: UserRow): LearningUser {
  return {
    id: row.id,
    email: row.email,
    displayName: row.display_name,
    passwordHash: row.password_hash,
    createdAt: row.created_at,
    updatedAt: row.updated_at,
    consentVersion: row.consent_version,
    consentAcceptedAt: row.consent_accepted_at,
    gamePlayerId: row.game_player_id,
    gameLinkedAt: row.game_linked_at,
  };
}

function toSession(row: AccountSessionRow): AccountSessionRecord {
  return {
    tokenHash: row.token_hash,
    userId: row.user_id,
    createdAt: row.created_at,
    expiresAt: row.expires_at,
    revokedAt: row.revoked_at,
  };
}

function toMembership(row: MembershipRow): MembershipRecord {
  return {
    userId: row.user_id,
    tier: row.tier,
    expiresAt: row.expires_at,
    source: row.source,
    updatedAt: row.updated_at,
  };
}

function toMembershipCode(row: MembershipCodeRow): MembershipCodeRecord {
  return {
    codeHash: row.code_hash,
    tier: row.tier,
    durationDays: row.duration_days,
    createdAt: row.created_at,
    redeemedBy: row.redeemed_by,
    redeemedAt: row.redeemed_at,
  };
}

function toSnapshot(row: SnapshotRow): SnapshotRecord {
  return {
    userId: row.user_id,
    revision: row.revision,
    updatedAt: row.updated_at,
    dataJson: row.data_json,
  };
}

function toPairCode(row: PairCodeRow): PairCodeRecord {
  return {
    codeHash: row.code_hash,
    userId: row.user_id,
    createdAt: row.created_at,
    expiresAt: row.expires_at,
    consumedBy: row.consumed_by,
    consumedAt: row.consumed_at,
  };
}

function toRewardEvent(row: RewardEventRow): RewardEventRecord {
  return {
    userId: row.user_id,
    eventId: row.event_id,
    payloadJson: row.payload_json,
    createdAt: row.created_at,
    dispatchedAt: row.dispatched_at,
  };
}

/**
 * Persistence for the learning feature. Every mutation that must be atomic is
 * expressed as a conditional SQL statement or a D1 batch; there are no
 * read-modify-write races on revision, membership expiry, or code redemption.
 */
export class LearningStore {
  constructor(private readonly db: D1Database) {}

  async getUserById(id: string): Promise<LearningUser | null> {
    const row = await this.db
      .prepare(`SELECT ${USER_COLUMNS} FROM learning_users WHERE id = ?`)
      .bind(id)
      .first<UserRow>();
    return row === null ? null : toUser(row);
  }

  async getUserByEmail(email: string): Promise<LearningUser | null> {
    const row = await this.db
      .prepare(`SELECT ${USER_COLUMNS} FROM learning_users WHERE email = ?`)
      .bind(email)
      .first<UserRow>();
    return row === null ? null : toUser(row);
  }

  async getUserByGamePlayerId(
    gamePlayerId: string,
  ): Promise<LearningUser | null> {
    const row = await this.db
      .prepare(
        `SELECT ${USER_COLUMNS} FROM learning_users WHERE game_player_id = ?`,
      )
      .bind(gamePlayerId)
      .first<UserRow>();
    return row === null ? null : toUser(row);
  }

  async createUser(input: CreateLearningUserInput): Promise<void> {
    await this.db
      .prepare(
        `INSERT INTO learning_users (
          id, email, display_name, password_hash, created_at, updated_at,
          consent_version, consent_accepted_at
        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)`,
      )
      .bind(
        input.id,
        input.email,
        input.displayName,
        input.passwordHash,
        input.now,
        input.now,
        input.consentVersion,
        input.consentAcceptedAt,
      )
      .run();
  }

  async createSession(input: {
    tokenHash: string;
    userId: string;
    now: number;
    expiresAt: number;
  }): Promise<void> {
    await this.db
      .prepare(
        `INSERT INTO learning_account_sessions (
          token_hash, user_id, created_at, expires_at, revoked_at
        ) VALUES (?, ?, ?, ?, NULL)`,
      )
      .bind(input.tokenHash, input.userId, input.now, input.expiresAt)
      .run();
  }

  async getActiveSession(
    tokenHash: string,
    now: number,
  ): Promise<AccountSessionRecord | null> {
    const row = await this.db
      .prepare(
        `SELECT token_hash, user_id, created_at, expires_at, revoked_at
         FROM learning_account_sessions
         WHERE token_hash = ? AND revoked_at IS NULL AND expires_at > ?`,
      )
      .bind(tokenHash, now)
      .first<AccountSessionRow>();
    return row === null ? null : toSession(row);
  }

  async revokeSession(tokenHash: string, now: number): Promise<boolean> {
    const result = await this.db
      .prepare(
        `UPDATE learning_account_sessions
         SET revoked_at = ?
         WHERE token_hash = ? AND revoked_at IS NULL`,
      )
      .bind(now, tokenHash)
      .run();
    return (result.meta.changes ?? 0) > 0;
  }

  async getMembership(userId: string): Promise<MembershipRecord | null> {
    const row = await this.db
      .prepare(
        `SELECT user_id, tier, expires_at, source, updated_at
         FROM learning_memberships WHERE user_id = ?`,
      )
      .bind(userId)
      .first<MembershipRow>();
    return row === null ? null : toMembership(row);
  }

  /**
   * Extends an active membership from its current expiry, or from now when it
   * is absent/expired. A single UPSERT computes the new expiry inside SQLite,
   * so two concurrent grants cannot lose an extension.
   */
  async extendMembership(input: {
    userId: string;
    tier: string;
    durationDays: number;
    now: number;
    source: string;
  }): Promise<MembershipRecord> {
    const durationMs = input.durationDays * 86_400_000;
    await this.db
      .prepare(
        `INSERT INTO learning_memberships (
          user_id, tier, expires_at, source, updated_at
        ) VALUES (?, ?, ? + ?, ?, ?)
        ON CONFLICT(user_id) DO UPDATE SET
          tier = excluded.tier,
          expires_at = (
            CASE
              WHEN learning_memberships.expires_at > ? THEN learning_memberships.expires_at
              ELSE ?
            END
          ) + ?,
          source = excluded.source,
          updated_at = excluded.updated_at`,
      )
      .bind(
        input.userId,
        input.tier,
        input.now,
        durationMs,
        input.source,
        input.now,
        input.now,
        input.now,
        durationMs,
      )
      .run();

    const membership = await this.getMembership(input.userId);
    if (membership === null) {
      throw new Error('Membership write did not persist');
    }
    return membership;
  }

  async insertMembershipCode(input: {
    codeHash: string;
    tier: string;
    durationDays: number;
    now: number;
  }): Promise<void> {
    await this.db
      .prepare(
        `INSERT INTO learning_membership_codes (
          code_hash, tier, duration_days, created_at, redeemed_by, redeemed_at
        ) VALUES (?, ?, ?, ?, NULL, NULL)`,
      )
      .bind(input.codeHash, input.tier, input.durationDays, input.now)
      .run();
  }

  async getMembershipCode(
    codeHash: string,
  ): Promise<MembershipCodeRecord | null> {
    const row = await this.db
      .prepare(
        `SELECT code_hash, tier, duration_days, created_at, redeemed_by, redeemed_at
         FROM learning_membership_codes WHERE code_hash = ?`,
      )
      .bind(codeHash)
      .first<MembershipCodeRow>();
    return row === null ? null : toMembershipCode(row);
  }

  async redeemMembershipCode(
    codeHash: string,
    userId: string,
    now: number,
  ): Promise<boolean> {
    const result = await this.db
      .prepare(
        `UPDATE learning_membership_codes
         SET redeemed_by = ?, redeemed_at = ?
         WHERE code_hash = ? AND redeemed_by IS NULL`,
      )
      .bind(userId, now, codeHash)
      .run();
    return (result.meta.changes ?? 0) > 0;
  }

  async getSnapshot(userId: string): Promise<SnapshotRecord | null> {
    const row = await this.db
      .prepare(
        `SELECT user_id, revision, updated_at, data_json
         FROM learning_snapshots WHERE user_id = ?`,
      )
      .bind(userId)
      .first<SnapshotRow>();
    return row === null ? null : toSnapshot(row);
  }

  async insertSnapshotIfAbsent(input: {
    userId: string;
    revision: number;
    updatedAt: number;
    dataJson: string;
  }): Promise<boolean> {
    const result = await this.db
      .prepare(
        `INSERT INTO learning_snapshots (user_id, revision, updated_at, data_json)
         VALUES (?, ?, ?, ?)
         ON CONFLICT(user_id) DO NOTHING`,
      )
      .bind(
        input.userId,
        input.revision,
        input.updatedAt,
        input.dataJson,
      )
      .run();
    return (result.meta.changes ?? 0) > 0;
  }

  async updateSnapshotIfRevision(input: {
    userId: string;
    baseRevision: number;
    updatedAt: number;
    dataJson: string;
  }): Promise<boolean> {
    const result = await this.db
      .prepare(
        `UPDATE learning_snapshots
         SET revision = revision + 1, updated_at = ?, data_json = ?
         WHERE user_id = ? AND revision = ?`,
      )
      .bind(
        input.updatedAt,
        input.dataJson,
        input.userId,
        input.baseRevision,
      )
      .run();
    return (result.meta.changes ?? 0) > 0;
  }

  async insertPairCode(input: {
    codeHash: string;
    userId: string;
    now: number;
    expiresAt: number;
  }): Promise<void> {
    await this.db
      .prepare(
        `INSERT INTO learning_pair_codes (
          code_hash, user_id, created_at, expires_at, consumed_by, consumed_at
        ) VALUES (?, ?, ?, ?, NULL, NULL)`,
      )
      .bind(input.codeHash, input.userId, input.now, input.expiresAt)
      .run();
  }

  async getPairCode(codeHash: string): Promise<PairCodeRecord | null> {
    const row = await this.db
      .prepare(
        `SELECT code_hash, user_id, created_at, expires_at, consumed_by, consumed_at
         FROM learning_pair_codes WHERE code_hash = ?`,
      )
      .bind(codeHash)
      .first<PairCodeRow>();
    return row === null ? null : toPairCode(row);
  }

  async claimPairCode(input: {
    codeHash: string;
    userId: string;
    now: number;
  }): Promise<boolean> {
    const result = await this.db
      .prepare(
        `UPDATE learning_pair_codes
         SET consumed_by = ?, consumed_at = ?
         WHERE code_hash = ? AND consumed_by IS NULL AND expires_at > ?`,
      )
      .bind(input.userId, input.now, input.codeHash, input.now)
      .run();
    return (result.meta.changes ?? 0) > 0;
  }

  async releasePairCode(input: {
    codeHash: string;
    userId: string;
    consumedAt: number;
  }): Promise<void> {
    await this.db
      .prepare(
        `UPDATE learning_pair_codes
         SET consumed_by = NULL, consumed_at = NULL
         WHERE code_hash = ? AND consumed_by = ? AND consumed_at = ?`,
      )
      .bind(input.codeHash, input.userId, input.consumedAt)
      .run();
  }

  async linkGamePlayer(input: {
    userId: string;
    gamePlayerId: string;
    now: number;
  }): Promise<boolean> {
    const result = await this.db
      .prepare(
        `UPDATE learning_users
         SET game_player_id = ?, game_linked_at = ?, updated_at = ?
         WHERE id = ?
           AND (game_player_id IS NULL OR game_player_id = ?)`,
      )
      .bind(
        input.gamePlayerId,
        input.now,
        input.now,
        input.userId,
        input.gamePlayerId,
      )
      .run();
    return (result.meta.changes ?? 0) > 0;
  }

  async insertRewardEvent(input: {
    userId: string;
    eventId: string;
    payloadJson: string;
    now: number;
  }): Promise<boolean> {
    const result = await this.db
      .prepare(
        `INSERT OR IGNORE INTO learning_reward_events (
          user_id, event_id, payload_json, created_at, dispatched_at
        ) VALUES (?, ?, ?, ?, NULL)`,
      )
      .bind(input.userId, input.eventId, input.payloadJson, input.now)
      .run();
    return (result.meta.changes ?? 0) > 0;
  }

  async listUndispatchedRewards(
    userId: string,
  ): Promise<RewardEventRecord[]> {
    const result = await this.db
      .prepare(
        `SELECT user_id, event_id, payload_json, created_at, dispatched_at
         FROM learning_reward_events
         WHERE user_id = ? AND dispatched_at IS NULL
         ORDER BY created_at ASC, rowid ASC`,
      )
      .bind(userId)
      .all<RewardEventRow>();
    return result.results.map(toRewardEvent);
  }

  async markRewardsDispatched(
    userId: string,
    eventIds: readonly string[],
    now: number,
  ): Promise<void> {
    for (const eventId of eventIds) {
      await this.db
        .prepare(
          `UPDATE learning_reward_events
           SET dispatched_at = ?
           WHERE user_id = ? AND event_id = ? AND dispatched_at IS NULL`,
        )
        .bind(now, userId, eventId)
        .run();
    }
  }

  /**
   * Deletes the account and every row owned by it in one D1 batch (a single
   * transaction). Consumed membership codes are admin-issued audit rows and
   * are intentionally retained; they can no longer be redeemed.
   */
  async deleteUserAndData(userId: string): Promise<void> {
    const statements: D1PreparedStatement[] = [
      this.db
        .prepare('DELETE FROM learning_account_sessions WHERE user_id = ?')
        .bind(userId),
      this.db
        .prepare('DELETE FROM learning_memberships WHERE user_id = ?')
        .bind(userId),
      this.db
        .prepare('DELETE FROM learning_snapshots WHERE user_id = ?')
        .bind(userId),
      this.db
        .prepare('DELETE FROM learning_pair_codes WHERE user_id = ?')
        .bind(userId),
      this.db
        .prepare('DELETE FROM learning_reward_events WHERE user_id = ?')
        .bind(userId),
      this.db.prepare('DELETE FROM learning_users WHERE id = ?').bind(userId),
    ];
    await this.db.batch(statements);
  }
}
