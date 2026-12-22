# 视频学习后端 API（P1/P2）

本文档是 Android 视频学习功能与 `backend/`（Cloudflare Worker）之间的接口契约。实现必须与本文档一致；客户端在同一个 Worker 上调用，因此百度网盘 OAuth 路由和新的学习路由共用 `DB`（D1），但**学习路由不能因为百度网盘的变量缺失而返回 503**。

所有响应都带 `Cache-Control: no-store`。错误响应统一为 `{"error":"<code>"}`，不要向上游或客户端泄露内部异常、上游响应体、token、密码或音频内容。

## 1. 配置（`Env` 新增字段，全部可选）

```text
# 已有（百度网盘 token broker）
BAIDU_CLIENT_ID, BAIDU_CLIENT_SECRET, BAIDU_REDIRECT_URI, PUBLIC_BASE_URL, APP_RESULT_DEEPLINK, TOKEN_ENCRYPTION_KEY

# 学习账号 / 管理
ADMIN_API_KEY                 # 管理员接口；没有设置时管理员接口返回 503 server_misconfigured

# AI providers（没有设置时对应 AI 接口返回 503 ai_not_configured）
ASR_API_BASE_URL              # OpenAI 兼容 base，例如 https://api.openai.com/v1
ASR_API_KEY
ASR_MODEL                     # 例如 whisper-1 或 gpt-4o-mini-transcribe
LLM_API_BASE_URL              # OpenAI 兼容 base，例如 https://api.deepseek.com/v1
LLM_API_KEY
LLM_MODEL
AZURE_SPEECH_KEY              # Azure Speech 发音评测
AZURE_SPEECH_REGION           # 例如 eastasia

# 游戏平台联动（可选）
GAME_PLATFORM_SERVICE_KEY     # 网页游戏平台调用学习后端时的服务密钥
GAME_PLATFORM_WEBHOOK_URL     # 学习后端向游戏平台推送奖励事件
GAME_PLATFORM_WEBHOOK_SECRET  # HMAC-SHA256 签名密钥
```

`server-node.ts` 本地启动时，百度变量和学习变量均从环境变量读，缺失时对应路由 fail-closed；本地只跑学习接口时不需要百度配置。

## 2. 表结构（`backend/migrations/0002_learning.sql`）

```sql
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
```

`server-node.ts` 必须按文件名顺序执行 `migrations/*.sql` 下的全部迁移，而不是只读 `0001_init.sql`。`wrangler.toml` 增加非敏感的 `[vars]` 占位符；密钥只写在 README 的 `wrangler secret put` 说明里，不能提交真实值。

## 3. 账号

所有账号接口返回 JSON；邮箱做 `trim().toLowerCase()`。密码 8–256 字符；displayName 1–40 字符；不记录明文密码。密码哈希使用 PBKDF2-HMAC-SHA256（至少 210,000 次迭代，16 字节随机盐），比较使用恒定时间。注册不要求邮箱验证（P1 范围），但必须保存 `consentVersion` / `consentAcceptedAt`（注册请求中接受条款的版本，若客户端提供）。

会话 token：32 字节随机值的 base64url；服务端只存 SHA-256(token) 的 base64url。有效期 30 天。请求头：

```
Authorization: Bearer <token>
```

### POST /v1/learning/auth/register

```json
{ "email": "parent@example.com", "password": "......", "displayName": "小明的妈妈", "consentVersion": "2026-12" }
```

201：

```json
{
  "user": { "id": "uuid", "email": "parent@example.com", "displayName": "小明的妈妈", "createdAt": 1700000000000 },
  "session": { "token": "...", "expiresAt": 1702592000000 },
  "membership": { "tier": "free", "active": false, "expiresAt": null }
}
```

错误：`400 invalid_request`、`409 email_taken`。

### POST /v1/learning/auth/login

`{ "email", "password" }` → 200，与注册相同的响应结构（无 user 的创建时间以外的额外字段即可）。
错误：`400 invalid_request`、`401 invalid_credentials`（邮箱不存在和密码错误使用同一个错误码）。

### POST /v1/learning/auth/logout（需要 Bearer）

删除/吊销当前 session → 204。未知 token → 401 `session_unauthorized`。

### GET /v1/learning/me（需要 Bearer）

```json
{
  "user": { "id": "uuid", "email": "...", "displayName": "...", "createdAt": 1700000000000 },
  "membership": { "tier": "free", "active": false, "expiresAt": null }
}
```

### DELETE /v1/learning/me（需要 Bearer）

