import type { Env } from './env';

const MAX_CLIENT_ID_LENGTH = 256;
const MAX_CLIENT_SECRET_LENGTH = 2048;
const MAX_URL_LENGTH = 2048;

export interface AppConfig {
  clientId: string;
  clientSecret: string;
  /** Kept exactly as configured; Baidu requires the registered value verbatim. */
  redirectUri: string;
  /** Normalized without a trailing slash. */
  publicBaseUrl: string;
  appResultDeeplink: string;
  encryptionKey: Uint8Array;
}

/**
 * Configuration failure. `issues` contains only variable names, never values,
 * so the error can safely be logged or reported by an operator.
 */
export class ConfigError extends Error {
  readonly issues: readonly string[];

  constructor(issues: readonly string[]) {
    super(`Invalid server configuration: ${issues.join(', ')}`);
    this.name = 'ConfigError';
    this.issues = issues;
  }
}

function readPlainString(
  value: string | undefined,
  name: string,
  maxLength: number,
  issues: string[],
  options: { allowWhitespace?: boolean } = {},
): string | null {
  if (
    typeof value !== 'string' ||
    value.length === 0 ||
    value.length > maxLength ||
    value.trim().length === 0 ||
    // Control characters are never part of these values and would make URLs
    // or headers ambiguous.
    /\p{Cc}/u.test(value) ||
    (options.allowWhitespace !== true && /\s/u.test(value))
  ) {
    issues.push(name);
    return null;
  }
  return value;
}

function parseUrl(value: string): URL | null {
  if (value.trim() !== value || /[\s\p{Cc}]/u.test(value)) {
    return null;
  }
  try {
    return new URL(value);
  } catch {
    return null;
  }
}

function readPublicBaseUrl(
  value: string | undefined,
  issues: string[],
): string | null {
  if (
    typeof value !== 'string' ||
    value.length === 0 ||
    value.length > MAX_URL_LENGTH
  ) {
    issues.push('PUBLIC_BASE_URL');
    return null;
  }

  const url = parseUrl(value);
  if (
    url === null ||
    (url.protocol !== 'https:' && url.protocol !== 'http:') ||
    url.hostname.length === 0 ||
    url.username.length > 0 ||
    url.password.length > 0 ||
    url.search.length > 0 ||
    url.hash.length > 0
  ) {
    issues.push('PUBLIC_BASE_URL');
    return null;
  }

  // The authorizeUrl response appends a path, so avoid a double slash.
  return value.replace(/\/+$/, '');
}

function readRedirectUri(
  value: string | undefined,
  issues: string[],
): string | null {
  if (
    typeof value !== 'string' ||
    value.length === 0 ||
    value.length > MAX_URL_LENGTH
  ) {
    issues.push('BAIDU_REDIRECT_URI');
    return null;
  }

  const url = parseUrl(value);
  if (
    url === null ||
    (url.protocol !== 'https:' && url.protocol !== 'http:') ||
    url.hostname.length === 0 ||
    url.username.length > 0 ||
    url.password.length > 0 ||
    url.hash.length > 0
  ) {
    issues.push('BAIDU_REDIRECT_URI');
    return null;
  }

  // Do not normalize this value: it must match the URI registered with Baidu
  // character-for-character, including any trailing slash or query string.
  return value;
}

function readAppResultDeeplink(
  value: string | undefined,
  issues: string[],
): string | null {
  if (
    typeof value !== 'string' ||
    value.length === 0 ||
    value.length > MAX_URL_LENGTH
  ) {
    issues.push('APP_RESULT_DEEPLINK');
    return null;
  }

  const url = parseUrl(value);
  if (url === null || /\p{Cc}/u.test(value)) {
    issues.push('APP_RESULT_DEEPLINK');
    return null;
  }

  // Only server config supplies this value. Still reject schemes that would
  // turn a redirect into script execution or local file access if the config
  // is ever mistakenly populated from an untrusted source.
  if (
    url.protocol === 'javascript:' ||
    url.protocol === 'data:' ||
    url.protocol === 'file:' ||
    url.protocol === 'blob:'
  ) {
    issues.push('APP_RESULT_DEEPLINK');
    return null;
  }

  return value;
}

function readEncryptionKey(
  value: string | undefined,
  issues: string[],
): Uint8Array | null {
  if (
    typeof value !== 'string' ||
    // 32 bytes in standard padded base64 is 43 characters plus "=". Permit
    // the unpadded form as well, but no whitespace or whitespace-like data.
    !/^[A-Za-z0-9+/]{43}=?$/.test(value)
  ) {
    issues.push('TOKEN_ENCRYPTION_KEY');
    return null;
  }

  try {
    const padded = value.length === 43 ? `${value}=` : value;
    const binary = atob(padded);
    if (binary.length !== 32) {
      issues.push('TOKEN_ENCRYPTION_KEY');
      return null;
    }

    const key = new Uint8Array(binary.length);
    for (let index = 0; index < binary.length; index += 1) {
      key[index] = binary.charCodeAt(index);
    }
    return key;
  } catch {
    issues.push('TOKEN_ENCRYPTION_KEY');
    return null;
  }
}

/**
 * Parses and validates all required configuration. Throws ConfigError naming
 * any missing or malformed variables. No value is ever included in the error.
 */
export function loadConfig(env: Env): AppConfig {
  const issues: string[] = [];

  const clientId = readPlainString(
    env.BAIDU_CLIENT_ID,
    'BAIDU_CLIENT_ID',
    MAX_CLIENT_ID_LENGTH,
    issues,
  );
  const clientSecret = readPlainString(
    env.BAIDU_CLIENT_SECRET,
    'BAIDU_CLIENT_SECRET',
    MAX_CLIENT_SECRET_LENGTH,
    issues,
    { allowWhitespace: true },
  );
  const redirectUri = readRedirectUri(env.BAIDU_REDIRECT_URI, issues);
  const publicBaseUrl = readPublicBaseUrl(env.PUBLIC_BASE_URL, issues);
  const appResultDeeplink = readAppResultDeeplink(
    env.APP_RESULT_DEEPLINK,
    issues,
  );
  const encryptionKey = readEncryptionKey(env.TOKEN_ENCRYPTION_KEY, issues);

  if (
    clientId === null ||
    clientSecret === null ||
    redirectUri === null ||
    publicBaseUrl === null ||
    appResultDeeplink === null ||
    encryptionKey === null
  ) {
    throw new ConfigError(issues);
  }

  return {
    clientId,
    clientSecret,
    redirectUri,
    publicBaseUrl,
    appResultDeeplink,
    encryptionKey,
  };
}
