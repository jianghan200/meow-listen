/**
 * Worker bindings and environment.
 *
 * Values are typed as optional so a misconfigured deployment fails closed at
 * request time with a generic 503 instead of continuing with partial config.
 */
export interface Env {
  DB?: D1Database;

  BAIDU_CLIENT_ID?: string;
  BAIDU_CLIENT_SECRET?: string;
  BAIDU_REDIRECT_URI?: string;
  PUBLIC_BASE_URL?: string;
  APP_RESULT_DEEPLINK?: string;
  TOKEN_ENCRYPTION_KEY?: string;
}
