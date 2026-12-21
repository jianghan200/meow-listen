import type { FetchLike } from '../app';
import { ConfigError } from '../config';
import { constantTimeEqual } from '../crypto';
import type { RandomBytes } from '../crypto';
import type { Env } from '../env';
import {
  errorResponse,
  isRecord,
  jsonResponse,
  methodNotAllowed,
  noContentResponse,
  readJsonBody,
} from '../http';
import {
  assessPronunciation,
  generateWordContent,
  transcribeAudio,
} from './ai';
import {
  loadAsrConfig,
  loadAzureSpeechConfig,
  loadGameWebhookConfig,
  loadLlmConfig,
  requireAdminKey,
  requireServiceKey,
} from './config';
import {
  CODE_ALPHABET,
  DUMMY_PASSWORD_HASH,
  MAX_PASSWORD_LENGTH,
  MEMBERSHIP_CODE_LENGTH,
  MIN_PASSWORD_LENGTH,
  PAIR_CODE_LENGTH,
  SESSION_TTL_MS,
  formatMembershipCode,
  generateCode,
  generateSessionToken,
  hashOpaqueValue,
  hashPassword,
  hmacSha256Hex,
  normalizeMembershipCode,
  normalizePairCode,
  verifyPassword,
} from './crypto';
import { readMultipartForm } from './forms';
import { LearningStore } from './store';
import type { LearningUser, MembershipRecord } from './store';

export interface LearningRuntime {
  fetch: FetchLike;
  now: () => number;
  randomBytes: RandomBytes;
}

const ADMIN_KEY_HEADER = 'X-Meow-Admin-Key';
const SERVICE_KEY_HEADER = 'X-Meow-Service-Key';

const MAX_AUTH_REQUEST_BYTES = 8 * 1024;
const MAX_ADMIN_REQUEST_BYTES = 8 * 1024;
const MAX_REDEEM_REQUEST_BYTES = 4 * 1024;
const MAX_SYNC_REQUEST_BYTES = 1024 * 1024;
const MAX_WORD_REQUEST_BYTES = 8 * 1024;
const MAX_REWARD_REQUEST_BYTES = 256 * 1024;
const MAX_PAIR_REQUEST_BYTES = 8 * 1024;

const MAX_TRANSCRIBE_AUDIO_BYTES = 25 * 1024 * 1024;
const MAX_TRANSCRIBE_REQUEST_BYTES = MAX_TRANSCRIBE_AUDIO_BYTES + 128 * 1024;
const MAX_PRONUNCIATION_AUDIO_BYTES = 5 * 1024 * 1024;
const MAX_PRONUNCIATION_REQUEST_BYTES =
  MAX_PRONUNCIATION_AUDIO_BYTES + 128 * 1024;

const MAX_EMAIL_LENGTH = 254;
const MAX_DISPLAY_NAME_LENGTH = 40;
const MAX_CONSENT_VERSION_LENGTH = 64;
const MAX_WORD_LENGTH = 80;
const MAX_SENTENCE_LENGTH = 500;
const MAX_REFERENCE_TEXT_LENGTH = 500;
const MAX_GAME_PLAYER_ID_LENGTH = 128;
const MAX_SOURCE_LENGTH = 100;
const MAX_EVENT_COUNT = 100;
const MAX_EVENT_ID_LENGTH = 200;
const MAX_PAIR_CODE_TTL_MS = 10 * 60 * 1000;
const WEBHOOK_TIMEOUT_MS = 10_000;

const EMAIL_PATTERN = /^[^\s@]+@[^\s@]+$/;
const BEARER_PATTERN = /^Bearer[ \t]+([A-Za-z0-9_-]{32,128})$/;
const SESSION_TOKEN_PATTERN = /^[A-Za-z0-9_-]{43}$/;
const LANGUAGE_PATTERN = /^[A-Za-z0-9-]{2,16}$/;

interface MembershipView {
  tier: string;
  active: boolean;
  expiresAt: number | null;
}

interface AuthenticatedUser {
  user: LearningUser;
  tokenHash: string;
}

type JsonRecordResult =
  | { ok: true; value: Record<string, unknown> }
  | { ok: false; response: Response };

type MemberGateResult =
  | { ok: true; auth: AuthenticatedUser; now: number }
  | { ok: false; response: Response };

function normalizeEmail(value: string): string {
  return value.trim().toLowerCase();
}

function isValidEmail(value: string): boolean {
  return (
    value.length >= 3 &&
    value.length <= MAX_EMAIL_LENGTH &&
    EMAIL_PATTERN.test(value) &&
    !/[\p{Cc}]/u.test(value)
  );
}

function hasControlCharacters(value: string): boolean {
  return /\p{Cc}/u.test(value);
}

function userView(user: LearningUser): Record<string, unknown> {
  return {
    id: user.id,
    email: user.email,
    displayName: user.displayName,
    createdAt: user.createdAt,
  };
}

