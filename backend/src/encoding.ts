const BASE64URL_ALPHABET =
  'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_';

// Int16Array keeps lookups allocation-free and handles ASCII indexes only.
const BASE64URL_DECODE_TABLE = (() => {
  const table = new Int16Array(128).fill(-1);
  for (let index = 0; index < BASE64URL_ALPHABET.length; index += 1) {
    table[BASE64URL_ALPHABET.charCodeAt(index)] = index;
  }
  return table;
})();

/**
 * Encodes bytes as unpadded base64url (RFC 4648 section 5).
 */
export function base64UrlEncode(bytes: Uint8Array): string {
  let encoded = '';

  for (let index = 0; index < bytes.length; index += 3) {
    const first = bytes[index]!;
    const second = bytes[index + 1];
    const third = bytes[index + 2];

    encoded += BASE64URL_ALPHABET.charAt(first >> 2);
    encoded += BASE64URL_ALPHABET.charAt(
      ((first & 0x03) << 4) | ((second ?? 0) >> 4),
    );

    if (second !== undefined) {
      encoded += BASE64URL_ALPHABET.charAt(
        ((second & 0x0f) << 2) | ((third ?? 0) >> 6),
      );
    }

    if (third !== undefined) {
      encoded += BASE64URL_ALPHABET.charAt(third & 0x3f);
    }
  }

  return encoded;
}

/**
 * Decodes unpadded base64url. Returns null for invalid input, including
 * non-canonical encodings whose unused trailing bits are not zero.
 */
export function base64UrlDecode(input: string): Uint8Array | null {
  if (input.length % 4 === 1) {
    return null;
  }

  const output = new Uint8Array(Math.floor((input.length * 6) / 8));
  let accumulator = 0;
  let bits = 0;
  let outputIndex = 0;

  for (let index = 0; index < input.length; index += 1) {
    const code = input.charCodeAt(index);
    const value = code < 128 ? BASE64URL_DECODE_TABLE[code]! : -1;
    if (value < 0) {
      return null;
    }

    accumulator = (accumulator << 6) | value;
    bits += 6;

    if (bits >= 8) {
      bits -= 8;
      output[outputIndex] = (accumulator >> bits) & 0xff;
      outputIndex += 1;
    }
  }

  // Reject alternate encodings that decode to the same bytes but carry
  // non-zero unused bits in the final character.
  if (base64UrlEncode(output) !== input) {
    return null;
  }

  return output;
}