注销当前家长账号：删除该用户在 `learning_users` / `learning_account_sessions` /
`learning_memberships` / `learning_snapshots` / `learning_pair_codes` /
`learning_reward_events` 中的记录 → 204。未知或已失效 token → 401 `session_unauthorized`。
异常时整次删除回滚；客户端只有收到 204 才清除本地登录态（本机学习数据不清除）。

## 4. 会员

会员只有一个付费档 `premium`。`active = expiresAt !== null && expiresAt > now`。`tier` 在过期后仍返回 `premium` 或归一化为 `free` 均可，但客户端以 `active` 为准。

会员不可用游戏金币购买；会员和游戏币是两套账。购买渠道（Android 国内/海外、iOS IAP）不在本后端范围内；本后端提供：

### POST /v1/learning/membership/redeem（需要 Bearer）

`{ "code": "ABCD-EFGH" }`。查找 `learning_membership_codes` 中未兑换且哈希匹配的 code，原子地标记 `redeemed_by`；然后把会员到期时间从“当前有效到期时间或现在”向后延长 `durationDays * 86400000`。返回更新后的 `membership`。

错误：`400 invalid_code`、`409 code_already_used`（如果无法区分，统一 `400 invalid_code` 也可以接受）、`401 session_unauthorized`。

### POST /v1/learning/admin/codes

请求头 `X-Meow-Admin-Key: <ADMIN_API_KEY>`（恒定时间比较）。Body：

```json
{ "durationDays": 30, "count": 5, "tier": "premium" }
```

`count` 1–50；`durationDays` 1–3650。返回 201：

```json
{ "codes": ["ABCD-EFGH", "..."], "durationDays": 30 }
```

数据库只存 code 的 SHA-256；明文只在这一次响应里返回。code 使用 12 位字母数字（去掉易混淆字符），便于家长输入。

### POST /v1/learning/admin/grant

请求头同上。Body：`{ "email": "parent@example.com", "durationDays": 30, "source": "web_payment" }`。用于网页/支付回调发放或延长会员；返回更新后的 `membership`。错误 `404 user_not_found`。

## 5. 同步

同步的业务数据由客户端决定（当前是生词本、奖励等），服务端只提供带 revision 的原子快照。

### GET /v1/learning/sync（需要 Bearer）

```json
{ "revision": 3, "updatedAt": 1700000000000, "data": { "schemaVersion": 1, "words": [], "rewards": [] } }
```

无快照时 `{ "revision": 0, "updatedAt": null, "data": null }`。

### PUT /v1/learning/sync（需要 Bearer）

Body：

```json
{ "baseRevision": 3, "data": { "schemaVersion": 1, "words": [], "rewards": [] } }
```

- 请求体不超过 1 MiB；`data` 必须是 JSON 对象（不是数组/字符串）。
- 若 `baseRevision` 与当前 revision 不一致，返回 409：

```json
{ "error": "sync_conflict", "revision": 4, "updatedAt": 1700000000000, "data": { } }
```

- 成功：revision 加 1，返回 `200 { "revision": 4, "updatedAt": 1700000000000 }`。
- 并发更新必须用条件 UPDATE（`WHERE user_id = ? AND revision = ?`）或等效机制，绝不能静默覆盖。

## 6. AI 接口（全部要求有效 Bearer 且会员 active）

未登录 → 401 `session_unauthorized`；非会员 → 402 `membership_required`；provider 未配置 → 503 `ai_not_configured`；上游失败 → 502 `ai_upstream_error`；请求过大 → 413 `payload_too_large`。不要记录音频、字幕、对话文本。

### POST /v1/learning/ai/transcribe

`multipart/form-data`：字段 `audio`（文件，≤25 MiB）、字段 `language`（可选，默认 `en`）。
调用 OpenAI 兼容的 `/audio/transcriptions`（`response_format=verbose_json`、`timestamp_granularities[]=segment`），把结果归一到：

```json
{ "cues": [ { "startMs": 0, "endMs": 2500, "text": "Hello!" } ] }
```

如果上游只给 `text` 而没有 `segments`，用一个从 0 开始的 cue 返回，`endMs` 可用上游 `duration`（秒 × 1000），否则为 0；客户端应能接受。上游返回的 text 要 trim，空文本 cue 丢弃。

### POST /v1/learning/ai/word

Body：`{ "word": "apple", "sentence": "I eat an apple." }`（word 1–80 字符，sentence 可选，≤500 字符）。
用 LLM 生成儿童友好内容，**严格返回 JSON**：

```json
{
  "word": "apple",
  "meaningZh": "苹果",
  "partOfSpeech": "n.",
  "exampleEn": "I eat an apple every day.",
  "exampleZh": "我每天吃一个苹果。",
  "tip": "圆圆的、甜甜的水果"
}
```

