import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

// Dev: Vite on 5176 proxies /api to the Spring Boot backend (same-origin in the browser, no CORS needed).
export default defineConfig({
  plugins: [react()],
  server: {
    port: 5176,
    strictPort: true,
    proxy: { '/api': process.env.API_URL ?? 'http://localhost:8098' },
  },
  test: { environment: 'node' },
});
