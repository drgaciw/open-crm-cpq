/// <reference types='vitest' />
import { defineConfig } from 'vite';
import angular from '@analogjs/vite-plugin-angular';

export default defineConfig(() => ({
  root: import.meta.dirname,
  cacheDir: '../../../node_modules/.vite/libs/cpq/pricing-data-access',
  plugins: [angular({ tsconfig: './tsconfig.spec.json' })],
  resolve: {
    tsconfigPaths: true,
  },
  test: {
    name: 'cpq-pricing-data-access',
    watch: false,
    globals: true,
    environment: 'jsdom',
    include: ['{src,tests}/**/*.{test,spec}.{js,mjs,cjs,ts,mts,cts,jsx,tsx}'],
    setupFiles: ['src/test-setup.ts'],
    reporters: ['default'],
    // TestBed compile under shared/symlink node_modules can exceed Vitest defaults.
    hookTimeout: 30000,
    testTimeout: 30000,
    coverage: {
      reportsDirectory: '../../../coverage/libs/cpq/pricing-data-access',
      provider: 'v8' as const,
    },
  },
}));
