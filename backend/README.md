# 猫听听 OAuth Token Broker

Backend for the 猫听听 Android app (`com.android.musicplayer`) that lets each
user connect their own Baidu Netdisk account without shipping the Baidu OAuth
client secret or refresh token in the APK.

The broker is a stateless Cloudflare Worker backed by D1 (SQLite):

- provides the app's own parent accounts (email + password), membership
  entitlements and activation-code redemption for the video-learning feature,
- stores revisioned wordbook/reward snapshots for cloud sync,
- proxies membership-gated AI subtitle, word-coach and pronunciation requests to
  configured providers without exposing provider keys to the APK,
- pairs a learning account with a game-platform player id and forwards reward
  events to the game webhook,
- and, for Baidu Netdisk, creates an anonymous login session for a device,
- sends the browser through Baidu's directory authorization flow,
- exchanges the authorization code server-side,
- encrypts and stores the Baidu access/refresh tokens with AES-256-GCM,
- returns only a short-lived access token to the authenticated app,
- rotates the single-use Baidu refresh token under a per-session DB lock,
- and deletes the session on logout.

There is no long-running Node server and no framework runtime dependency: the
API is a small TypeScript `fetch` router on Workers.

## Requirements

- Node.js 22.19 or newer (the test suite also uses Node's built-in SQLite).
- A Cloudflare account with Workers and D1 enabled.
- A Baidu Netdisk open-platform application with the authorization callback
  URL registered exactly as the deployment's
  `https://<host>/oauth/baidu/callback`.
- Wrangler is installed as a project dev dependency.

## Configuration

| Name | Kind | Example | Notes |
| --- | --- | --- | --- |
| `DB` | D1 binding | — | Binding name must be `DB`. |
| `BAIDU_CLIENT_ID` | var | `123456` | Baidu OAuth client id. Not secret. |
| `BAIDU_CLIENT_SECRET` | secret | — | Baidu OAuth client secret. Server-side only. |
| `BAIDU_REDIRECT_URI` | var | `https://api.example.com/oauth/baidu/callback` | Must match the URL registered with Baidu exactly. It is not normalized. |
| `PUBLIC_BASE_URL` | var | `https://api.example.com` | Public URL of this Worker. A trailing slash is removed when the authorize URL is built. |
| `APP_RESULT_DEEPLINK` | var | `meowlisten://baidu-oauth/complete` | Android deep link, including the `/complete` path. The Worker appends the query string. |
| `TOKEN_ENCRYPTION_KEY` | secret | output of `openssl rand -base64 32` | Exactly 32 random bytes, standard base64. Used for AES-256-GCM at rest. |
| `ADMIN_API_KEY` | secret | long random string | `X-Meow-Admin-Key` for `admin/codes` and `admin/grant`. Missing → 503 `server_misconfigured` on admin routes only. |
| `ASR_API_BASE_URL` | var | `https://api.openai.com/v1` | OpenAI-compatible base for `/audio/transcriptions`. |
| `ASR_API_KEY` | secret | — | ASR provider key. Missing → AI routes 503 `ai_not_configured`. |
| `ASR_MODEL` | var | `whisper-1` | ASR model name. |
| `LLM_API_BASE_URL` | var | `https://api.deepseek.com/v1` | OpenAI-compatible base for chat completions. |
| `LLM_API_KEY` | secret | — | LLM provider key. Missing → AI routes 503 `ai_not_configured`. |
| `LLM_MODEL` | var | `deepseek-chat` | LLM model name. |
| `AZURE_SPEECH_KEY` | secret | — | Azure Speech key for pronunciation assessment. |
| `AZURE_SPEECH_REGION` | var | `eastasia` | Azure Speech region. |
| `GAME_PLATFORM_SERVICE_KEY` | secret | — | `X-Meow-Service-Key` for `integration/pair`. |
| `GAME_PLATFORM_WEBHOOK_URL` | var | `https://game.example/webhooks/rewards` | Optional reward webhook. |
| `GAME_PLATFORM_WEBHOOK_SECRET` | secret | — | HMAC-SHA256 signing secret for the webhook. |

Baidu routes fail closed when their variables are missing or malformed. The
learning routes depend only on `DB`: a missing Baidu configuration never makes
account/sync/AI/game routes unavailable. Admin routes need `ADMIN_API_KEY`; AI
routes additionally need both provider variables for the endpoint; game routes
need their own service key/webhook variables. Missing configuration returns a
fixed error (never a variable value).

## Production setup

Run all commands from `backend/`.

1. Install dependencies and log in:

   ```sh
   npm install
   npx wrangler login
   ```

2. Create the D1 database:

   ```sh
   npx wrangler d1 create meow-listen-oauth
   ```

   Copy the returned `database_id` into the `[[d1_databases]]` block of
   `wrangler.toml`. Keep the binding name `DB`.

3. Register your callback URL with Baidu, then edit the `[vars]` block in
   `wrangler.toml`:

   ```toml
   [vars]
   BAIDU_CLIENT_ID = "YOUR_BAIDU_CLIENT_ID"
   BAIDU_REDIRECT_URI = "https://YOUR_WORKER_HOST/oauth/baidu/callback"
   PUBLIC_BASE_URL = "https://YOUR_WORKER_HOST"
   APP_RESULT_DEEPLINK = "meowlisten://baidu-oauth/complete"
   ```

   `PUBLIC_BASE_URL` is what the Android app receives in `authorizeUrl`, so it
   must be a host the phone can reach. A custom domain works; update both
   `PUBLIC_BASE_URL` and the Baidu callback registration if you use one. Use
   HTTPS for production values.

4. Apply the migration to the remote D1 database:

   ```sh
   npm run db:migrate:remote
   ```

5. Deploy once so the Worker exists:

   ```sh
   npm run deploy
   ```

   Wrangler cannot attach secrets to a Worker that has not been deployed yet.
   Until step 6 is complete, API routes return `503 server_misconfigured`;
   `GET /health` already works.

6. Set the two production secrets. Each `wrangler secret put` creates and
   deploys a new Worker version immediately.

   ```sh
   npx wrangler secret put BAIDU_CLIENT_SECRET
   ```

   Generate the encryption key, store it in your password manager, and then
   paste the same value into Wrangler:

   ```sh
   openssl rand -base64 32
   npx wrangler secret put TOKEN_ENCRYPTION_KEY
   ```

7. Deploy the final version (for example after the `[vars]` edits in step 3;
   existing secrets survive deployments):

   ```sh
   npm run deploy
   ```

8. Verify:

   ```sh
   curl https://YOUR_WORKER_HOST/health
   # {"ok":true}
   ```

Never commit `.dev.vars`, `.env`, the client secret, or the encryption key.
`wrangler.toml` contains only non-secret variables and placeholders.

## Local development

1. Create a local secrets file from the example and fill in values:

   ```sh
   cp .dev.vars.example .dev.vars
   ```

   Generate a local key with `openssl rand -base64 32`. `.dev.vars` is
   gitignored.

2. Apply the migration to the local D1 database and start Wrangler:

   ```sh
   npm run db:migrate:local
   npm run dev
   ```

3. The Worker serves `http://localhost:8787/health`.

The OAuth redirect lands in the browser at `BAIDU_REDIRECT_URI`. Baidu's
developer console may require a publicly registered HTTPS callback, so a real
browser OAuth flow from localhost generally needs an HTTPS tunnel whose URL is
registered with Baidu. Unit tests exercise the complete flow with an in-memory
store and fake Baidu and need no network or Baidu credentials.

## API summary

All JSON responses include `Cache-Control: no-store`. Error responses are JSON
of the form `{"error":"..."}`; no internal detail or upstream message is
returned. There are no CORS headers (the native app does not need them).

| Method and path | Auth | Purpose |
| --- | --- | --- |
| `GET /health` | none | Liveness: `{"ok":true}`. |
| `POST /v1/sessions` | none | Body `{"secretHash":"<43-char base64url SHA-256>"}`; returns `201 {"sessionId","authorizeUrl"}`. |
| `GET /oauth/baidu/start?session=<id>` | browser | 302 to Baidu, or 302 to the app success deeplink if already authorized. Unknown session: plain 404. |
| `GET /oauth/baidu/callback` | Baidu | Exchanges `code`, stores encrypted tokens, and 302s to the app deeplink. |
| `POST /v1/sessions/:id/token` | session secret | Returns the current Baidu access token and profile. |
| `POST /v1/sessions/:id/refresh` | session secret | Refreshes and rotates Baidu tokens server-side. |
| `DELETE /v1/sessions/:id` | session secret | Deletes the session and all token material; returns 204. |

Authenticated session endpoints require:

```http
X-Meow-Session-Secret: <raw device secret>
```

The server hashes that value with SHA-256, encodes it as unpadded base64url,
and compares it with the stored `secret_hash` in constant time.

Common errors:

| Status | `error` | Meaning |
| --- | --- | --- |
| 400 | `invalid_request` | Malformed JSON or `secretHash`. |
| 401 | `session_unauthorized` | Unknown session, missing header, or wrong raw secret. |
| 401 | `reauth_required` | Session needs a fresh Baidu authorization; tokens were erased. |
| 404 | `not_found` or plain text | Unknown route, or unknown session on `/oauth/baidu/start`. |
| 405 | `method_not_allowed` | Wrong HTTP method; `Allow` is set. |
| 409 | `authorization_pending` | OAuth callback has not completed. |
| 413 | `payload_too_large` | Session request body exceeded 4 KiB. |
| 429 | `refresh_in_progress` | Another refresh owns this session; retry after `Retry-After: 2`. |
| 500 | `internal_error` | Fixed generic failure (for example an undecryptable token). |
| 502 | `upstream_unavailable` | Baidu network/5xx/malformed success; tokens are preserved. |
| 503 | `server_misconfigured` | Missing or invalid deployment configuration. |

The OAuth callback always redirects to a fixed app result and never includes
Baidu's `errno`, `errmsg`, `code`, state, tokens, or an internal exception.
The fixed reasons are `invalid_state`, `access_denied`, and `exchange_failed`.

## Video-learning extension

The learning feature reuses this Worker and its `DB` binding. Migrations
`0001_init.sql` and `0002_learning.sql` are applied in filename order by both
`wrangler d1 migrations apply` and the local Node server (`server-node.ts`).
The Android app is the only learning client; no CORS headers are required.

### Configuration and secrets

`wrangler.toml` contains non-secret defaults for the ASR/LLM endpoints, model
names, Azure region and admin/game notes. Set the secrets once per Worker:

```sh
npx wrangler secret put ADMIN_API_KEY
npx wrangler secret put ASR_API_KEY
npx wrangler secret put LLM_API_KEY
npx wrangler secret put AZURE_SPEECH_KEY
npx wrangler secret put GAME_PLATFORM_SERVICE_KEY
npx wrangler secret put GAME_PLATFORM_WEBHOOK_SECRET
```

Set `GAME_PLATFORM_WEBHOOK_URL` in `[vars]` (or the dashboard) only after the
game platform has given you a real endpoint. AI keys never ship in the Android
app. AI endpoints require a valid learning session **and** an active membership;
the server returns `402 membership_required` otherwise. See
[`../docs/LEARNING_BACKEND_API.md`](../docs/LEARNING_BACKEND_API.md) for the
complete request/response contract.

### Membership operations

Membership is the single `premium` tier. The backend does not process payments;
it provides idempotent redemption codes and a server-to-server grant callback:

```sh
# Generate five 30-day gift codes for a payment channel. The plaintext codes are
# returned once; only their hashes are stored.
curl -X POST "https://YOUR_WORKER/v1/learning/admin/codes" \
  -H "X-Meow-Admin-Key: $ADMIN_API_KEY" \
  -H "Content-Type: application/json" \
  -d '{"durationDays":30,"count":5,"tier":"premium"}'

# Grant/extend a membership after a verified web payment.
curl -X POST "https://YOUR_WORKER/v1/learning/admin/grant" \
  -H "X-Meow-Admin-Key: $ADMIN_API_KEY" \
  -H "Content-Type: application/json" \
  -d '{"email":"parent@example.com","durationDays":30,"source":"web_payment"}'
```

The parent redeems a code in the app (`POST /v1/learning/membership/redeem`).
Do not log admin keys, codes, passwords, tokens, audio or AI prompt content.
The Worker does not log these by design; Cloudflare access logs should be
reviewed with the same care.

### Game platform integration

The learning account is **not** a game account. A parent generates an
eight-character pairing code in the app (`POST /v1/learning/integration/pair-code`,
10-minute TTL). The game platform server calls `POST /v1/learning/integration/pair`
with `X-Meow-Service-Key` and `{code, gamePlayerId}`; the app can read its own
link state at `GET /v1/learning/integration/status`.

When a linked parent earns a reward, the app sends idempotent events to
`POST /v1/learning/rewards/emit`. If both `GAME_PLATFORM_WEBHOOK_URL` and
`GAME_PLATFORM_WEBHOOK_SECRET` are configured, the Worker forwards undispatched
events with an HMAC-SHA256 signature (`X-Meow-Signature: sha256=<hex>` over the
raw JSON body). Delivery failures are non-fatal and are retried by the next
emit that has pending events. Game webhook consumers must verify the signature
and deduplicate by event `id`.

### Learning data and cleanup

- Account/session/membership/snapshot/pair-code/reward-event tables live in the
  same D1 database, with their own `learning_` prefix; Baidu tables are untouched.
- `DELETE /v1/learning/me` removes the account, sessions, membership, snapshot,
  pair codes and reward events for that user. Local Android data remains.
- Pair codes expire after 10 minutes; sessions expire after 30 days. There is no
  background cleanup job. Old rows can be pruned with SQL in operations.
- The sync snapshot is opaque JSON owned by the Android client (currently
  wordbook + rewards, `schemaVersion: 1`). The server only enforces a 1 MiB
  limit and conditional updates by revision.
- The AI endpoints do not persist audio, prompts or model responses; they only
  call the configured provider and return the normalized result. Temporary
  audio extracted on the phone for subtitle generation is deleted after use.

## Android integration contract

### Device secret

1. On the device, generate at least 32 random bytes. Encode them as unpadded
   base64url and treat that 43-character string as the raw session secret.
   Store it in Keystore-backed storage (for example
   `EncryptedSharedPreferences`); never log it.
2. Compute `secretHash` as:

   ```text
   base64url_no_padding( SHA-256( UTF-8 bytes of the raw secret string ) )
   ```

   This is always a 43-character base64url string. The hash is sent in the
   `POST /v1/sessions` body. The raw secret is sent only in the
   `X-Meow-Session-Secret` header to the token, refresh, and delete endpoints.

Kotlin sketch:

```kotlin
val rawSecret = Base64.encodeToString(randomBytes(32), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
val digest = MessageDigest.getInstance("SHA-256").digest(rawSecret.toByteArray(Charsets.UTF_8))
val secretHash = Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
```

The secret hash is not the raw secret. Both are base64url without padding.

### Flow

1. `POST /v1/sessions` with `{"secretHash":"..."}`. Save the returned
   `sessionId`. Open `authorizeUrl` in a Chrome Custom Tab or the system
   browser. Do not append or modify query parameters.
2. The broker redirects the tab to Baidu with `show_dir=1`. After the user
   approves, Baidu redirects the tab to the broker's
   `BAIDU_REDIRECT_URI`; the broker exchanges the code server-side.
3. The broker finally redirects to the configured `APP_RESULT_DEEPLINK`:

   ```text
   meowlisten://baidu-oauth/complete?status=success
   meowlisten://baidu-oauth/complete?status=error&reason=access_denied
   ```

   Declare an Android intent filter for the scheme and host configured in
   `APP_RESULT_DEEPLINK`; the path is `/complete`. The app must treat
   `status=error` as a failed attempt and may show a message. The deeplink
   contains no tokens, authorization code, or device secret.

   The fixed error reasons are:

   - `invalid_state`: the callback state is missing, unknown, or too long;
   - `access_denied`: the user denied access, Baidu returned `errno`, or the
     code was missing/too long;
   - `exchange_failed`: the code exchange or final persistence failed.

4. On `status=success`, call `POST /v1/sessions/{sessionId}/token` with the
   raw secret header. Do not parse, trust, or persist tokens from the
   deeplink. An unknown deeplink invocation cannot retrieve tokens without
   the device secret.
5. Use the returned `accessToken` for Baidu API calls. Check `expiresAt`
   (epoch milliseconds) and refresh before it expires. The app never receives
   the Baidu refresh token.

### Token and refresh responses

Both `POST /v1/sessions/{sessionId}/token` and
`POST /v1/sessions/{sessionId}/refresh` return 200 with the same shape:

```json
{
  "sessionId": "…",
  "accessToken": "…",
  "expiresAt": 1780000000000,
  "scope": "basic netdisk",
  "authorizedPaths": ["/apps/meow-listen", "/"],
  "profile": { "name": "MeowDisk", "avatarUrl": "https://…" }
}
```

- `profile` is always an object; `name` and `avatarUrl` are nullable.
- `refresh` rotates the single-use Baidu refresh token on the server and
  returns a new access token in the same shape. No refresh token is ever
  returned to the app.
- The server rotates the refresh token under a `refresh_lock_at` DB lock. Only
  one refresh may run per session; another caller gets
  `429 refresh_in_progress` with `Retry-After: 2`. Do not start overlapping
  refresh requests; honor `Retry-After`.
- `refresh` success persists the new access token, new refresh token, expiry,
  scope, and authorized paths in one conditional UPDATE and clears the lock.
- If Baidu rejects the refresh token, the session becomes `needs_reauth`, both
  encrypted tokens and the expiry are erased, and the endpoint returns
  `401 {"error":"reauth_required"}`. Restart with a new session and OAuth.
- On network/5xx failures the endpoint returns
  `502 {"error":"upstream_unavailable"}`, clears the lock, and leaves the
  stored tokens untouched so a retry can succeed.

### Client handling

| Result | Recommended app behavior |
| --- | --- |
| 200 token/refresh | Use the returned access token. |
| 401 `session_unauthorized` | Discard the local session; create a new session and start OAuth again. |
| 401 `reauth_required` | Discard cached account session; user must approve Baidu again. |
| 409 `authorization_pending` | No callback has completed yet. Wait for the deeplink or return to the browser. |
| 429 `refresh_in_progress` | Retry the same refresh call after `Retry-After` seconds (2); do not launch another OAuth flow. |
| 502 `upstream_unavailable` | Retry with backoff; keep the session and existing staged tokens. |
| 503 `server_misconfigured` | Server deployment problem; show a temporary error. |
| 400, 404, 405 | Client integration bug or expired path; recreate the session if needed. |

On app restart, use the saved `sessionId` and device secret to call
`/token`. If `expiresAt` has passed, call `/refresh` before the token endpoint
result is used. A session remains valid until logout, a Baidu refresh
rejection, deletion by an operator, or the app loses its raw secret.

Logout:

```http
DELETE /v1/sessions/{sessionId}
X-Meow-Session-Secret: <raw secret>
```

Returns `204` and deletes the session row. Local device state (session secret,
cached access token, profile) should then be cleared. The broker does not call
a Baidu revocation endpoint; logout forgets the server-side token material.

## Security properties

- **At rest:** Baidu access and refresh tokens are stored only as
  AES-256-GCM ciphertext in the versioned format
  `v1.<base64url(12-byte IV)>.<base64url(ciphertext || 16-byte tag)>`.
  Each encryption uses a fresh random IV. Additional authenticated data binds
  ciphertext to `v1`, the session id, and the token field (`access` or
  `refresh`), so a ciphertext cannot be moved between rows or fields.
- **Session credentials:** only `SHA-256(rawSecret)` is stored. Raw device
  secrets never reach the database. Secret and OAuth-state values are
  generated with 192/256 bits of randomness respectively and capped in length.
- **Fail closed:** a missing or malformed `TOKEN_ENCRYPTION_KEY` (must decode
  to exactly 32 bytes) or other required configuration produces a generic 503
  before any token operation. Authentication/decryption failures return
  generic errors and never plaintext or key material.
- **No leakage by construction:** the Worker does not call `console.*`. It
  never logs request URLs, query strings, tokens, codes, client secret, raw
  session secret, or upstream bodies. Deeplink values are a fixed success/error
  vocabulary. Upstream access tokens appear only in the Baidu profile request
  URL and are never echoed.
- **Input handling:** POST bodies are capped at 4 KiB using both
  `Content-Length` and streamed byte counting; OAuth state, session ids,
  authorization codes, and header secrets have length limits. Upstream
  response bodies are capped at 1 MiB.
- **Concurrency:** refresh locking is a conditional D1 UPDATE with a 30-second
  stale timeout. Both refresh completion and token erasure are conditional on
  lock ownership, so a slow stale request cannot overwrite a newer token
  rotation. The Worker re-reads the session after acquiring the lock to avoid
  using a refresh token that rotated while it waited.
- **Headers:** JSON responses are `Cache-Control: no-store` with
  `X-Content-Type-Options: nosniff`; redirects are also `no-store` with
  `Referrer-Policy: no-referrer`. No wildcard CORS is configured.

If you enable Cloudflare Workers Logs or any edge request logging, review
whether query strings are captured: the browser-facing OAuth callback URL can
contain a Baidu authorization code. Application code does not log it.

## Tests and type checking

```sh
npm run typecheck
npm test
```

The suite runs without network access and covers:

- session creation and input/body-size validation;
- full OAuth callback success with fake Baidu responses;
- denied callbacks, invalid states, exchange failures, and idempotent repeats;
- token retrieval with valid/invalid/missing credentials;
- refresh rotation, storage of both new ciphertexts, and the DB lock;
- concurrent refresh (`429`), stale-lock takeover, auth failure
  (`needs_reauth` and token erasure), and upstream failures (`502`);
- logout and post-logout invalidation;
- no token/code/secret leakage in deeplinks, headers, stored rows, or console;
- AES-GCM round trips, IV uniqueness, tamper/wrong-context rejection, and
  secret-hash validation;
- learning accounts: registration normalization, PBKDF2 hashes, session
  expiry/logout/delete, no credential leakage, and the Baidu-independent DB gate;
- memberships: code generation/redeem idempotency, admin grants, expiry
  extension, admin key enforcement, and active-member AI gating;
- sync: revision checks, 409 conflict data, 1 MiB limit, and snapshot merge;
- AI: multipart validation, provider config fail-closed, upstream error mapping,
  transcript normalization, child-safety prompt constraints, pronunciation
  score/word normalization, and no prompt/audio logging;
- game integration: pair-code hashing/TTL, single-player binding, service-key
  checks, reward idempotency, HMAC webhook signing, and best-effort delivery.

Unit tests inject an in-memory store, a fake fetch, a deterministic clock, and
a deterministic random source. `tests/d1-store.test.ts` and
`tests/learning-*.test.ts` additionally run the production SQL and both
migrations (`migrations/0001_init.sql`, `migrations/0002_learning.sql`) against
real SQLite through a small D1 shim and Node's built-in `node:sqlite`. Node may
print an experimental warning for `node:sqlite` if the test runner is started
without the `--disable-warning=ExperimentalWarning` flag; the tests still pass.

## Operations and cleanup

There is no automatic session-expiry job. Sessions are removed by logout, by a
refresh auth rejection they become `needs_reauth`, or by manual cleanup.
Optional SQL, for example to remove pending/needs-reauth rows older than seven
days:

```sh
npx wrangler d1 execute meow-listen-oauth --remote --command \
  "DELETE FROM sessions WHERE status != 'authorized' AND updated_at < (unixepoch('now') - 604800) * 1000"
```

Deleting an authorized row invalidates that app login immediately. If you clean
up authorized rows too, choose a retention window compatible with the app's
UX, and expect users to authorize again.

## Implementation notes and limitations

- The Worker API is stateless. Tokens and sessions live in D1; `TOKEN_ENCRYPTION_KEY`
  must be kept stable across deployments. Losing it makes existing encrypted
  sessions unusable (users can authorize again).
- Ciphertext versioning (`v1`) is implemented, but there is no key-ring or
  online key rotation yet. Supporting rotation would need a key id in the
  ciphertext and a migration path.
- The token endpoint returns the stored access token even if it is near or past
  expiry; the app is responsible for calling `/refresh`. The broker does not
  auto-refresh inside `/token`.
- No rate limiting is built in. Add Cloudflare Rate Limiting/WAF rules for
  `/v1/sessions`, `/oauth/*` and the learning auth/AI routes before a public
  launch, and monitor 429/503 responses. AI routes can be expensive; rate-limit
  them per account/IP in addition to the membership gate.
- Learning sessions are 30 days and are validated against D1 on every call.
  There is no token-refresh endpoint; an expired session returns
  `401 session_unauthorized` and the app asks the parent to sign in again.
- Learning AI routes require active membership and a configured provider but do
  not independently persist or verify the parent's consent version; consent is
  recorded at registration (`consent_version` / `consent_accepted_at`) and the
  app also gates AI locally. A future server-side consent gate should check the
  stored version for the account on every AI call.
- The Cloudflare Worker request body is limited by the runtime. The AI
  transcribe route accepts audio up to 25 MiB and pronunciation audio up to
  5 MiB; larger requests should be rejected with 413 before providers are
  called. Hosted provider quotas/timeouts are not surfaced beyond
  `502 ai_upstream_error`.
- `GAME_PLATFORM_WEBHOOK_URL` delivery is best-effort within the emit request.
  Failed dispatches remain pending and are retried on a later emit; there is no
  scheduled retry worker. Verify `GAME_PLATFORM_WEBHOOK_SECRET` and deduplicate
  by event id on the game side.
- Learning routes do not implement CORS or browser CSRF tokens; they are
  consumed by the native app and the game platform server-to-server. Admin
  endpoints require the shared `ADMIN_API_KEY`; consider putting them behind
  Cloudflare Access or a private network in production.
- Refresh tokens are single-use at Baidu. If a refresh request is in flight
  longer than the 30-second lock timeout, another request may take over the
  stale lock by design. The fork condition protects the newer success from a
  late failure, but such a request can still consume the old refresh token;
  normal upstream timeouts are 10 seconds, below the 30-second lock window.
- `APP_RESULT_DEEPLINK` is server configuration and is validated to reject
  `javascript:`, `data:`, `file:`, and `blob:` schemes. Keep it on a dedicated
  app scheme and register an intent filter for that exact scheme/host/path.
- Baidu profile fields are stored best-effort. `profile.name` prefers
  `netdisk_name`, falls back to `baidu_name`, and is `null` if neither is
  available. Profile fetch failures never block authorization.
