import { defineConfig } from 'vitest/config'
import react from '@vitejs/plugin-react'
import tailwindcss from '@tailwindcss/vite'
import { readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'

export default defineConfig({
  // Polish typography: our JSX runtime (src/jsx/) glues one-letter words to
  // the next word. The alias gives it a package-like name, which
  // jsxImportSource requires; tsconfig.app.json maps the same name for types.
  plugins: [react({ jsxImportSource: '@typography/jsx' }), tailwindcss()],
  resolve: {
    alias: {
      '@typography/jsx': fileURLToPath(new URL('./src/jsx', import.meta.url)),
    },
  },
  build: {
    outDir: 'dist',
  },
  test: {
    globals: true,
    environment: 'jsdom',
    setupFiles: ['./src/test/setup.ts'],
    css: false,
    // The repo's one VERSION file sits above this root, where Vite refuses to serve files, so
    // version.test.ts gets it from here. Read only when tests start: the Docker build has no ../VERSION.
    env: {
      get REPO_VERSION() {
        return readFileSync(new URL('../VERSION', import.meta.url), 'utf8').trim()
      },
    },
  },
})
