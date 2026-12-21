import { defineConfig } from 'vitest/config';

export default defineConfig({
  test: {
    environment: 'node',
    include: ['tests/**/*.test.ts'],
    // tests/d1-store.test.ts uses Node's built-in SQLite. Keep the intentional
    // ExperimentalWarning out of otherwise-clean test output.
    execArgv: ['--disable-warning=ExperimentalWarning'],
    clearMocks: true,
    restoreMocks: true,
  },
});
