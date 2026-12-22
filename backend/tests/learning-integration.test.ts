import { createHmac } from 'node:crypto';
import { describe, expect, it } from 'vitest';
import { sha256Base64Url } from '../src/crypto';
import {
  TEST_CLOCK_START,
  TEST_SERVICE_KEY,
  TEST_WEBHOOK_SECRET,
  TEST_WEBHOOK_URL,
  createLearningTestContext,
  jsonHeaders,
  learningRequest,
  pairUser,
  queryRow,
  registerUser,
  upstreamJson,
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

async function createPairCode(
  ctx: ReturnType<typeof createLearningTestContext>,
  token: string,
): Promise<{ code: string; expiresAt: number }> {
  const response = await ctx.app.fetch(
    learningRequest('/v1/learning/integration/pair-code', {
      method: 'POST',
      headers: { Authorization: `Bearer ${token}` },
    }),
  );
  expect(response.status).toBe(200);
  return (await response.json()) as { code: string; expiresAt: number };
}

function pairRequest(
  code: string,
  gamePlayerId: string,
  serviceKey: string | null = TEST_SERVICE_KEY,
): Request {
  const headers = jsonHeaders();
  if (serviceKey !== null) {
    headers.set('X-Meow-Service-Key', serviceKey);
  }
  return learningRequest('/v1/learning/integration/pair', {
    method: 'POST',
    headers,
    body: JSON.stringify({ code, gamePlayerId }),
  });
}

async function emitRewards(
  ctx: ReturnType<typeof createLearningTestContext>,
  token: string,
  events: unknown[],
): Promise<Response> {
  return await ctx.app.fetch(
    learningRequest('/v1/learning/rewards/emit', {
      method: 'POST',
      headers: jsonHeaders(token),
      body: JSON.stringify({ events }),
    }),
  );
}

describe('pair codes', () => {
  it('requires a Bearer token and stores only the hash of an 8-character code', async () => {
    const ctx = createLearningTestContext();
    const registered = await registerUser(ctx);
    const token = registered.body.session.token;

    const unauthenticated = await ctx.app.fetch(
      learningRequest('/v1/learning/integration/pair-code', {
        method: 'POST',
      }),
    );
    await expectError(unauthenticated, 401, 'session_unauthorized');

    const created = await createPairCode(ctx, token);
    expect(created.code).toMatch(/^[A-HJ-NP-Z2-9]{8}$/);
    expect(created.expiresAt).toBe(TEST_CLOCK_START + 10 * 60 * 1000);

    const row = queryRow<{
      code_hash: string;
      user_id: string;
      consumed_by: string | null;
    }>(
      ctx,
      'SELECT code_hash, user_id, consumed_by FROM learning_pair_codes WHERE user_id = ?',
      registered.body.user.id,
    );
    expect(row).toBeDefined();
    expect(row!.code_hash).toBe(await sha256Base64Url(created.code));
    expect(row!.code_hash).not.toBe(created.code);
    expect(row!.consumed_by).toBeNull();
  });

  it('pairs a user with a game player id, consumes the code, and rejects reuse', async () => {
    const ctx = createLearningTestContext();
    ctx.env.GAME_PLATFORM_SERVICE_KEY = TEST_SERVICE_KEY;
    const registered = await registerUser(ctx);
    const code = await createPairCode(ctx, registered.body.session.token);

    const response = await ctx.app.fetch(
      pairRequest(code.code, 'player-123'),
    );
    expect(response.status).toBe(200);
    await expect(response.json()).resolves.toEqual({
      userId: registered.body.user.id,
    });

    const user = queryRow<{
      game_player_id: string;
      game_linked_at: number;
    }>(
      ctx,
      'SELECT game_player_id, game_linked_at FROM learning_users WHERE id = ?',
      registered.body.user.id,
    );
    expect(user).toEqual({
      game_player_id: 'player-123',
      game_linked_at: TEST_CLOCK_START,
    });

    const pairCode = queryRow<{
      consumed_by: string | null;
      consumed_at: number | null;
    }>(
      ctx,
      'SELECT consumed_by, consumed_at FROM learning_pair_codes WHERE code_hash = ?',
      await sha256Base64Url(code.code),
    );
    expect(pairCode).toEqual({
      consumed_by: registered.body.user.id,
      consumed_at: TEST_CLOCK_START,
    });

    const reused = await ctx.app.fetch(
      pairRequest(code.code, 'player-123'),
    );
    await expectError(reused, 400, 'invalid_code');
  });

  it('rejects an expired pair code', async () => {
    const ctx = createLearningTestContext();
    ctx.env.GAME_PLATFORM_SERVICE_KEY = TEST_SERVICE_KEY;
    const registered = await registerUser(ctx);
    const code = await createPairCode(ctx, registered.body.session.token);

    ctx.clock.now = code.expiresAt;
    const response = await ctx.app.fetch(
      pairRequest(code.code, 'player-123'),
    );
    await expectError(response, 400, 'invalid_code');
  });

  it('rejects binding one gamePlayerId to a second user', async () => {
    const ctx = createLearningTestContext();
    ctx.env.GAME_PLATFORM_SERVICE_KEY = TEST_SERVICE_KEY;
    const first = await registerUser(ctx, { email: 'first@example.com' });
    const second = await registerUser(ctx, { email: 'second@example.com' });

    const firstCode = await createPairCode(ctx, first.body.session.token);
    const firstPair = await ctx.app.fetch(
      pairRequest(firstCode.code, 'shared-player'),
    );
    expect(firstPair.status).toBe(200);

    const secondCode = await createPairCode(ctx, second.body.session.token);
    const secondPair = await ctx.app.fetch(
      pairRequest(secondCode.code, 'shared-player'),
    );
    await expectError(secondPair, 409, 'game_player_already_linked');

    const secondUser = queryRow<{ game_player_id: string | null }>(
      ctx,
      'SELECT game_player_id FROM learning_users WHERE id = ?',
      second.body.user.id,
    );
    expect(secondUser?.game_player_id).toBeNull();

    // The failed attempt must not consume the code.
    const secondCodeRow = queryRow<{ consumed_by: string | null }>(
      ctx,
      'SELECT consumed_by FROM learning_pair_codes WHERE code_hash = ?',
      await sha256Base64Url(secondCode.code),
    );
    expect(secondCodeRow?.consumed_by).toBeNull();
  });

  it('rejects relinking a user to a different game player', async () => {
    const ctx = createLearningTestContext();
    ctx.env.GAME_PLATFORM_SERVICE_KEY = TEST_SERVICE_KEY;
    const registered = await registerUser(ctx);
    const token = registered.body.session.token;
    const firstCode = await createPairCode(ctx, token);
    expect(
      (await ctx.app.fetch(pairRequest(firstCode.code, 'player-one'))).status,
    ).toBe(200);

    const secondCode = await createPairCode(ctx, token);
    const response = await ctx.app.fetch(
      pairRequest(secondCode.code, 'player-two'),
    );
    await expectError(response, 409, 'game_player_already_linked');
  });

  it('requires the service key and fails closed without it', async () => {
    const ctx = createLearningTestContext();
    const registered = await registerUser(ctx);
    const code = await createPairCode(ctx, registered.body.session.token);

    const missingConfig = await ctx.app.fetch(
      pairRequest(code.code, 'player-123'),
    );
    await expectError(missingConfig, 503, 'server_misconfigured');

    ctx.env.GAME_PLATFORM_SERVICE_KEY = TEST_SERVICE_KEY;
    const wrongKey = await ctx.app.fetch(
      pairRequest(code.code, 'player-123', 'wrong-key'),
    );
    await expectError(wrongKey, 401, 'service_unauthorized');

    const missingHeader = await ctx.app.fetch(
      pairRequest(code.code, 'player-123', null),
    );
    await expectError(missingHeader, 401, 'service_unauthorized');

    // None of the rejected attempts consumed the code.
    const row = queryRow<{ consumed_by: string | null }>(
      ctx,
      'SELECT consumed_by FROM learning_pair_codes WHERE code_hash = ?',
      await sha256Base64Url(code.code),
    );
    expect(row?.consumed_by).toBeNull();
  });
});

describe('reward events and webhook dispatch', () => {
  it('requires a Bearer token', async () => {
    const ctx = createLearningTestContext();
    const response = await ctx.app.fetch(
      learningRequest('/v1/learning/rewards/emit', {
        method: 'POST',
        headers: jsonHeaders(),
        body: JSON.stringify({ events: [] }),
      }),
    );
    await expectError(response, 401, 'session_unauthorized');
  });

  it('stores events idempotently and returns the number newly accepted', async () => {
    const ctx = createLearningTestContext();
    const registered = await registerUser(ctx);
    const token = registered.body.session.token;
    const event = {
      id: 'seg:lesson-1:1',
      type: 'STAR',
      title: '完成第 1 段',
      stars: 3,
      lessonId: 'lesson-1',
      createdAt: TEST_CLOCK_START,
    };

    const first = await emitRewards(ctx, token, [event, event]);
    expect(first.status).toBe(200);
    await expect(first.json()).resolves.toEqual({ accepted: 1 });

    const second = await emitRewards(ctx, token, [event]);
    await expect(second.json()).resolves.toEqual({ accepted: 0 });

    const rows = ctx.db
      .prepare(
        'SELECT event_id, payload_json, dispatched_at FROM learning_reward_events WHERE user_id = ?',
      )
      .all(registered.body.user.id) as Array<{
      event_id: string;
      payload_json: string;
      dispatched_at: number | null;
    }>;
    expect(rows).toHaveLength(1);
    expect(rows[0]!.event_id).toBe(event.id);
    expect(JSON.parse(rows[0]!.payload_json)).toEqual(event);
    expect(rows[0]!.dispatched_at).toBeNull();
    expect(ctx.calls).toHaveLength(0);
  });

  it('does not call the webhook when the user is not linked or the webhook is unconfigured', async () => {
    const ctx = createLearningTestContext();
    ctx.env.GAME_PLATFORM_WEBHOOK_URL = TEST_WEBHOOK_URL;
    ctx.env.GAME_PLATFORM_WEBHOOK_SECRET = TEST_WEBHOOK_SECRET;
    const registered = await registerUser(ctx);
    const token = registered.body.session.token;
    ctx.setFetch(() => {
      throw new Error('Webhook must not be called');
    });

    const unlinked = await emitRewards(ctx, token, [
      { id: 'seg:1', type: 'STAR' },
    ]);
    await expect(unlinked.json()).resolves.toEqual({ accepted: 1 });
    expect(ctx.calls).toHaveLength(0);

    // Link the user, but configure only the URL (no HMAC secret).
    await pairUser(ctx, token, 'player-123');
    ctx.env.GAME_PLATFORM_WEBHOOK_URL = TEST_WEBHOOK_URL;
    ctx.env.GAME_PLATFORM_WEBHOOK_SECRET = undefined;
    const unconfigured = await emitRewards(ctx, token, [
      { id: 'seg:2', type: 'STAR' },
    ]);
    await expect(unconfigured.json()).resolves.toEqual({ accepted: 1 });
    expect(ctx.calls).toHaveLength(0);
  });

  it('signs and posts pending events, then marks them dispatched only on success', async () => {
    const ctx = createLearningTestContext();
    ctx.env.GAME_PLATFORM_WEBHOOK_URL = TEST_WEBHOOK_URL;
    ctx.env.GAME_PLATFORM_WEBHOOK_SECRET = TEST_WEBHOOK_SECRET;
    const registered = await registerUser(ctx);
    const token = registered.body.session.token;
    const pairing = await pairUser(ctx, token, 'player-123');
    expect(pairing.status).toBe(200);

    const event = {
      id: 'seg:1',
      type: 'STAR',
      title: '完成第 1 段',
      stars: 3,
      lessonId: 'lesson-1',
      createdAt: TEST_CLOCK_START,
    };

    let receivedBody = '';
    let receivedSignature = '';
    ctx.setFetch((url, init) => {
      expect(url).toBe(TEST_WEBHOOK_URL);
      expect(init?.method).toBe('POST');
      const headers = new Headers(init?.headers);
      expect(headers.get('content-type')).toBe('application/json');
      receivedBody = String(init?.body);
      receivedSignature = headers.get('x-meow-signature') ?? '';
      return new Response('{}', { status: 200 });
    });

    const response = await emitRewards(ctx, token, [event]);
    expect(response.status).toBe(200);
    await expect(response.json()).resolves.toEqual({ accepted: 1 });
    expect(ctx.calls).toHaveLength(1);

    const parsedBody = JSON.parse(receivedBody) as {
      userId: string;
      gamePlayerId: string;
      events: unknown[];
    };
    expect(parsedBody).toEqual({
      userId: registered.body.user.id,
      gamePlayerId: 'player-123',
      events: [event],
    });
    const expectedSignature = `sha256=${createHmac(
      'sha256',
      TEST_WEBHOOK_SECRET,
    )
      .update(receivedBody)
      .digest('hex')}`;
    expect(receivedSignature).toBe(expectedSignature);

    const dispatched = queryRow<{ dispatched_at: number | null }>(
      ctx,
      'SELECT dispatched_at FROM learning_reward_events WHERE user_id = ? AND event_id = ?',
      registered.body.user.id,
      event.id,
    );
    expect(dispatched?.dispatched_at).toBe(TEST_CLOCK_START);
  });

  it('keeps the emit successful when the webhook fails and retries pending events on the next emit', async () => {
    const ctx = createLearningTestContext();
    ctx.env.GAME_PLATFORM_WEBHOOK_URL = TEST_WEBHOOK_URL;
    ctx.env.GAME_PLATFORM_WEBHOOK_SECRET = TEST_WEBHOOK_SECRET;
    const registered = await registerUser(ctx);
    const token = registered.body.session.token;
    await pairUser(ctx, token, 'player-123');

    const event = { id: 'seg:1', type: 'STAR', stars: 3 };
    ctx.setFetch(() =>
      upstreamJson({ error: 'webhook down' }, 500),
    );
    const failed = await emitRewards(ctx, token, [event]);
    expect(failed.status).toBe(200);
    await expect(failed.json()).resolves.toEqual({ accepted: 1 });

    const afterFailure = queryRow<{ dispatched_at: number | null }>(
      ctx,
      'SELECT dispatched_at FROM learning_reward_events WHERE user_id = ? AND event_id = ?',
      registered.body.user.id,
      event.id,
    );
    expect(afterFailure?.dispatched_at).toBeNull();

    let retriedBody = '';
    ctx.setFetch((_url, init) => {
      retriedBody = String(init?.body);
      return new Response('{}', { status: 200 });
    });
    const retried = await emitRewards(ctx, token, []);
    expect(retried.status).toBe(200);
    await expect(retried.json()).resolves.toEqual({ accepted: 0 });
    expect(ctx.calls).toHaveLength(2);
    expect(JSON.parse(retriedBody)).toMatchObject({
      userId: registered.body.user.id,
      gamePlayerId: 'player-123',
      events: [event],
    });

    const afterRetry = queryRow<{ dispatched_at: number | null }>(
      ctx,
      'SELECT dispatched_at FROM learning_reward_events WHERE user_id = ? AND event_id = ?',
      registered.body.user.id,
      event.id,
    );
    expect(afterRetry?.dispatched_at).not.toBeNull();
  });

  it('treats a thrown webhook failure as best effort', async () => {
    const ctx = createLearningTestContext();
    ctx.env.GAME_PLATFORM_WEBHOOK_URL = TEST_WEBHOOK_URL;
    ctx.env.GAME_PLATFORM_WEBHOOK_SECRET = TEST_WEBHOOK_SECRET;
    const registered = await registerUser(ctx);
    const token = registered.body.session.token;
    await pairUser(ctx, token, 'player-123');
    ctx.setFetch(() => {
      throw new Error('network down');
    });

    const response = await emitRewards(ctx, token, [
      { id: 'seg:1', type: 'STAR' },
    ]);
    expect(response.status).toBe(200);
    await expect(response.json()).resolves.toEqual({ accepted: 1 });
  });

  it.each([
    ['missing events', {}],
    ['events not an array', { events: 'nope' }],
    ['event not an object', { events: ['nope'] }],
    ['event without id', { events: [{ type: 'STAR' }] }],
    ['empty event id', { events: [{ id: '' }] }],
  ])('rejects %s with 400 invalid_request', async (_label, body) => {
    const ctx = createLearningTestContext();
    const registered = await registerUser(ctx);
    const response = await ctx.app.fetch(
      learningRequest('/v1/learning/rewards/emit', {
        method: 'POST',
        headers: jsonHeaders(registered.body.session.token),
        body: JSON.stringify(body),
      }),
    );
    await expectError(response, 400, 'invalid_request');
  });
});

describe('game binding status', () => {
  it('reports unlinked then linked for the authenticated account only', async () => {
    const ctx = createLearningTestContext();
    const registered = await registerUser(ctx);
    const token = registered.body.session.token;

    const anonymous = await ctx.app.fetch(
      learningRequest('/v1/learning/integration/status'),
    );
    await expectError(anonymous, 401, 'session_unauthorized');

    const before = await ctx.app.fetch(
      learningRequest('/v1/learning/integration/status', {
        headers: { Authorization: `Bearer ${token}` },
      }),
    );
    expect(before.status).toBe(200);
    await expect(before.json()).resolves.toEqual({
      linked: false,
      gamePlayerId: null,
    });

    await pairUser(ctx, token, 'player-status-1');

    const after = await ctx.app.fetch(
      learningRequest('/v1/learning/integration/status', {
        headers: { Authorization: `Bearer ${token}` },
      }),
    );
    expect(after.status).toBe(200);
    await expect(after.json()).resolves.toEqual({
      linked: true,
      gamePlayerId: 'player-status-1',
    });
  });
});