function membershipView(
  membership: MembershipRecord | null,
  now: number,
): MembershipView {
  if (membership === null) {
    return { tier: 'free', active: false, expiresAt: null };
  }
  const active = membership.expiresAt > now;
  return {
    tier: active ? membership.tier : 'free',
    active,
    expiresAt: membership.expiresAt,
  };
}

function isMembershipActive(
  membership: MembershipRecord | null,
  now: number,
): boolean {
  return membership !== null && membership.expiresAt > now;
}

function isUniqueConstraintError(error: unknown): boolean {
  return (
    error instanceof Error &&
    /unique constraint failed/i.test(error.message)
  );
}

async function readJsonRecord(
  request: Request,
  maxBytes: number,
): Promise<JsonRecordResult> {
  const body = await readJsonBody(request, maxBytes);
  if (!body.ok) {
    return { ok: false, response: errorResponse(body.error, body.status) };
  }
  if (!isRecord(body.value)) {
    return {
      ok: false,
      response: errorResponse('invalid_request', 400),
    };
  }
  return { ok: true, value: body.value };
}

async function authenticateBearer(
  request: Request,
  store: LearningStore,
  now: number,
): Promise<AuthenticatedUser | null> {
  const header = request.headers.get('Authorization');
  if (header === null) {
    return null;
  }
  const match = BEARER_PATTERN.exec(header.trim());
  if (match === null) {
    return null;
  }
  const token = match[1]!;
  if (!SESSION_TOKEN_PATTERN.test(token)) {
    return null;
  }

  const tokenHash = await hashOpaqueValue(token);
  const session = await store.getActiveSession(tokenHash, now);
  if (session === null) {
    return null;
  }
  const user = await store.getUserById(session.userId);
  if (user === null) {
    return null;
  }
  return { user, tokenHash };
}

async function requireActiveMember(
  request: Request,
  store: LearningStore,
  runtime: LearningRuntime,
): Promise<MemberGateResult> {
  const now = runtime.now();
  const auth = await authenticateBearer(request, store, now);
  if (auth === null) {
    return {
      ok: false,
      response: errorResponse('session_unauthorized', 401),
    };
  }
  const membership = await store.getMembership(auth.user.id);
  if (!isMembershipActive(membership, now)) {
    return {
      ok: false,
      response: errorResponse('membership_required', 402),
    };
  }
  return { ok: true, auth, now };
}

async function requireAdmin(
  request: Request,
  env: Env,
): Promise<Response | null> {
  // Missing ADMIN_API_KEY throws ConfigError, mapped to 503 by the app.
  const expected = requireAdminKey(env);
  const provided = request.headers.get(ADMIN_KEY_HEADER) ?? '';
  if (!constantTimeEqual(provided, expected)) {
    return errorResponse('admin_unauthorized', 401);
  }
  return null;
}

async function requireService(
  request: Request,
  env: Env,
): Promise<Response | null> {
  const expected = requireServiceKey(env);
  const provided = request.headers.get(SERVICE_KEY_HEADER) ?? '';
  if (!constantTimeEqual(provided, expected)) {
    return errorResponse('service_unauthorized', 401);
  }
  return null;
}

async function createAccountSession(
  store: LearningStore,
  runtime: LearningRuntime,
  userId: string,
  now: number,
): Promise<{ token: string; expiresAt: number }> {
  const token = generateSessionToken(runtime.randomBytes);
  const tokenHash = await hashOpaqueValue(token);
  const expiresAt = now + SESSION_TTL_MS;
  await store.createSession({ tokenHash, userId, now, expiresAt });
  return { token, expiresAt };
}

