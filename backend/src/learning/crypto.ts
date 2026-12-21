import {
  constantTimeEqual,
  sha256Base64Url,
} from '../crypto';
import type { RandomBytes } from '../crypto';
import { base64UrlDecode, base64UrlEncode } from '../encoding';

export const MIN_PASSWORD_LENGTH = 8;
export const MAX_PASSWORD_LENGTH = 256;

export const PASSWORD_HASH_ITERATIONS = 210_000;
const MAX_PASSWORD_HASH_ITERATIONS = 1_000_000;
const PASSWORD_SALT_BYTES = 16;
const PASSWORD_KEY_BYTES = 32;
const PASSWORD_HASH_PREFIX = 'pbkdf2_sha256';

export const SESSION_TTL_MS = 30 * 24 * 60 * 60 * 1000;

/** 32 unambiguous characters: no I, O, 0, or 1. */
export const CODE_ALPHABET = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
export const MEMBERSHIP_CODE_LENGTH = 12;
export const PAIR_CODE_LENGTH = 8;

const UTF8_ENCODER = new TextEncoder();

/**
 * A valid hash used only to make an unknown-email login spend roughly the same
 * PBKDF2 work as a known-email login. The comparison result is discarded.
 */
export const DUMMY_PASSWORD_HASH = `${PASSWORD_HASH_PREFIX}$${PASSWORD_HASH_ITERATIONS}$${base64UrlEncode(
  new Uint8Array(PASSWORD_SALT_BYTES),
)}$${base64UrlEncode(new Uint8Array(PASSWORD_KEY_BYTES))}`;

async function derivePasswordKey(
  password: string,
  salt: Uint8Array,
  iterations: number,
): Promise<Uint8Array> {
  const keyMaterial = await crypto.subtle.importKey(
    'raw',
    UTF8_ENCODER.encode(password),
    'PBKDF2',
    false,
    ['deriveBits'],
  );
  const bits = await crypto.subtle.deriveBits(
    {
      name: 'PBKDF2',
      hash: 'SHA-256',
      salt,
      iterations,
    },
    keyMaterial,
    PASSWORD_KEY_BYTES * 8,
  );
  return new Uint8Array(bits);
}

/**
 * Hashes a password with PBKDF2-HMAC-SHA256. The stored format is
 * `pbkdf2_sha256$<iterations>$<base64url salt>$<base64url key>`.
 */
export async function hashPassword(
  password: string,
  randomBytes: RandomBytes,
): Promise<string> {
  const salt = randomBytes(PASSWORD_SALT_BYTES);
  if (salt.byteLength !== PASSWORD_SALT_BYTES) {
    throw new Error('Invalid random source');
  }
  const key = await derivePasswordKey(
    password,
    salt,
    PASSWORD_HASH_ITERATIONS,
  );
  return `${PASSWORD_HASH_PREFIX}$${PASSWORD_HASH_ITERATIONS}$${base64UrlEncode(
    salt,
  )}$${base64UrlEncode(key)}`;
}

/**
 * Verifies a password against a stored hash in constant time. Malformed or
 * unexpectedly weak hashes fail closed.
 */
export async function verifyPassword(
  password: string,
  storedHash: string,
): Promise<boolean> {
  const parts = storedHash.split('$');
  if (parts.length !== 4 || parts[0] !== PASSWORD_HASH_PREFIX) {
    return false;
  }

  const iterations = Number(parts[1]);
  if (
    !Number.isInteger(iterations) ||
    iterations < PASSWORD_HASH_ITERATIONS ||
    iterations > MAX_PASSWORD_HASH_ITERATIONS
  ) {
    return false;
  }

  const salt = base64UrlDecode(parts[2]!);
  const expected = base64UrlDecode(parts[3]!);
  if (
    salt === null ||
    salt.byteLength !== PASSWORD_SALT_BYTES ||
    expected === null ||
    expected.byteLength !== PASSWORD_KEY_BYTES
  ) {
    return false;
  }

  const actual = await derivePasswordKey(password, salt, iterations);
  return constantTimeEqual(base64UrlEncode(actual), parts[3]!);
}

/** Generates a 32-byte base64url session token (43 characters). */
export function generateSessionToken(randomBytes: RandomBytes): string {
  const bytes = randomBytes(32);
  if (bytes.byteLength !== 32) {
    throw new Error('Invalid random source');
  }
  return base64UrlEncode(bytes);
}

/** Session tokens and code values are stored only as SHA-256 base64url. */
export function hashOpaqueValue(value: string): Promise<string> {
  return sha256Base64Url(value);
}

/**
 * Generates a code from an unambiguous alphabet using rejection sampling to
 * avoid modulo bias. `randomBytes` is injectable for tests.
 */
export function generateCode(
  randomBytes: RandomBytes,
  length: number,
  alphabet: string = CODE_ALPHABET,
): string {
  if (alphabet.length === 0 || alphabet.length > 256) {
    throw new Error('Invalid code alphabet');
  }
  const limit = 256 - (256 % alphabet.length);
  let code = '';
  let attempts = 0;
  const maxAttempts = length * 100;

  while (code.length < length) {
    attempts += 1;
    if (attempts > maxAttempts) {
      throw new Error('Unable to generate code');
    }
    const byte = randomBytes(1)[0]!;
    if (byte < limit) {
      code += alphabet.charAt(byte % alphabet.length);
    }
  }
  return code;
}

/**
 * Accepts parent-friendly input: trims, uppercases, and ignores spaces and
 * hyphens. A valid membership code is exactly 12 alphanumeric characters.
 */
export function normalizeMembershipCode(input: string): string | null {
  const normalized = input
    .trim()
    .toUpperCase()
    .replace(/[\s-]+/g, '');
  return /^[A-Z0-9]{12}$/.test(normalized) ? normalized : null;
}

export function formatMembershipCode(code: string): string {
  return `${code.slice(0, 4)}-${code.slice(4, 8)}-${code.slice(8, 12)}`;
}

/** Accepts a trimmed, uppercased 8-character pair code. */
export function normalizePairCode(input: string): string | null {
  const normalized = input
    .trim()
    .toUpperCase()
    .replace(/[\s-]+/g, '');
  return /^[A-Z0-9]{8}$/.test(normalized) ? normalized : null;
}

function bytesToHex(bytes: Uint8Array): string {
  let hex = '';
  for (const byte of bytes) {
    hex += byte.toString(16).padStart(2, '0');
  }
  return hex;
}

/** HMAC-SHA256 over the UTF-8 message, returned as lowercase hex. */
export async function hmacSha256Hex(
  secret: string,
  message: string,
): Promise<string> {
  const key = await crypto.subtle.importKey(
    'raw',
    UTF8_ENCODER.encode(secret),
    { name: 'HMAC', hash: 'SHA-256' },
    false,
    ['sign'],
  );
  const signature = await crypto.subtle.sign(
    'HMAC',
    key,
    UTF8_ENCODER.encode(message),
  );
  return bytesToHex(new Uint8Array(signature));
}

/** Standard (padded) base64 of UTF-8 text, used for the Azure header. */
export function base64EncodeUtf8(value: string): string {
  const bytes = UTF8_ENCODER.encode(value);
  let binary = '';
  for (const byte of bytes) {
    binary += String.fromCharCode(byte);
  }
  return btoa(binary);
}
