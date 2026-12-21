-- Learning accounts, membership, sync, pairing, and reward events.
--
-- The Worker routes /v1/learning/* to the learning module. These tables are
-- independent of the Baidu OAuth `sessions` table in 0001_init.sql; both share
-- the same D1 `DB` binding.

CREATE TABLE IF NOT EXISTS learning_users (
  id TEXT PRIMARY KEY,
  email TEXT NOT NULL UNIQUE,
  display_name TEXT NOT NULL,
  password_hash TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL,
  consent_version TEXT,
  consent_accepted_at INTEGER,
  game_player_id TEXT,
  game_linked_at INTEGER
);
CREATE UNIQUE INDEX IF NOT EXISTS idx_learning_users_game_player
  ON learning_users(game_player_id) WHERE game_player_id IS NOT NULL;

CREATE TABLE IF NOT EXISTS learning_account_sessions (
  token_hash TEXT PRIMARY KEY,
  user_id TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  expires_at INTEGER NOT NULL,
  revoked_at INTEGER
);
CREATE INDEX IF NOT EXISTS idx_learning_sessions_user ON learning_account_sessions(user_id);

CREATE TABLE IF NOT EXISTS learning_memberships (
  user_id TEXT PRIMARY KEY,
  tier TEXT NOT NULL DEFAULT 'premium',
  expires_at INTEGER NOT NULL,
  source TEXT,
  updated_at INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS learning_membership_codes (
  code_hash TEXT PRIMARY KEY,
  tier TEXT NOT NULL DEFAULT 'premium',
  duration_days INTEGER NOT NULL,
  created_at INTEGER NOT NULL,
  redeemed_by TEXT,
  redeemed_at INTEGER
);

CREATE TABLE IF NOT EXISTS learning_snapshots (
  user_id TEXT PRIMARY KEY,
  revision INTEGER NOT NULL,
  updated_at INTEGER NOT NULL,
  data_json TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS learning_pair_codes (
  code_hash TEXT PRIMARY KEY,
  user_id TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  expires_at INTEGER NOT NULL,
  consumed_by TEXT,
  consumed_at INTEGER
);

CREATE TABLE IF NOT EXISTS learning_reward_events (
  user_id TEXT NOT NULL,
  event_id TEXT NOT NULL,
  payload_json TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  dispatched_at INTEGER,
  PRIMARY KEY (user_id, event_id)
);