async function handleRegister(
  request: Request,
  store: LearningStore,
  runtime: LearningRuntime,
): Promise<Response> {
  const parsed = await readJsonRecord(request, MAX_AUTH_REQUEST_BYTES);
  if (!parsed.ok) {
    return parsed.response;
  }
  const value = parsed.value;

  if (
    typeof value.email !== 'string' ||
    typeof value.password !== 'string' ||
    typeof value.displayName !== 'string'
  ) {
    return errorResponse('invalid_request', 400);
  }

  const email = normalizeEmail(value.email);
  if (!isValidEmail(email)) {
    return errorResponse('invalid_request', 400);
  }
  if (
    value.password.length < MIN_PASSWORD_LENGTH ||
    value.password.length > MAX_PASSWORD_LENGTH
  ) {
    return errorResponse('invalid_request', 400);
  }

  const displayName = value.displayName.trim();
  if (
    displayName.length < 1 ||
    displayName.length > MAX_DISPLAY_NAME_LENGTH ||
    hasControlCharacters(displayName)
  ) {
    return errorResponse('invalid_request', 400);
  }

  let consentVersion: string | null = null;
  if (value.consentVersion !== undefined && value.consentVersion !== null) {
    if (typeof value.consentVersion !== 'string') {
      return errorResponse('invalid_request', 400);
    }
    const trimmed = value.consentVersion.trim();
    if (
      trimmed.length === 0 ||
      trimmed.length > MAX_CONSENT_VERSION_LENGTH ||
      hasControlCharacters(trimmed)
    ) {
      return errorResponse('invalid_request', 400);
    }
    consentVersion = trimmed;
  }

  const existing = await store.getUserByEmail(email);
  if (existing !== null) {
    return errorResponse('email_taken', 409);
  }

  const now = runtime.now();
  const passwordHash = await hashPassword(
    value.password,
    runtime.randomBytes,
  );
  const userId = crypto.randomUUID();

  try {
    await store.createUser({
      id: userId,
      email,
      displayName,
      passwordHash,
      now,
      consentVersion,
      consentAcceptedAt: consentVersion === null ? null : now,
    });
  } catch (error) {
    if (isUniqueConstraintError(error)) {
      const raced = await store.getUserByEmail(email);
      if (raced !== null) {
        return errorResponse('email_taken', 409);
      }
    }
    throw error;
  }

  const session = await createAccountSession(store, runtime, userId, now);

  return jsonResponse(
    {
      user: {
        id: userId,
        email,
        displayName,
        createdAt: now,
      },
      session,
      membership: { tier: 'free', active: false, expiresAt: null },
    },
    201,
  );
}

async function handleLogin(
  request: Request,
  store: LearningStore,
  runtime: LearningRuntime,
): Promise<Response> {
  const parsed = await readJsonRecord(request, MAX_AUTH_REQUEST_BYTES);
  if (!parsed.ok) {
    return parsed.response;
  }
  const value = parsed.value;

  if (
    typeof value.email !== 'string' ||
    typeof value.password !== 'string' ||
    value.password.length === 0 ||
    value.password.length > 1024
  ) {
    return errorResponse('invalid_request', 400);
  }

  const email = normalizeEmail(value.email);
  if (!isValidEmail(email)) {
    return errorResponse('invalid_request', 400);
  }

  const now = runtime.now();
  const user = await store.getUserByEmail(email);
  if (user === null) {
    // Spend the same PBKDF2 work as a real account so unknown-email and
    // wrong-password responses are not trivially distinguishable by timing.
    await verifyPassword(value.password, DUMMY_PASSWORD_HASH);
    return errorResponse('invalid_credentials', 401);
  }

  const valid = await verifyPassword(value.password, user.passwordHash);
  if (!valid) {
    return errorResponse('invalid_credentials', 401);
  }

  const session = await createAccountSession(store, runtime, user.id, now);
  const membership = await store.getMembership(user.id);

  return jsonResponse({
    user: userView(user),
    session,
    membership: membershipView(membership, now),
  });
}

async function handleLogout(
  request: Request,
  store: LearningStore,
  runtime: LearningRuntime,
): Promise<Response> {
  const now = runtime.now();
  const auth = await authenticateBearer(request, store, now);
  if (auth === null) {
    return errorResponse('session_unauthorized', 401);
  }
  const revoked = await store.revokeSession(auth.tokenHash, now);
  if (!revoked) {
    return errorResponse('session_unauthorized', 401);
  }
  return noContentResponse();
}

async function handleMe(
  request: Request,
  store: LearningStore,
  runtime: LearningRuntime,
): Promise<Response> {
  const now = runtime.now();
  const auth = await authenticateBearer(request, store, now);
  if (auth === null) {
    return errorResponse('session_unauthorized', 401);
  }
  const membership = await store.getMembership(auth.user.id);
  return jsonResponse({
    user: userView(auth.user),
    membership: membershipView(membership, now),
  });
}

async function handleDeleteMe(
  request: Request,
  store: LearningStore,
  runtime: LearningRuntime,
): Promise<Response> {
  const now = runtime.now();
  const auth = await authenticateBearer(request, store, now);
  if (auth === null) {
    return errorResponse('session_unauthorized', 401);
  }
  await store.deleteUserAndData(auth.user.id);
  return noContentResponse();
}

