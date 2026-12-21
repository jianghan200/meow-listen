import { createServer } from 'node:http';
import { mkdirSync, readFileSync } from 'node:fs';
import { dirname } from 'node:path';
import { DatabaseSync } from 'node:sqlite';
import { createApp } from './app';
import type { Env } from './env';

type SqlValue = string | number | null;

/**
 * Minimal D1Database-compatible shim backed by Node's built-in SQLite.
 * Implements only the methods used by D1SessionStore.
 */
function createD1Shim(db: DatabaseSync): D1Database {
  return {
    prepare(query: string) {
      let params: SqlValue[] = [];
      const statement = {
        bind(...values: SqlValue[]) {
          params = values;
          return statement;
        },
        async first<T = unknown>(columnName?: string): Promise<T | null> {
          const row = db.prepare(query).get(...params) as
            | Record<string, unknown>
            | undefined;
          if (row === undefined) {
            return null;
          }
          if (columnName !== undefined) {
            return (row[columnName] ?? null) as T | null;
          }
          return { ...row } as T;
        },
        async run(): Promise<D1Result> {
          const result = db.prepare(query).run(...params);
          return {
            success: true,
            meta: { changes: Number(result.changes) },
          } as unknown as D1Result;
        },
      };
      return statement;
    },
  } as unknown as D1Database;
}

function requireEnv(name: string): string {
  const value = process.env[name];
  if (value === undefined || value.length === 0) {
    throw new Error(`Missing environment variable: ${name}`);
  }
  return value;
}

const sqlitePath =
  process.env.SQLITE_PATH ?? '/root/meow-listen-broker/data/sessions.sqlite';
const migrationPath =
  process.env.MIGRATION_SQL ??
  '/root/meow-listen-broker/migrations/0001_init.sql';
const host = process.env.HOST ?? '127.0.0.1';
const port = Number(process.env.PORT ?? '8787');

mkdirSync(dirname(sqlitePath), { recursive: true });
const sqlite = new DatabaseSync(sqlitePath);
sqlite.exec('PRAGMA journal_mode = WAL;');
sqlite.exec('PRAGMA busy_timeout = 5000;');
sqlite.exec(readFileSync(migrationPath, 'utf8'));

const env: Env = {
  DB: createD1Shim(sqlite),
  BAIDU_CLIENT_ID: requireEnv('BAIDU_CLIENT_ID'),
  BAIDU_CLIENT_SECRET: requireEnv('BAIDU_CLIENT_SECRET'),
  BAIDU_REDIRECT_URI: requireEnv('BAIDU_REDIRECT_URI'),
  PUBLIC_BASE_URL: requireEnv('PUBLIC_BASE_URL'),
  APP_RESULT_DEEPLINK: requireEnv('APP_RESULT_DEEPLINK'),
  TOKEN_ENCRYPTION_KEY: requireEnv('TOKEN_ENCRYPTION_KEY'),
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
