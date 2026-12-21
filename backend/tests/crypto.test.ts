import { describe, expect, it } from 'vitest';
import {
  TokenCryptoError,
  constantTimeEqual,
  decryptToken,
  encryptToken,
  isValidSecretHash,
  sha256Base64Url,
} from '../src/crypto';
import type { TokenEncryptionContext } from '../src/crypto';
import { base64UrlDecode, base64UrlEncode } from '../src/encoding';

const KEY = Uint8Array.from({ length: 32 }, (_unused, index) => index + 1);
const OTHER_KEY = Uint8Array.from(
  { length: 32 },
  (_unused, index) => 255 - index,
);
const CONTEXT: TokenEncryptionContext = {
  sessionId: 'session-abc123',
  kind: 'access',
};
const PLAINTEXT = 'baidu-access-token-this-must-not-leak';

describe('base64url helpers', () => {
  it('encodes and decodes unpadded base64url', async () => {
    expect(base64UrlEncode(new TextEncoder().encode('hello'))).toBe(
      'aGVsbG8',
    );
    expect(
      new TextDecoder().decode(
        base64UrlDecode('aGVsbG8') ?? new Uint8Array(),
      ),
    ).toBe('hello');
  });

  it('uses canonical unpadded output for every byte length', () => {
    for (let length = 0; length <= 34; length += 1) {
      const bytes = Uint8Array.from(
        { length },
        (_unused, index) => (index * 37 + length) & 0xff,
      );
      const encoded = base64UrlEncode(bytes);
      const decoded = base64UrlDecode(encoded);
      expect(decoded).not.toBeNull();
      expect(Array.from(decoded ?? [])).toEqual(Array.from(bytes));
    }
  });

  it('rejects padding, invalid characters, and impossible lengths', () => {
    expect(base64UrlDecode('aGVsbG8=')).toBeNull();
    expect(base64UrlDecode('aGVsbG8+')).toBeNull();
    expect(base64UrlDecode('aGVsbG8/')).toBeNull();
    expect(base64UrlDecode('A')).toBeNull();
    expect(base64UrlDecode('AAAAA')).toBeNull();
  });
});

describe('session secret hashing', () => {
  it('matches the known SHA-256("abc") vector in base64url', async () => {
    await expect(sha256Base64Url('abc')).resolves.toBe(
      'ungWv48Bz-pBQUDeXa4iI7ADYaOWF3qctBD_YfIAFa0',
    );
  });

  it('accepts only canonical 43-character SHA-256 hashes', async () => {
    const hash = await sha256Base64Url('a-long-random-device-secret');

    expect(hash).toHaveLength(43);
    expect(isValidSecretHash(hash)).toBe(true);
    expect(base64UrlDecode(hash)).toHaveLength(32);

    expect(isValidSecretHash('A'.repeat(43))).toBe(true);
    expect(isValidSecretHash(`${'A'.repeat(42)}B`)).toBe(false);
    expect(isValidSecretHash(`${'A'.repeat(42)}E`)).toBe(true);
    expect(isValidSecretHash('A'.repeat(42))).toBe(false);
    expect(isValidSecretHash('A'.repeat(44))).toBe(false);
    expect(isValidSecretHash(`${hash}=`)).toBe(false);
    expect(isValidSecretHash('not-a-hash')).toBe(false);
    expect(isValidSecretHash(null)).toBe(false);
    expect(isValidSecretHash(123)).toBe(false);
  });

  it('compares strings without early exit and detects any difference', () => {
    expect(constantTimeEqual('same-value', 'same-value')).toBe(true);
    expect(constantTimeEqual('same-value', 'same-valuE')).toBe(false);
    expect(constantTimeEqual('short', 'short-but-longer')).toBe(false);
    expect(constantTimeEqual('', '')).toBe(true);
  });
});

describe('AES-256-GCM token encryption', () => {
  it('round-trips plaintext and uses a versioned iv.ciphertext format', async () => {
    const encrypted = await encryptToken(PLAINTEXT, KEY, CONTEXT);
    const parts = encrypted.split('.');

    expect(parts).toHaveLength(3);
    expect(parts[0]).toBe('v1');
    expect(base64UrlDecode(parts[1]!)).toHaveLength(12);
    expect((base64UrlDecode(parts[2]!) ?? new Uint8Array()).length).toBeGreaterThanOrEqual(16);
    await expect(decryptToken(encrypted, KEY, CONTEXT)).resolves.toBe(
      PLAINTEXT,
    );
  });

  it('uses a fresh random IV for each encryption', async () => {
    const first = await encryptToken(PLAINTEXT, KEY, CONTEXT);
    const second = await encryptToken(PLAINTEXT, KEY, CONTEXT);
    const firstIv = first.split('.')[1];
    const secondIv = second.split('.')[1];

    expect(firstIv).toHaveLength(16);
    expect(secondIv).toHaveLength(16);
    expect(firstIv).not.toBe(secondIv);
    expect(first).not.toBe(second);
  });

  it('uses an injected IV source and never includes plaintext in ciphertext', async () => {
    const encrypted = await encryptToken(
      PLAINTEXT,
      KEY,
      CONTEXT,
      (length) => new Uint8Array(length).fill(7),
    );

    expect(encrypted.split('.')[1]).toBe(
      base64UrlEncode(new Uint8Array(12).fill(7)),
    );
    expect(encrypted).not.toContain(PLAINTEXT);
    expect(encrypted).not.toContain('baidu-access-token');
  });

  it('rejects a wrong key, wrong session, and wrong token field', async () => {
    const encrypted = await encryptToken(PLAINTEXT, KEY, CONTEXT);

    await expect(
      decryptToken(encrypted, OTHER_KEY, CONTEXT),
    ).rejects.toBeInstanceOf(TokenCryptoError);
    await expect(
      decryptToken(encrypted, KEY, {
        sessionId: 'another-session',
        kind: 'access',
      }),
    ).rejects.toBeInstanceOf(TokenCryptoError);
    await expect(
      decryptToken(encrypted, KEY, {
        sessionId: CONTEXT.sessionId,
        kind: 'refresh',
      }),
    ).rejects.toBeInstanceOf(TokenCryptoError);
  });

  it('rejects tampered ciphertext and unsupported versions', async () => {
    const encrypted = await encryptToken(PLAINTEXT, KEY, CONTEXT);
    const parts = encrypted.split('.');
    const ciphertext = parts[2]!;
    const tamperedCiphertext = `${
      ciphertext.startsWith('A') ? 'B' : 'A'
    }${ciphertext.slice(1)}`;
    const tampered = `${parts[0]}.${parts[1]}.${tamperedCiphertext}`;

    await expect(
      decryptToken(tampered, KEY, CONTEXT),
    ).rejects.toBeInstanceOf(TokenCryptoError);
    await expect(
      decryptToken(`v2.${parts[1]}.${parts[2]}`, KEY, CONTEXT),
    ).rejects.toBeInstanceOf(TokenCryptoError);
    await expect(
      decryptToken('not-a-ciphertext', KEY, CONTEXT),
    ).rejects.toBeInstanceOf(TokenCryptoError);
  });

  it('fails closed for an invalid key length', async () => {
    await expect(
      encryptToken(PLAINTEXT, new Uint8Array(31), CONTEXT),
    ).rejects.toBeInstanceOf(TokenCryptoError);
    await expect(
      decryptToken('v1.AAAAAAAAAAAAAAAA.AAAAAAAAAAAAAAAAAAAAAA', new Uint8Array(0), CONTEXT),
    ).rejects.toBeInstanceOf(TokenCryptoError);
  });
});
