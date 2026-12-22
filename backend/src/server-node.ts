import { createServer } from 'node:http';
import { mkdirSync, readFileSync, readdirSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { DatabaseSync } from 'node:sqlite';
import { createApp } from './app';
import type { Env } from './env';
import { createD1Shim } from './node-d1';

function optionalEnv(name: string): string | undefined {
  const value = process.env[name];
  return value === undefined || value.length === 0 ? undefined : value;
}

const sqlitePath = process.env.SQLITE_PATH ?? './data/sessions.sqlite';
const migrationsDir =
  process.env.MIGRATIONS_DIR ??
  fileURLToPath(new URL('../migrations', import.meta.url));
const host = process.env.HOST ?? '127.0.0.1';
const port = Number(process.env.PORT ?? '8787');

mkdirSync(dirname(sqlitePath), { recursive: true });
const sqlite = new DatabaseSync(sqlitePath);
sqlite.exec('PRAGMA journal_mode = WAL;');
sqlite.exec('PRAGMA busy_timeout = 5000;');

// Apply every migration in filename order, so 0001_init.sql and
// 0002_learning.sql are both present for the Baidu and learning routes.
const migrationFiles = readdirSync(migrationsDir)
  .filter((name) => name.endsWith('.sql'))
  .sort();
if (migrationFiles.length === 0) {
  throw new Error(`No migrations found in ${migrationsDir}`);
}
for (const migrationFile of migrationFiles) {
  sqlite.exec(readFileSync(join(migrationsDir, migrationFile), 'utf8'));
}

// Baidu variables are optional here: when absent, the Baidu routes fail closed
// with 503 server_misconfigured while the learning routes keep working.
const env: Env = {
  DB: createD1Shim(sqlite),
  BAIDU_CLIENT_ID: optionalEnv('BAIDU_CLIENT_ID'),
  BAIDU_CLIENT_SECRET: optionalEnv('BAIDU_CLIENT_SECRET'),
  BAIDU_REDIRECT_URI: optionalEnv('BAIDU_REDIRECT_URI'),
  PUBLIC_BASE_URL: optionalEnv('PUBLIC_BASE_URL'),
  APP_RESULT_DEEPLINK: optionalEnv('APP_RESULT_DEEPLINK'),
  TOKEN_ENCRYPTION_KEY: optionalEnv('TOKEN_ENCRYPTION_KEY'),
  ADMIN_API_KEY: optionalEnv('ADMIN_API_KEY'),
  ASR_API_BASE_URL: optionalEnv('ASR_API_BASE_URL'),
  ASR_API_KEY: optionalEnv('ASR_API_KEY'),
  ASR_MODEL: optionalEnv('ASR_MODEL'),
  LLM_API_BASE_URL: optionalEnv('LLM_API_BASE_URL'),
  LLM_API_KEY: optionalEnv('LLM_API_KEY'),
  LLM_MODEL: optionalEnv('LLM_MODEL'),
  AZURE_SPEECH_KEY: optionalEnv('AZURE_SPEECH_KEY'),
  AZURE_SPEECH_REGION: optionalEnv('AZURE_SPEECH_REGION'),
  GAME_PLATFORM_SERVICE_KEY: optionalEnv('GAME_PLATFORM_SERVICE_KEY'),
  GAME_PLATFORM_WEBHOOK_URL: optionalEnv('GAME_PLATFORM_WEBHOOK_URL'),
  GAME_PLATFORM_WEBHOOK_SECRET: optionalEnv('GAME_PLATFORM_WEBHOOK_SECRET'),
};

const app = createApp(env);

const server = createServer(async (req, res) => {
  try {
    const url = `http://${req.headers.host ?? '127.0.0.1'}${req.url ?? '/'}`;
    const chunks: Buffer[] = [];
    for await (const chunk of req) {
      chunks.push(Buffer.isBuffer(chunk) ? chunk : Buffer.from(chunk));
    }
    const body = chunks.length > 0 ? Buffer.concat(chunks) : undefined;
    const headers = new Headers();
    for (const [key, value] of Object.entries(req.headers)) {
      if (Array.isArray(value)) {
        for (const item of value) {
          headers.append(key, item);
        }
      } else if (value !== undefined) {
        headers.set(key, value);
      }
    }
    const request = new Request(url, {
      method: req.method,
      headers,
      body,
    });
    const response = await app.fetch(request);
    res.statusCode = response.status;
    response.headers.forEach((value, key) => {
      res.setHeader(key, value);
    });
    const payload = Buffer.from(await response.arrayBuffer());
    res.end(payload);
  } catch (error) {
    console.error(
      '[server] request failure:',
      error instanceof Error ? error.message : 'unknown',
    );
    res.statusCode = 500;
    res.setHeader('Content-Type', 'application/json; charset=utf-8');
    res.setHeader('Cache-Control', 'no-store');
    res.end('{"error":"internal_error"}');
  }
});

server.listen(port, host, () => {
  console.log(`meow-listen broker listening on http://${host}:${port}`);
});