async function handleMembershipRedeem(
  request: Request,
  store: LearningStore,
  runtime: LearningRuntime,
): Promise<Response> {
  const now = runtime.now();
  const auth = await authenticateBearer(request, store, now);
  if (auth === null) {
    return errorResponse('session_unauthorized', 401);
  }

  const parsed = await readJsonRecord(request, MAX_REDEEM_REQUEST_BYTES);
  if (!parsed.ok) {
    return parsed.response;
  }
  if (typeof parsed.value.code !== 'string') {
    return errorResponse('invalid_code', 400);
  }
  const code = normalizeMembershipCode(parsed.value.code);
  if (code === null) {
    return errorResponse('invalid_code', 400);
  }

  const codeHash = await hashOpaqueValue(code);
  const record = await store.getMembershipCode(codeHash);
  if (record === null) {
    return errorResponse('invalid_code', 400);
  }
  if (record.redeemedBy !== null) {
    return errorResponse('code_already_used', 409);
  }

  const redeemed = await store.redeemMembershipCode(
    codeHash,
    auth.user.id,
    now,
  );
  if (!redeemed) {
    const latest = await store.getMembershipCode(codeHash);
    if (latest !== null && latest.redeemedBy !== null) {
      return errorResponse('code_already_used', 409);
    }
    return errorResponse('invalid_code', 400);
  }

  const membership = await store.extendMembership({
    userId: auth.user.id,
    tier: record.tier,
    durationDays: record.durationDays,
    now,
    source: 'membership_code',
  });

  return jsonResponse({ membership: membershipView(membership, now) });
}

async function handleAdminCreateCodes(
  request: Request,
  env: Env,
  store: LearningStore,
  runtime: LearningRuntime,
): Promise<Response> {
  const gate = await requireAdmin(request, env);
  if (gate !== null) {
    return gate;
  }

  const parsed = await readJsonRecord(request, MAX_ADMIN_REQUEST_BYTES);
  if (!parsed.ok) {
    return parsed.response;
  }
  const value = parsed.value;

  const durationDays = value.durationDays;
  const count = value.count;
  if (
    typeof durationDays !== 'number' ||
    !Number.isInteger(durationDays) ||
    durationDays < 1 ||
    durationDays > 3650 ||
    typeof count !== 'number' ||
    !Number.isInteger(count) ||
    count < 1 ||
    count > 50
  ) {
    return errorResponse('invalid_request', 400);
  }

  if (value.tier !== undefined && value.tier !== null) {
    if (
      typeof value.tier !== 'string' ||
      value.tier.trim().toLowerCase() !== 'premium'
    ) {
      return errorResponse('invalid_request', 400);
    }
  }

  const now = runtime.now();
  const codes: string[] = [];
  const seen = new Set<string>();
  let attempts = 0;

  while (codes.length < count) {
    attempts += 1;
    if (attempts > count * 20) {
      throw new Error('Unable to generate unique codes');
    }
    const code = generateCode(
      runtime.randomBytes,
      MEMBERSHIP_CODE_LENGTH,
      CODE_ALPHABET,
    );
    if (seen.has(code)) {
      continue;
    }
    seen.add(code);
    const codeHash = await hashOpaqueValue(code);
    try {
      await store.insertMembershipCode({
        codeHash,
        tier: 'premium',
        durationDays,
        now,
      });
    } catch (error) {
      if (isUniqueConstraintError(error)) {
        seen.delete(code);
        continue;
      }
      throw error;
    }
    codes.push(formatMembershipCode(code));
  }

  return jsonResponse({ codes, durationDays }, 201);
}

async function handleAdminGrant(
  request: Request,
  env: Env,
  store: LearningStore,
  runtime: LearningRuntime,
): Promise<Response> {
  const gate = await requireAdmin(request, env);
  if (gate !== null) {
    return gate;
  }

  const parsed = await readJsonRecord(request, MAX_ADMIN_REQUEST_BYTES);
  if (!parsed.ok) {
    return parsed.response;
  }
  const value = parsed.value;

  if (typeof value.email !== 'string') {
    return errorResponse('invalid_request', 400);
  }
  const email = normalizeEmail(value.email);
  if (!isValidEmail(email)) {
    return errorResponse('invalid_request', 400);
  }

  const durationDays = value.durationDays;
  if (
    typeof durationDays !== 'number' ||
    !Number.isInteger(durationDays) ||
    durationDays < 1 ||
    durationDays > 3650
  ) {
    return errorResponse('invalid_request', 400);
  }

  let source = 'admin_grant';
  if (value.source !== undefined && value.source !== null) {
    if (typeof value.source !== 'string') {
      return errorResponse('invalid_request', 400);
    }
    const trimmed = value.source.trim();
    if (
      trimmed.length === 0 ||
      trimmed.length > MAX_SOURCE_LENGTH ||
      hasControlCharacters(trimmed)
    ) {
      return errorResponse('invalid_request', 400);
    }
    source = trimmed;
  }

  const user = await store.getUserByEmail(email);
  if (user === null) {
    return errorResponse('user_not_found', 404);
  }

  const now = runtime.now();
  const membership = await store.extendMembership({
    userId: user.id,
    tier: 'premium',
    durationDays,
    now,
    source,
  });

  return jsonResponse({ membership: membershipView(membership, now) });
}

function parseSnapshotData(dataJson: string): unknown {
  try {
    return JSON.parse(dataJson) as unknown;
  } catch {
    return null;
  }
}

