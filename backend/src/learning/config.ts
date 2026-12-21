import { ConfigError } from '../config';
import type { Env } from '../env';

const MAX_SECRET_LENGTH = 4096;
const MAX_URL_LENGTH = 2048;
const MAX_MODEL_LENGTH = 256;
const MAX_REGION_LENGTH = 64;

export interface AsrConfig {
  /** Normalized without a trailing slash. */
  baseUrl: string;
  apiKey: string;
  model: string;
}

export interface LlmConfig {
  /** Normalized without a trailing slash. */
  baseUrl: string;
  apiKey: string;
  model: string;
}

export interface AzureSpeechConfig {
  apiKey: string;
  region: string;
}

export interface GameWebhookConfig {
  url: string;
  secret: string;
}

function isUsableSecret(value: unknown): value is string {
  return (
    typeof value === 'string' &&
    value.length > 0 &&
    value.length <= MAX_SECRET_LENGTH &&
    value.trim().length > 0 &&
    !/\p{Cc}/u.test(value)
  );
}

function readSecret(value: unknown): string | null {
  return isUsableSecret(value) ? value : null;
}

/**
 * Validates an OpenAI-compatible base URL. It may include a path such as
 * `/v1`, but credentials, queries, fragments, and whitespace are rejected so
 * requests are built only from known, safe components.
 */
function readBaseUrl(value: unknown): string | null {
  if (
    typeof value !== 'string' ||
    value.length === 0 ||
    value.length > MAX_URL_LENGTH ||
    value.trim() !== value ||
    /[\s\p{Cc}]/u.test(value)
  ) {
    return null;
  }

  let url: URL;
  try {
    url = new URL(value);
  } catch {
    return null;
  }

  if (
    (url.protocol !== 'https:' && url.protocol !== 'http:') ||
    url.hostname.length === 0 ||
    url.username.length > 0 ||
    url.password.length > 0 ||
    url.search.length > 0 ||
    url.hash.length > 0
  ) {
    return null;
  }

  return value.replace(/\/+$/, '');
}

function readModel(value: unknown): string | null {
  if (
    typeof value !== 'string' ||
    value.length === 0 ||
    value.length > MAX_MODEL_LENGTH ||
    value.trim() !== value ||
    /[\s\p{Cc}]/u.test(value)
  ) {
    return null;
  }
  return value;
}

function readRegion(value: unknown): string | null {
  if (
    typeof value !== 'string' ||
    value.length === 0 ||
    value.length > MAX_REGION_LENGTH ||
    !/^[A-Za-z0-9-]+$/.test(value)
  ) {
    return null;
  }
  return value;
}

/**
 * Admin routes require an explicitly configured key. Missing or malformed
 * configuration throws ConfigError, which the app maps to 503
 * `server_misconfigured`. The error names the variable but never its value.
 */
export function requireAdminKey(env: Env): string {
  const value = readSecret(env.ADMIN_API_KEY);
  if (value === null) {
    throw new ConfigError(['ADMIN_API_KEY']);
  }
  return value;
}

export function requireServiceKey(env: Env): string {
  const value = readSecret(env.GAME_PLATFORM_SERVICE_KEY);
  if (value === null) {
    throw new ConfigError(['GAME_PLATFORM_SERVICE_KEY']);
  }
  return value;
}

/**
 * Provider configuration is optional. A missing or malformed provider returns
 * null so the AI route answers 503 `ai_not_configured` instead of attempting a
 * request with partial credentials.
 */
export function loadAsrConfig(env: Env): AsrConfig | null {
  const baseUrl = readBaseUrl(env.ASR_API_BASE_URL);
  const apiKey = readSecret(env.ASR_API_KEY);
  const model = readModel(env.ASR_MODEL);
  if (baseUrl === null || apiKey === null || model === null) {
    return null;
  }
  return { baseUrl, apiKey, model };
}

export function loadLlmConfig(env: Env): LlmConfig | null {
  const baseUrl = readBaseUrl(env.LLM_API_BASE_URL);
  const apiKey = readSecret(env.LLM_API_KEY);
  const model = readModel(env.LLM_MODEL);
  if (baseUrl === null || apiKey === null || model === null) {
    return null;
  }
  return { baseUrl, apiKey, model };
}

export function loadAzureSpeechConfig(env: Env): AzureSpeechConfig | null {
  const apiKey = readSecret(env.AZURE_SPEECH_KEY);
  const region = readRegion(env.AZURE_SPEECH_REGION);
  if (apiKey === null || region === null) {
    return null;
  }
  return { apiKey, region };
}

/**
 * Rewards are dispatched only when both the webhook URL and HMAC secret are
 * configured and valid. A partial or invalid configuration is treated as "not
 * configured" rather than sending an unsigned or redirected webhook.
 */
export function loadGameWebhookConfig(env: Env): GameWebhookConfig | null {
  const secret = readSecret(env.GAME_PLATFORM_WEBHOOK_SECRET);
  if (secret === null) {
    return null;
  }

  const rawUrl = env.GAME_PLATFORM_WEBHOOK_URL;
  if (
    typeof rawUrl !== 'string' ||
    rawUrl.length === 0 ||
    rawUrl.length > MAX_URL_LENGTH ||
    rawUrl.trim() !== rawUrl ||
    /[\s\p{Cc}]/u.test(rawUrl)
  ) {
    return null;
  }

  let url: URL;
  try {
    url = new URL(rawUrl);
  } catch {
    return null;
  }
  if (
    (url.protocol !== 'https:' && url.protocol !== 'http:') ||
    url.hostname.length === 0 ||
    url.username.length > 0 ||
    url.password.length > 0 ||
    url.hash.length > 0
  ) {
    return null;
  }

  return { url: rawUrl, secret };
}
