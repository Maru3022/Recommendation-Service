import { loadEnv } from 'vite';
import { defineConfig } from 'vitest/config';
import react from '@vitejs/plugin-react';

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), '');

  return {
    plugins: [react({ include: /\.[jt]sx?$/ })],
    esbuild: {
      loader: 'jsx',
      include: /\.js$/,
    },
    server: {
      host: '0.0.0.0',
      port: 5000,
      proxy: {
        '/api': {
          target: env.API_PROXY_TARGET || 'http://localhost:8026',
          changeOrigin: true,
        },
      },
    },
    test: {
      environment: 'node',
      clearMocks: true,
    },
  };
});