async function handleSyncGet(
  request: Request,
  store: LearningStore,
  runtime: LearningRuntime,
): Promise<Response> {
  const now = runtime.now();
  const auth = await authenticateBearer(request, store, now);
  if (auth === null) {
    return errorResponse('session_unauthorized', 401);
  }

  const snapshot = await store.getSnapshot(auth.user.id);
  if (snapshot === null) {
    return jsonResponse({ revision: 0, updatedAt: null, data: null });
  }
  return jsonResponse({
    revision: snapshot.revision,
    updatedAt: snapshot.updatedAt,
    data: parseSnapshotData(snapshot.dataJson),
  });
}

function syncConflictResponse(
  snapshot: { revision: number; updatedAt: number; dataJson: string } | null,
): Response {
  return jsonResponse(
    {
      error: 'sync_conflict',
      revision: snapshot?.revision ?? 0,
      updatedAt: snapshot?.updatedAt ?? null,
      data: snapshot === null ? null : parseSnapshotData(snapshot.dataJson),
    },
    409,
  );
}

async function handleSyncPut(
  request: Request,
  store: LearningStore,
  runtime: LearningRuntime,
): Promise<Response> {
  const now = runtime.now();
  const auth = await authenticateBearer(request, store, now);
  if (auth === null) {
    return errorResponse('session_unauthorized', 401);
  }

  const parsed = await readJsonRecord(request, MAX_SYNC_REQUEST_BYTES);
  if (!parsed.ok) {
    return parsed.response;
  }
  const value = parsed.value;

  const baseRevision = value.baseRevision;
  if (
    typeof baseRevision !== 'number' ||
    !Number.isInteger(baseRevision) ||
    baseRevision < 0
  ) {
    return errorResponse('invalid_request', 400);
  }
  if (!isRecord(value.data)) {
    return errorResponse('invalid_request', 400);
  }

  const dataJson = JSON.stringify(value.data);
  const userId = auth.user.id;
  const current = await store.getSnapshot(userId);
  const currentRevision = current?.revision ?? 0;

  if (currentRevision !== baseRevision) {
    return syncConflictResponse(current);
  }

  if (current === null) {
    const inserted = await store.insertSnapshotIfAbsent({
      userId,
      revision: 1,
      updatedAt: now,
      dataJson,
    });
    if (!inserted) {
      const latest = await store.getSnapshot(userId);
      return syncConflictResponse(latest);
    }
    return jsonResponse({ revision: 1, updatedAt: now });
  }

  const updated = await store.updateSnapshotIfRevision({
    userId,
    baseRevision,
    updatedAt: now,
    dataJson,
  });
  if (!updated) {
    const latest = await store.getSnapshot(userId);
    return syncConflictResponse(latest);
  }
  return jsonResponse({ revision: baseRevision + 1, updatedAt: now });
}

async function handleTranscribe(
  request: Request,
  env: Env,
  store: LearningStore,
  runtime: LearningRuntime,
): Promise<Response> {
  const gate = await requireActiveMember(request, store, runtime);
  if (!gate.ok) {
    return gate.response;
  }

  const config = loadAsrConfig(env);
  if (config === null) {
    return errorResponse('ai_not_configured', 503);
  }

  const multipart = await readMultipartForm(
    request,
    MAX_TRANSCRIBE_REQUEST_BYTES,
  );
  if (!multipart.ok) {
    return errorResponse(multipart.error, multipart.status);
  }
  const form = multipart.form;

  const audio = form.get('audio');
  if (audio === null || typeof audio === 'string') {
    return errorResponse('invalid_request', 400);
  }
  if (audio.size > MAX_TRANSCRIBE_AUDIO_BYTES) {
    return errorResponse('payload_too_large', 413);
  }
  if (audio.size === 0) {
    return errorResponse('invalid_request', 400);
  }

  let language = 'en';
  const languageValue = form.get('language');
  if (languageValue !== null) {
    if (typeof languageValue !== 'string') {
      return errorResponse('invalid_request', 400);
    }
    const trimmed = languageValue.trim();
    if (trimmed.length > 0) {
      if (!LANGUAGE_PATTERN.test(trimmed)) {
        return errorResponse('invalid_request', 400);
      }
      language = trimmed;
    }
  }

  const result = await transcribeAudio({
    config,
    audio,
    filename: audio.name.length > 0 ? audio.name : 'audio',
    language,
    fetchImpl: runtime.fetch,
  });
  if (!result.ok) {
    return errorResponse('ai_upstream_error', 502);
  }
  return jsonResponse({ cues: result.cues });
}

