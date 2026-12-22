export type JsonBodyReadResult =
  | { ok: true; value: unknown }
  | {
      ok: false;
      status: 400 | 413;
      error: 'invalid_request' | 'payload_too_large';
    };

type BodyTextReadResult =
  | { ok: true; text: string }
  | { ok: false; tooLarge: true };

export function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

function withNoStoreHeaders(
  initialHeaders?: HeadersInit,
): Headers {
  const headers = new Headers(initialHeaders);
  headers.set('Cache-Control', 'no-store');
  headers.set('X-Content-Type-Options', 'nosniff');
  return headers;
}

/**
 * Builds a JSON response. Every JSON response gets Cache-Control: no-store,
 * including errors, as required by the client contract. No CORS headers are
 * emitted because the Android client does not need them.
 */
export function jsonResponse(
  body: unknown,
  status = 200,
  extraHeaders?: HeadersInit,
): Response {
  const headers = withNoStoreHeaders(extraHeaders);
  headers.set('Content-Type', 'application/json; charset=utf-8');
  return new Response(JSON.stringify(body), { status, headers });
}

export function errorResponse(
  error: string,
  status: number,
  extraHeaders?: HeadersInit,
): Response {
  return jsonResponse({ error }, status, extraHeaders);
}

export function methodNotAllowed(allow: string): Response {
  return errorResponse('method_not_allowed', 405, { Allow: allow });
}

export function redirectResponse(location: string): Response {
  const headers = withNoStoreHeaders();
  headers.set('Location', location);
  // OAuth redirects can contain codes or state in the URL. Avoid forwarding
  // them to any subsequent navigation via Referer.
  headers.set('Referrer-Policy', 'no-referrer');
  return new Response(null, { status: 302, headers });
}

export function textResponse(
  body: string,
  status: number,
  extraHeaders?: HeadersInit,
): Response {
  const headers = withNoStoreHeaders(extraHeaders);
  headers.set('Content-Type', 'text/plain; charset=utf-8');
  return new Response(body, { status, headers });
}

export function noContentResponse(): Response {
  const headers = withNoStoreHeaders();
  return new Response(null, { status: 204, headers });
}

async function readBodyTextLimited(
  body: ReadableStream<Uint8Array> | null,
  contentLength: string | null,
  maxBytes: number,
): Promise<BodyTextReadResult> {
  if (contentLength !== null) {
    const declaredLength = Number(contentLength);
    if (Number.isFinite(declaredLength) && declaredLength > maxBytes) {
      return { ok: false, tooLarge: true };
    }
  }

  if (body === null) {
    return { ok: true, text: '' };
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
          // The stream may already be closed/cancelled; the size violation is
          // already known and is all that matters.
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

  return { ok: true, text: new TextDecoder().decode(combined) };
}

/**
 * Reads a request body with a hard byte cap. Content-Length is checked first,
 * then the streamed body is counted so a missing or dishonest header cannot
 * bypass the cap.
 */
export async function readJsonBody(
  request: Request,
  maxBytes: number,
): Promise<JsonBodyReadResult> {
  const body = await readBodyTextLimited(
    request.body,
    request.headers.get('content-length'),
    maxBytes,
  );

  if (!body.ok) {
    return { ok: false, status: 413, error: 'payload_too_large' };
  }
  if (body.text.length === 0) {
    return { ok: false, status: 400, error: 'invalid_request' };
  }

  try {
    return { ok: true, value: JSON.parse(body.text) as unknown };
  } catch {
    return { ok: false, status: 400, error: 'invalid_request' };
  }
}

/**
 * Reads a bounded upstream response body. Returns null when the body exceeds
 * maxBytes, keeping memory use predictable even for hostile/broken upstreams.
 */
export async function readResponseTextLimited(
  response: Response,
  maxBytes: number,
): Promise<string | null> {
  const body = await readBodyTextLimited(
    response.body,
    response.headers.get('content-length'),
    maxBytes,
  );
  return body.ok ? body.text : null;
}
