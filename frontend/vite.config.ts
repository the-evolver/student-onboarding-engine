import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

// `npm run dev` proxies API calls to the Spring Boot backend on :8080.
// `npm run build` writes dist/, which the backend serves directly.
export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    proxy: { '/api': 'http://localhost:8080', '/apk': 'http://localhost:8080' },
  },
});