async function handleWord(
  request: Request,
  env: Env,
  store: LearningStore,
  runtime: LearningRuntime,
): Promise<Response> {
  const gate = await requireActiveMember(request, store, runtime);
  if (!gate.ok) {
    return gate.response;
  }

  const config = loadLlmConfig(env);
  if (config === null) {
    return errorResponse('ai_not_configured', 503);
  }

  const parsed = await readJsonRecord(request, MAX_WORD_REQUEST_BYTES);
  if (!parsed.ok) {
    return parsed.response;
  }
  const value = parsed.value;

  if (typeof value.word !== 'string') {
    return errorResponse('invalid_request', 400);
  }
  const word = value.word.trim();
  if (
    word.length < 1 ||
    word.length > MAX_WORD_LENGTH ||
    hasControlCharacters(word)
  ) {
    return errorResponse('invalid_request', 400);
  }

  let sentence: string | null = null;
  if (value.sentence !== undefined && value.sentence !== null) {
    if (typeof value.sentence !== 'string') {
      return errorResponse('invalid_request', 400);
    }
    const trimmed = value.sentence.trim();
    if (
      trimmed.length > MAX_SENTENCE_LENGTH ||
      hasControlCharacters(trimmed)
    ) {
      return errorResponse('invalid_request', 400);
    }
    if (trimmed.length > 0) {
      sentence = trimmed;
    }
  }

  const result = await generateWordContent({
    config,
    word,
    sentence,
    fetchImpl: runtime.fetch,
  });
  if (!result.ok) {
    return errorResponse('ai_upstream_error', 502);
  }
  return jsonResponse(result.content);
}

async function handlePronunciation(
  request: Request,
  env: Env,
  store: LearningStore,
  runtime: LearningRuntime,
): Promise<Response> {
  const gate = await requireActiveMember(request, store, runtime);
  if (!gate.ok) {
    return gate.response;
  }

  const config = loadAzureSpeechConfig(env);
  if (config === null) {
    return errorResponse('ai_not_configured', 503);
  }

  const multipart = await readMultipartForm(
    request,
    MAX_PRONUNCIATION_REQUEST_BYTES,
  );
  if (!multipart.ok) {
    return errorResponse(multipart.error, multipart.status);
  }
  const form = multipart.form;

  const audio = form.get('audio');
  if (audio === null || typeof audio === 'string') {
    return errorResponse('invalid_request', 400);
  }
  if (audio.size > MAX_PRONUNCIATION_AUDIO_BYTES) {
    return errorResponse('payload_too_large', 413);
  }
  if (audio.size === 0) {
    return errorResponse('invalid_request', 400);
  }

  const referenceTextValue = form.get('referenceText');
  if (typeof referenceTextValue !== 'string') {
    return errorResponse('invalid_request', 400);
  }
  const referenceText = referenceTextValue.trim();
  if (
    referenceText.length < 1 ||
    referenceText.length > MAX_REFERENCE_TEXT_LENGTH ||
    hasControlCharacters(referenceText)
  ) {
    return errorResponse('invalid_request', 400);
  }

  const audioBytes = new Uint8Array(await audio.arrayBuffer());
  if (audioBytes.byteLength > MAX_PRONUNCIATION_AUDIO_BYTES) {
    return errorResponse('payload_too_large', 413);
  }

  const result = await assessPronunciation({
    config,
    audio: audioBytes,
    referenceText,
    fetchImpl: runtime.fetch,
  });
  if (!result.ok) {
    if (result.reason === 'unrecognized') {
      return errorResponse('pronunciation_unrecognized', 422);
    }
    return errorResponse('ai_upstream_error', 502);
  }
  return jsonResponse(result.result);
}

async function handlePairCode(
  request: Request,
  store: LearningStore,
  runtime: LearningRuntime,
): Promise<Response> {
  const now = runtime.now();
  const auth = await authenticateBearer(request, store, now);
  if (auth === null) {
    return errorResponse('session_unauthorized', 401);
  }

  const code = generateCode(
    runtime.randomBytes,
    PAIR_CODE_LENGTH,
    CODE_ALPHABET,
  );
  const codeHash = await hashOpaqueValue(code);
  const expiresAt = now + MAX_PAIR_CODE_TTL_MS;
  await store.insertPairCode({
    codeHash,
    userId: auth.user.id,
    now,
    expiresAt,
  });

  return jsonResponse({ code, expiresAt });
}

async function releasePairCodeSafely(
  store: LearningStore,
  input: { codeHash: string; userId: string; consumedAt: number },
): Promise<void> {
  try {
    await store.releasePairCode(input);
  } catch {
    // Best-effort rollback; the original failure is reported to the caller.
  }
}

async function handlePairStatus(
  request: Request,
  store: LearningStore,
  runtime: LearningRuntime,
): Promise<Response> {
  const now = runtime.now();
  const auth = await authenticateBearer(request, store, now);
  if (auth === null) {
    return errorResponse('session_unauthorized', 401);
  }
  return jsonResponse({
    linked: auth.user.gamePlayerId !== null,
    gamePlayerId: auth.user.gamePlayerId,
  });
}

