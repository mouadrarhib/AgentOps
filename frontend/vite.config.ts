import { defineConfig } from 'vitest/config'
import type { ProxyOptions } from 'vite'
import react from '@vitejs/plugin-react'
import tailwindcss from '@tailwindcss/vite'
import path from 'node:path'

const backend = 'http://localhost:8080'
const workspaceProxy: ProxyOptions = {
  target: backend,
  bypass(request) {
    if (request.method === 'GET' && request.headers.accept?.includes('text/html')) return '/index.html'
  },
}

export default defineConfig({
  plugins: [react(), tailwindcss()],
  resolve: { alias: { '@': path.resolve(__dirname, 'src') } },
  test: { setupFiles: ['./src/setupTests.ts'] },
  server: { proxy: { '/api': backend, '/agent': backend, '/orders': workspaceProxy, '/tickets': workspaceProxy, '/health': backend } },
})
