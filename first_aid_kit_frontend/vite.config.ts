import { defineConfig } from 'vitest/config'
import react from '@vitejs/plugin-react'
import tailwindcss from '@tailwindcss/vite'
import { readFileSync } from 'node:fs'

export default defineConfig({
  plugins: [react(), tailwindcss()],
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
