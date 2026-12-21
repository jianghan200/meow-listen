export type MultipartReadResult =
  | { ok: true; form: FormData }
  | {
      ok: false;
      status: 400 | 413;
      error: 'invalid_request' | 'payload_too_large';
    };

type BytesReadResult =
  | { ok: true; bytes: Uint8Array }
  | { ok: false; tooLarge: true };

async function readBytesLimited(
  body: ReadableStream<Uint8Array> | null,
  contentLength: string | null,
  maxBytes: number,
): Promise<BytesReadResult> {
  if (contentLength !== null) {
    const declaredLength = Number(contentLength);
    if (Number.isFinite(declaredLength) && declaredLength > maxBytes) {
      return { ok: false, tooLarge: true };
    }
  }

  if (body === null) {
    return { ok: true, bytes: new Uint8Array(0) };
  }

  const reader = body.getReader();
  const chunks: Uint8Array[] = [];
  let totalBytes = 0;

  try {
    for (;;) {
      const { done, value } = await reader.read();
      if (done) {
        break;
      }
      if (value.byteLength === 0) {
        continue;
      }
      totalBytes += value.byteLength;
      if (totalBytes > maxBytes) {
        try {
          await reader.cancel();
        } catch {
          // The size violation is already known.
        }
        return { ok: false, tooLarge: true };
      }
      chunks.push(value);
    }
  } finally {
    try {
      reader.releaseLock();
    } catch {
      // A released lock needs no further action.
    }
  }

  const combined = new Uint8Array(totalBytes);
  let offset = 0;
  for (const chunk of chunks) {
    combined.set(chunk, offset);
    offset += chunk.byteLength;
  }
  return { ok: true, bytes: combined };
}

/**
 * Reads and parses a multipart/form-data body with a hard byte cap. The body
 * is counted as it streams, so a missing or dishonest Content-Length cannot
 * bypass the limit. Audio is never logged or persisted.
 */
export async function readMultipartForm(
  request: Request,
  maxBytes: number,
): Promise<MultipartReadResult> {
  const contentLength = request.headers.get('content-length');
  if (contentLength !== null) {
    const declaredLength = Number(contentLength);
    if (Number.isFinite(declaredLength) && declaredLength > maxBytes) {
      return { ok: false, status: 413, error: 'payload_too_large' };
    }
  }

  const contentType = request.headers.get('content-type');
  if (
    contentType === null ||
    !/^multipart\/form-data(?:\s*;|$)/i.test(contentType)
  ) {
    return { ok: false, status: 400, error: 'invalid_request' };
  }

  const body = await readBytesLimited(
    request.body,
    contentLength,
    maxBytes,
  );
  if (!body.ok) {
    return { ok: false, status: 413, error: 'payload_too_large' };
  }
  if (body.bytes.byteLength === 0) {
    return { ok: false, status: 400, error: 'invalid_request' };
  }

  try {
    // Rebuild a Request so the platform's multipart parser handles the bytes
    // we have already bounded. The temporary origin is never contacted.
    const rebuilt = new Request('https://learning.invalid/upload', {
      method: 'POST',
      headers: { 'Content-Type': contentType },
      body: body.bytes,
    });
    const form = await rebuilt.formData();
    return { ok: true, form };
  } catch {
    return { ok: false, status: 400, error: 'invalid_request' };
  }
}