后端校验字段存在且是字符串，并截断到合理长度；不要在失败时把上游原始响应返回。提示词必须强调：面向 5–10 岁中文母语儿童、只用简单英语、不输出暴力/性/成人内容、不编造，不确定时给简单通用内容。

### POST /v1/learning/ai/pronunciation

`multipart/form-data`：`audio`（WAV，≤5 MiB）、`referenceText`（必填，1–500 字符）。
调用 Azure Speech Pronunciation Assessment（`language=en-US`、`format=detailed`、`Pronunciation-Assessment` 头为 base64 的 JSON），返回：

```json
{
  "recognizedText": "I like apples",
  "scores": { "pronunciation": 87, "accuracy": 88, "fluency": 82, "completeness": 100 },
  "words": [ { "word": "like", "accuracy": 91, "errorType": "None" } ]
}
```

Azure 未识别（`RecognitionStatus != Success`）→ 422 `pronunciation_unrecognized`。字段缺失时给安全的默认值；不要把 Azure 原始错误细节返回客户端。

## 7. 游戏平台联动（P2）

账号是学习 App 自己的账号，不是游戏平台账号；游戏平台通过配对码把已有账号与游戏内玩家 ID 关联。

### POST /v1/learning/integration/pair-code（需要 Bearer）

生成一次性 8 位配对码（去掉易混淆字符），有效期 10 分钟，返回：

```json
{ "code": "ABCD2345", "expiresAt": 1700000600000 }
```

数据库只存哈希；同一用户生成新码时旧码可以保留到过期。

### GET /v1/learning/integration/status（需要 Bearer）

返回当前家长账号是否已绑定游戏玩家：

```json
{ "linked": true, "gamePlayerId": "player-123" }
```

未绑定时 `{ "linked": false, "gamePlayerId": null }`。只返回当前账号自己的状态，便于奖励页展示。

### POST /v1/learning/integration/pair

请求头 `X-Meow-Service-Key: <GAME_PLATFORM_SERVICE_KEY>`。Body：`{ "code": "ABCD2345", "gamePlayerId": "player-123" }`。
校验 code 未消费且未过期，写入 `learning_users.game_player_id/game_linked_at`（一个 gamePlayerId 只能绑定一个用户），标记 code 已消费。返回 `{ "userId": "uuid" }`。错误：`400 invalid_code`、`409 game_player_already_linked`、`503 server_misconfigured`（未配置服务密钥）。

### POST /v1/learning/rewards/emit（需要 Bearer）

Body：

```json
{ "events": [ { "id": "seg:...", "type": "STAR", "title": "完成第 1 段", "stars": 3, "lessonId": "uuid", "createdAt": 1700000000000 } ] }
```

`id` 幂等去重（`learning_reward_events` 主键）。保存事件；若用户已绑定 `game_player_id` 且配置了 `GAME_PLATFORM_WEBHOOK_URL`/`GAME_PLATFORM_WEBHOOK_SECRET`，用 HMAC-SHA256 签名后 POST 到 webhook：

```
X-Meow-Signature: sha256=<hex hmac of raw body>
Content-Type: application/json
```

Body：`{ "userId": "...", "gamePlayerId": "...", "events": [ ... ] }`。webhook 失败不应让本接口失败；记录 `dispatched_at` 只在成功时写入（允许下一次重试）。返回 `{ "accepted": <新接受的事件数> }`。

## 8. 安全与其它约束

- 所有耗时查询/写入都要 `await`；不要把 Promise 当对象直接序列化。
- 注册/登录错误不要泄露“邮箱是否存在”。
- 错误响应中不包含邮箱、token、密码哈希、上游 URL、上游响应体。
- 管理员/服务密钥用恒定时间比较。
- 学习路由只用 `DB`；不要调用 `loadConfig(env)`（那是百度配置，缺变量会让学习接口 503）。
- `createApp` 需要把 `/v1/learning/` 前缀路由到新的学习 handler；原有 `/health`、`/v1/sessions`、`/oauth/baidu/*` 行为保持不变。
- 新增 tests 用 Node 内置 SQLite 或现有 D1 shim 做真实 SQL 测试；所有现有 tests 必须继续通过。`npm run typecheck` 和 `npm test` 必须成功。
- 在 `backend/README.md` 中追加学习接口、配置、迁移、管理员发放会员和测试的说明；`.dev.vars.example` 同步新变量名（不填真实密钥）。
- 不要修改 Android 工程或前端代码。