async function handlePair(
  request: Request,
  env: Env,
  store: LearningStore,
  runtime: LearningRuntime,
): Promise<Response> {
  const gate = await requireService(request, env);
  if (gate !== null) {
    return gate;
  }

  const parsed = await readJsonRecord(request, MAX_PAIR_REQUEST_BYTES);
  if (!parsed.ok) {
    return parsed.response;
  }
  const value = parsed.value;

  if (typeof value.code !== 'string' || typeof value.gamePlayerId !== 'string') {
    return errorResponse('invalid_request', 400);
  }
  const code = normalizePairCode(value.code);
  if (code === null) {
    return errorResponse('invalid_code', 400);
  }
  const gamePlayerId = value.gamePlayerId.trim();
  if (
    gamePlayerId.length < 1 ||
    gamePlayerId.length > MAX_GAME_PLAYER_ID_LENGTH ||
    hasControlCharacters(gamePlayerId)
  ) {
    return errorResponse('invalid_request', 400);
  }

  const now = runtime.now();
  const codeHash = await hashOpaqueValue(code);
  const record = await store.getPairCode(codeHash);
  if (
    record === null ||
    record.consumedBy !== null ||
    record.expiresAt <= now
  ) {
    return errorResponse('invalid_code', 400);
  }

  const user = await store.getUserById(record.userId);
  if (user === null) {
    return errorResponse('invalid_code', 400);
  }

  if (user.gamePlayerId !== null && user.gamePlayerId !== gamePlayerId) {
    return errorResponse('game_player_already_linked', 409);
  }
  const existing = await store.getUserByGamePlayerId(gamePlayerId);
  if (existing !== null && existing.id !== user.id) {
    return errorResponse('game_player_already_linked', 409);
  }

  const claimed = await store.claimPairCode({
    codeHash,
    userId: user.id,
    now,
  });
  if (!claimed) {
    return errorResponse('invalid_code', 400);
  }

  if (user.gamePlayerId !== gamePlayerId) {
    let linked = false;
    try {
      linked = await store.linkGamePlayer({
        userId: user.id,
        gamePlayerId,
        now,
      });
    } catch (error) {
      await releasePairCodeSafely(store, {
        codeHash,
        userId: user.id,
        consumedAt: now,
      });
      if (isUniqueConstraintError(error)) {
        return errorResponse('game_player_already_linked', 409);
      }
      throw error;
    }
    if (!linked) {
      await releasePairCodeSafely(store, {
        codeHash,
        userId: user.id,
        consumedAt: now,
      });
      return errorResponse('game_player_already_linked', 409);
    }
  }

  return jsonResponse({ userId: user.id });
}

async function sendRewardWebhook(input: {
  url: string;
  secret: string;
  body: string;
  fetchImpl: FetchLike;
}): Promise<boolean> {
  let signature: string;
  try {
    signature = await hmacSha256Hex(input.secret, input.body);
  } catch {
    return false;
  }

  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), WEBHOOK_TIMEOUT_MS);
  try {
    const response = await input.fetchImpl(input.url, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'X-Meow-Signature': `sha256=${signature}`,
      },
      body: input.body,
      redirect: 'error',
      signal: controller.signal,
    });
    try {
      await response.body?.cancel();
    } catch {
      // The status code is all that matters for dispatch accounting.
    }
    return response.ok;
  } catch {
    return false;
  } finally {
    clearTimeout(timer);
  }
}

async function handleRewardEmit(
  request: Request,
  env: Env,
  store: LearningStore,
  runtime: LearningRuntime,
): Promise<Response> {
  const now = runtime.now();
  const auth = await authenticateBearer(request, store, now);
  if (auth === null) {
    return errorResponse('session_unauthorized', 401);
  }

  const parsed = await readJsonRecord(request, MAX_REWARD_REQUEST_BYTES);
  if (!parsed.ok) {
    return parsed.response;
  }
  const events = parsed.value.events;
  if (!Array.isArray(events) || events.length > MAX_EVENT_COUNT) {
    return errorResponse('invalid_request', 400);
  }

  const validated: Array<{ eventId: string; payloadJson: string }> = [];
  for (const event of events) {
    if (!isRecord(event)) {
      return errorResponse('invalid_request', 400);
    }
    const eventId = event.id;
    if (
      typeof eventId !== 'string' ||
      eventId.length < 1 ||
      eventId.length > MAX_EVENT_ID_LENGTH
    ) {
      return errorResponse('invalid_request', 400);
    }
    validated.push({ eventId, payloadJson: JSON.stringify(event) });
  }

  let accepted = 0;
  for (const event of validated) {
    const inserted = await store.insertRewardEvent({
      userId: auth.user.id,
      eventId: event.eventId,
      payloadJson: event.payloadJson,
      now,
    });
    if (inserted) {
      accepted += 1;
    }
  }

  // Webhook delivery is best-effort. A failure never fails the emit call and
  // leaves dispatched_at NULL so a later emit can retry the pending events.
  try {
    const gamePlayerId = auth.user.gamePlayerId;
    const webhook = loadGameWebhookConfig(env);
    if (gamePlayerId !== null && webhook !== null) {
      const pending = await store.listUndispatchedRewards(auth.user.id);
      const included: string[] = [];
      const payloads: unknown[] = [];
      for (const record of pending) {
        try {
          payloads.push(JSON.parse(record.payloadJson) as unknown);
          included.push(record.eventId);
        } catch {
          // Skip a malformed stored row; it remains pending and undispatched.
        }
      }

      if (included.length > 0) {
        const body = JSON.stringify({
          userId: auth.user.id,
          gamePlayerId,
          events: payloads,
        });
        const delivered = await sendRewardWebhook({
          url: webhook.url,
          secret: webhook.secret,
          body,
          fetchImpl: runtime.fetch,
        });
        if (delivered) {
          await store.markRewardsDispatched(auth.user.id, included, now);
        }
      }
    }
  } catch {
    // Deliberately swallow dispatch/accounting errors so the accepted events
    // remain saved and the endpoint still returns the accepted count.
  }

  return jsonResponse({ accepted });
}

