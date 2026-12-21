-- Session rows are keyed by an opaque random id. Rows hold the SHA-256 hash of
-- the device-held session secret, never the raw secret.
CREATE TABLE IF NOT EXISTS sessions (
  id TEXT PRIMARY KEY,
  secret_hash TEXT NOT NULL,
  oauth_state TEXT NOT NULL UNIQUE,
  status TEXT NOT NULL DEFAULT 'pending'
    CHECK (status IN ('pending', 'authorized', 'needs_reauth')),

  -- AES-256-GCM ciphertext strings in the versioned "v1.<iv>.<ciphertext>"
  -- format. NULL while pending or after re-authorization is required.
  encrypted_access_token TEXT,
  encrypted_refresh_token TEXT,

  -- Epoch milliseconds.
  token_expires_at INTEGER,
  refresh_lock_at INTEGER,

  scope TEXT,
  authorized_paths TEXT NOT NULL DEFAULT '[]',
  profile_name TEXT,
  profile_avatar_url TEXT,

  -- Epoch milliseconds.
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL
);

-- Supports optional cleanup of old sessions.
CREATE INDEX IF NOT EXISTS idx_sessions_created_at ON sessions (created_at);
CREATE INDEX IF NOT EXISTS idx_sessions_updated_at ON sessions (updated_at);
