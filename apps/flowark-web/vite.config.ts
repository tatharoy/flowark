import react from '@vitejs/plugin-react';
import { defineConfig } from 'vitest/config';

// The dev server proxies /api to the Spring Boot service, so no CORS setup is needed.
export default defineConfig(({ mode }) => ({
  plugins: [react()],
  // The mock build becomes one HTML file (scripts/inline-mock.mjs): relative paths, a single script, no split chunks.
  ...(mode === 'mock' || mode === 'mock-post' ? { base: './', build: { cssCodeSplit: false, rollupOptions: { output: { inlineDynamicImports: true } }, assetsInlineLimit: 100_000_000, chunkSizeWarningLimit: 2000 } } : {}),
  server: {
    port: 5173,
    proxy: {
      '/api': { target: process.env.FLOWARK_API_URL ?? 'http://localhost:8080', changeOrigin: true },
    },
  },
  test: {
    environment: 'jsdom',
    globals: true,
    setupFiles: ['./src/test/setup.ts'],
    css: false,
    exclude: ['e2e/**', 'docs-capture/**', 'node_modules/**'],
  },
}));