async function routeLearningRequest(
  request: Request,
  env: Env,
  runtime: LearningRuntime,
): Promise<Response> {
  const url = new URL(request.url);
  const path = url.pathname;
  const method = request.method.toUpperCase();

  if (env.DB === undefined) {
    throw new ConfigError(['DB']);
  }
  const store = new LearningStore(env.DB);

  if (path === '/v1/learning/auth/register') {
    if (method !== 'POST') {
      return methodNotAllowed('POST');
    }
    return handleRegister(request, store, runtime);
  }

  if (path === '/v1/learning/auth/login') {
    if (method !== 'POST') {
      return methodNotAllowed('POST');
    }
    return handleLogin(request, store, runtime);
  }

  if (path === '/v1/learning/auth/logout') {
    if (method !== 'POST') {
      return methodNotAllowed('POST');
    }
    return handleLogout(request, store, runtime);
  }

  if (path === '/v1/learning/me') {
    if (method === 'GET') {
      return handleMe(request, store, runtime);
    }
    if (method === 'DELETE') {
      return handleDeleteMe(request, store, runtime);
    }
    return methodNotAllowed('GET, DELETE');
  }

  if (path === '/v1/learning/membership/redeem') {
    if (method !== 'POST') {
      return methodNotAllowed('POST');
    }
    return handleMembershipRedeem(request, store, runtime);
  }

  if (path === '/v1/learning/admin/codes') {
    if (method !== 'POST') {
      return methodNotAllowed('POST');
    }
    return handleAdminCreateCodes(request, env, store, runtime);
  }

  if (path === '/v1/learning/admin/grant') {
    if (method !== 'POST') {
      return methodNotAllowed('POST');
    }
    return handleAdminGrant(request, env, store, runtime);
  }

  if (path === '/v1/learning/sync') {
    if (method === 'GET') {
      return handleSyncGet(request, store, runtime);
    }
    if (method === 'PUT') {
      return handleSyncPut(request, store, runtime);
    }
    return methodNotAllowed('GET, PUT');
  }

  if (path === '/v1/learning/ai/transcribe') {
    if (method !== 'POST') {
      return methodNotAllowed('POST');
    }
    return handleTranscribe(request, env, store, runtime);
  }

  if (path === '/v1/learning/ai/word') {
    if (method !== 'POST') {
      return methodNotAllowed('POST');
    }
    return handleWord(request, env, store, runtime);
  }

  if (path === '/v1/learning/ai/pronunciation') {
    if (method !== 'POST') {
      return methodNotAllowed('POST');
    }
    return handlePronunciation(request, env, store, runtime);
  }

  if (path === '/v1/learning/integration/pair-code') {
    if (method !== 'POST') {
      return methodNotAllowed('POST');
    }
    return handlePairCode(request, store, runtime);
  }

  if (path === '/v1/learning/integration/status') {
    if (method !== 'GET') {
      return methodNotAllowed('GET');
    }
    return handlePairStatus(request, store, runtime);
  }

  if (path === '/v1/learning/integration/pair') {
    if (method !== 'POST') {
      return methodNotAllowed('POST');
    }
    return handlePair(request, env, store, runtime);
  }

  if (path === '/v1/learning/rewards/emit') {
    if (method !== 'POST') {
      return methodNotAllowed('POST');
    }
    return handleRewardEmit(request, env, store, runtime);
  }

  return errorResponse('not_found', 404);
}

/**
 * Entry point for `/v1/learning/*`. Unlike the Baidu routes, this module never
 * calls loadConfig: learning endpoints depend only on `DB` plus the optional
 * learning/AI/game variables. Missing Baidu configuration cannot affect them.
 */
export function handleLearningRequest(
  request: Request,
  env: Env,
  runtime: LearningRuntime,
): Promise<Response> {
  return routeLearningRequest(request, env, runtime);
}
