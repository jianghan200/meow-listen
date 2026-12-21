import { describe, expect, it } from 'vitest';
import {
  TEST_CLOCK_START,
  createLearningTestContext,
  jsonHeaders,
  learningRequest,
  registerUser,
} from './learning-helpers';

async function expectError(
  response: Response,
  status: number,
  error: string,
): Promise<void> {
  expect(response.status).toBe(status);
  expect(response.headers.get('cache-control')).toBe('no-store');
  await expect(response.json()).resolves.toEqual({ error });
}

function syncGet(
  ctx: ReturnType<typeof createLearningTestContext>,
  token: string,
): Promise<Response> {
  return ctx.app.fetch(
    learningRequest('/v1/learning/sync', {
      headers: { Authorization: `Bearer ${token}` },
    }),
  );
}

function syncPut(
  ctx: ReturnType<typeof createLearningTestContext>,
  token: string,
  body: unknown,
): Promise<Response> {
  return ctx.app.fetch(
    learningRequest('/v1/learning/sync', {
      method: 'PUT',
      headers: jsonHeaders(token),
      body: JSON.stringify(body),
    }),
  );
}

describe('learning sync snapshots', () => {
  it('returns an empty snapshot before the first write', async () => {
    const ctx = createLearningTestContext();
    const registered = await registerUser(ctx);
    const response = await syncGet(ctx, registered.body.session.token);
    expect(response.status).toBe(200);
    await expect(response.json()).resolves.toEqual({
      revision: 0,
      updatedAt: null,
      data: null,
    });
  });

  it('creates revision 1 and advances revisions on matching baseRevision', async () => {
    const ctx = createLearningTestContext();
    const registered = await registerUser(ctx);
    const token = registered.body.session.token;
    const firstData = { schemaVersion: 1, words: ['apple'], rewards: [] };

    const first = await syncPut(ctx, token, {
      baseRevision: 0,
      data: firstData,
    });
    expect(first.status).toBe(200);
    await expect(first.json()).resolves.toEqual({
      revision: 1,
      updatedAt: TEST_CLOCK_START,
    });

    const afterFirst = await syncGet(ctx, token);
    await expect(afterFirst.json()).resolves.toEqual({
      revision: 1,
      updatedAt: TEST_CLOCK_START,
      data: firstData,
    });

    ctx.clock.now += 1_000;
    const secondData = { schemaVersion: 1, words: ['apple', 'banana'] };
    const second = await syncPut(ctx, token, {
      baseRevision: 1,
      data: secondData,
    });
    expect(second.status).toBe(200);
    await expect(second.json()).resolves.toEqual({
      revision: 2,
      updatedAt: TEST_CLOCK_START + 1_000,
    });

    const afterSecond = await syncGet(ctx, token);
    await expect(afterSecond.json()).resolves.toEqual({
      revision: 2,
      updatedAt: TEST_CLOCK_START + 1_000,
      data: secondData,
    });
  });

  it('returns 409 sync_conflict with the current snapshot and never overwrites it', async () => {
    const ctx = createLearningTestContext();
    const registered = await registerUser(ctx);
    const token = registered.body.session.token;
    const currentData = { words: ['apple'] };
    expect(
      (await syncPut(ctx, token, { baseRevision: 0, data: currentData }))
        .status,
    ).toBe(200);

    ctx.clock.now += 2_000;
    const conflict = await syncPut(ctx, token, {
      baseRevision: 0,
      data: { words: ['stale-client-overwrite'] },
    });
    expect(conflict.status).toBe(409);
    expect(conflict.headers.get('cache-control')).toBe('no-store');
    await expect(conflict.json()).resolves.toEqual({
      error: 'sync_conflict',
      revision: 1,
      updatedAt: TEST_CLOCK_START,
      data: currentData,
    });

    const after = await syncGet(ctx, token);
    await expect(after.json()).resolves.toMatchObject({
      revision: 1,
      data: currentData,
    });
  });

  it('serializes two concurrent writes based on the same revision', async () => {
    const ctx = createLearningTestContext();
    const registered = await registerUser(ctx);
    const token = registered.body.session.token;

    const [left, right] = await Promise.all([
      syncPut(ctx, token, {
        baseRevision: 0,
        data: { words: ['left'] },
      }),
      syncPut(ctx, token, {
        baseRevision: 0,
        data: { words: ['right'] },
      }),
    ]);

    const statuses = [left.status, right.status].sort();
    expect(statuses).toEqual([200, 409]);

    const winner = left.status === 200 ? left : right;
    const loser = left.status === 200 ? right : left;
    await expect(winner.json()).resolves.toMatchObject({ revision: 1 });
    await expect(loser.json()).resolves.toMatchObject({
      error: 'sync_conflict',
      revision: 1,
    });

    const snapshot = await syncGet(ctx, token);
    const body = (await snapshot.json()) as {
      revision: number;
      data: { words: string[] };
    };
    expect(body.revision).toBe(1);
    // Exactly one client's payload won; the other was rejected, not merged.
    expect([['left'], ['right']]).toContainEqual(body.data.words);
  });

  it('rejects an empty body, malformed JSON, and non-object data', async () => {
    const ctx = createLearningTestContext();
    const registered = await registerUser(ctx);
    const token = registered.body.session.token;

    const cases: unknown[] = [
      { baseRevision: 0, data: [] },
      { baseRevision: 0, data: 'text' },
      { baseRevision: 0, data: null },
      { baseRevision: 0 },
      { baseRevision: -1, data: {} },
      { baseRevision: 1.5, data: {} },
      { baseRevision: '0', data: {} },
    ];
    for (const body of cases) {
      const response = await syncPut(ctx, token, body);
      await expectError(response, 400, 'invalid_request');
    }

    const empty = await ctx.app.fetch(
      learningRequest('/v1/learning/sync', {
        method: 'PUT',
        headers: jsonHeaders(token),
        body: '',
      }),
    );
    await expectError(empty, 400, 'invalid_request');
  });

  it('rejects a body larger than 1 MiB with 413 payload_too_large', async () => {
    const ctx = createLearningTestContext();
    const registered = await registerUser(ctx);
    const token = registered.body.session.token;

    const response = await ctx.app.fetch(
      learningRequest('/v1/learning/sync', {
        method: 'PUT',
        headers: jsonHeaders(token),
        body: JSON.stringify({
          baseRevision: 0,
          data: { blob: 'x'.repeat(1024 * 1024) },
        }),
      }),
    );
    await expectError(response, 413, 'payload_too_large');
  });

  it('requires a valid Bearer token for both GET and PUT', async () => {
    const ctx = createLearningTestContext();
    const get = await ctx.app.fetch(
      learningRequest('/v1/learning/sync'),
    );
    await expectError(get, 401, 'session_unauthorized');

    const put = await ctx.app.fetch(
      learningRequest('/v1/learning/sync', {
        method: 'PUT',
        headers: jsonHeaders(),
        body: JSON.stringify({ baseRevision: 0, data: {} }),
      }),
    );
    await expectError(put, 401, 'session_unauthorized');
  });

  it('isolates snapshots between users', async () => {
    const ctx = createLearningTestContext();
    const first = await registerUser(ctx, { email: 'first@example.com' });
    const second = await registerUser(ctx, { email: 'second@example.com' });

    expect(
      (
        await syncPut(ctx, first.body.session.token, {
          baseRevision: 0,
          data: { owner: 'first' },
        })
      ).status,
    ).toBe(200);

    const secondSnapshot = await syncGet(ctx, second.body.session.token);
    await expect(secondSnapshot.json()).resolves.toEqual({
      revision: 0,
      updatedAt: null,
      data: null,
    });
  });
});
