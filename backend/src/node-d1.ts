import type { DatabaseSync } from 'node:sqlite';

type SqlValue = string | number | null;

interface InternalStatement {
  __run(): { changes: number | bigint };
}

/**
 * Minimal D1Database-compatible shim backed by Node's built-in SQLite.
 * Implements the subset used by the learning store and the Baidu session
 * store, plus a transactional `batch`.
 */
export function createD1Shim(db: DatabaseSync): D1Database {
  const prepare = (query: string) => {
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
      async all<T = unknown>(): Promise<D1Result<T>> {
        const rows = db.prepare(query).all(...params) as Record<
          string,
          unknown
        >[];
        return {
          success: true,
          results: rows.map((row) => ({ ...row }) as T),
          meta: { changes: 0 },
        } as unknown as D1Result<T>;
      },
      async run(): Promise<D1Result> {
        const result = db.prepare(query).run(...params);
        return {
          success: true,
          meta: { changes: Number(result.changes) },
        } as unknown as D1Result;
      },
      __run() {
        return db.prepare(query).run(...params);
      },
    };
    return statement;
  };

  return {
    prepare,
    async batch(statements: unknown[]): Promise<D1Result[]> {
      db.exec('BEGIN');
      try {
        const results: D1Result[] = [];
        for (const statement of statements) {
          const result = (statement as InternalStatement).__run();
          results.push({
            success: true,
            meta: { changes: Number(result.changes) },
          } as unknown as D1Result);
        }
        db.exec('COMMIT');
        return results;
      } catch (error) {
        try {
          db.exec('ROLLBACK');
        } catch {
          // Preserve the original failure.
        }
        throw error;
      }
    },
  } as unknown as D1Database;
}
