import { base64UrlDecode, base64UrlEncode } from './encoding';

export type TokenKind = 'access' | 'refresh';

export interface TokenEncryptionContext {
  sessionId: string;
  kind: TokenKind;
}

export type RandomBytes = (length: number) => Uint8Array;

export const TOKEN_CIPHER_VERSION = 'v1';

const AES_KEY_BYTES = 32;
const AES_GCM_IV_BYTES = 12;
const AES_GCM_TAG_BITS = 128;
const AES_GCM_TAG_BYTES = 16;

const UTF8_ENCODER = new TextEncoder();
const UTF8_DECODER = new TextDecoder('utf-8', {
  fatal: true,
  ignoreBOM: false,
});

/**
 * Generic crypto failure. Messages deliberately contain no plaintext, token,
 * key, or upstream details so they are safe to surface as an internal error.
 */
export class TokenCryptoError extends Error {
  constructor(message: string) {
    super(message);
    this.name = 'TokenCryptoError';
  }
}

export function defaultRandomBytes(length: number): Uint8Array {
  const bytes = new Uint8Array(length);
  crypto.getRandomValues(bytes);
  return bytes;
}

/**
 * Returns the unprefixed base64url SHA-256 digest of a UTF-8 string.
 */
export async function sha256Base64Url(value: string): Promise<string> {
  const digest = await crypto.subtle.digest(
    'SHA-256',
    UTF8_ENCODER.encode(value),
  );
  return base64UrlEncode(new Uint8Array(digest));
}

/**
 * Compares two strings without early exit. Both values are fixed-length
 * base64url hashes in normal use, so the length check itself is not secret.
 */
export function constantTimeEqual(left: string, right: string): boolean {
  const length = Math.max(left.length, right.length);
  let difference = left.length ^ right.length;

  for (let index = 0; index < length; index += 1) {
    const leftCode = index < left.length ? left.charCodeAt(index) : 0;
    const rightCode = index < right.length ? right.charCodeAt(index) : 0;
    difference |= leftCode ^ rightCode;
  }

  return difference === 0;
}

/**
 * A 43-character, unpadded base64url SHA-256 digest must decode to exactly
 * 32 bytes and use canonical trailing bits.
 */
export function isValidSecretHash(value: unknown): value is string {
  if (typeof value !== 'string' || value.length !== 43) {
    return false;
  }
  const decoded = base64UrlDecode(value);
  return decoded !== null && decoded.byteLength === 32;
}

function additionalData(context: TokenEncryptionContext): Uint8Array {
  // Binding ciphertext to the session and field prevents an attacker with DB
  // write access from moving a token blob between rows or fields.
  return UTF8_ENCODER.encode(
    `meow-listen:baidu-token:${TOKEN_CIPHER_VERSION}:${context.kind}:${context.sessionId}`,
  );
}

async function importAesKey(
  key: Uint8Array,
  usage: 'encrypt' | 'decrypt',
): Promise<CryptoKey> {
  if (key.byteLength !== AES_KEY_BYTES) {
    throw new TokenCryptoError('Invalid encryption key');
  }

  try {
    return await crypto.subtle.importKey(
      'raw',
      key,
      { name: 'AES-GCM' },
      false,
      [usage],
    );
  } catch {
    throw new TokenCryptoError('Invalid encryption key');
  }
}

/**
 * Encrypts a token into `v1.<base64url(iv)>.<base64url(ciphertext||tag)>`.
 * A fresh random 12-byte IV is generated for every call.
 */
export async function encryptToken(
  plaintext: string,
  key: Uint8Array,
  context: TokenEncryptionContext,
  randomBytes: RandomBytes = defaultRandomBytes,
): Promise<string> {
  const iv = randomBytes(AES_GCM_IV_BYTES);
  if (iv.byteLength !== AES_GCM_IV_BYTES) {
    throw new TokenCryptoError('Invalid IV');
  }

  const cryptoKey = await importAesKey(key, 'encrypt');

  try {
    const ciphertext = await crypto.subtle.encrypt(
      {
        name: 'AES-GCM',
        iv,
        additionalData: additionalData(context),
        tagLength: AES_GCM_TAG_BITS,
      },
      cryptoKey,
      UTF8_ENCODER.encode(plaintext),
    );

    return `${TOKEN_CIPHER_VERSION}.${base64UrlEncode(iv)}.${base64UrlEncode(
      new Uint8Array(ciphertext),
    )}`;
  } catch {
    throw new TokenCryptoError('Token encryption failed');
  }
}

/**
 * Decrypts a value produced by encryptToken. Throws TokenCryptoError for a
 * wrong key, wrong context, malformed payload, or failed authentication tag.
 */
export async function decryptToken(
  encrypted: string,
  key: Uint8Array,
  context: TokenEncryptionContext,
): Promise<string> {
  const parts = encrypted.split('.');
  if (parts.length !== 3 || parts[0] !== TOKEN_CIPHER_VERSION) {
    throw new TokenCryptoError('Unsupported token ciphertext');
  }

  const iv = base64UrlDecode(parts[1]!);
  const ciphertext = base64UrlDecode(parts[2]!);
  if (
    iv === null ||
    iv.byteLength !== AES_GCM_IV_BYTES ||
    ciphertext === null ||
    ciphertext.byteLength < AES_GCM_TAG_BYTES
  ) {
    throw new TokenCryptoError('Malformed token ciphertext');
  }

  const cryptoKey = await importAesKey(key, 'decrypt');

  try {
    const plaintext = await crypto.subtle.decrypt(
      {
        name: 'AES-GCM',
        iv,
        additionalData: additionalData(context),
        tagLength: AES_GCM_TAG_BITS,
      },
      cryptoKey,
      ciphertext,
    );
    return UTF8_DECODER.decode(plaintext);
  } catch {
    throw new TokenCryptoError('Token decryption failed');
  }
}
