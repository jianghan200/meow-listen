/**
 * Worker bindings and environment.
 *
 * Values are typed as optional so a misconfigured deployment fails closed at
 * request time with a generic 503 instead of continuing with partial config.
 * Baidu OAuth variables and learning/AI/game variables are independent: the
 * learning routes only require `DB`.
 */
export interface Env {
  DB?: D1Database;

  // Baidu Netdisk token broker.
  BAIDU_CLIENT_ID?: string;
  BAIDU_CLIENT_SECRET?: string;
  BAIDU_REDIRECT_URI?: string;
  PUBLIC_BASE_URL?: string;
  APP_RESULT_DEEPLINK?: string;
  TOKEN_ENCRYPTION_KEY?: string;

  // Learning accounts / administration.
  ADMIN_API_KEY?: string;

  // OpenAI-compatible AI providers.
  ASR_API_BASE_URL?: string;
  ASR_API_KEY?: string;
  ASR_MODEL?: string;
  LLM_API_BASE_URL?: string;
  LLM_API_KEY?: string;
  LLM_MODEL?: string;

  // Azure Speech pronunciation assessment.
  AZURE_SPEECH_KEY?: string;
  AZURE_SPEECH_REGION?: string;

  // Optional game-platform integration.
  GAME_PLATFORM_SERVICE_KEY?: string;
  GAME_PLATFORM_WEBHOOK_URL?: string;
  GAME_PLATFORM_WEBHOOK_SECRET?: string;
}
