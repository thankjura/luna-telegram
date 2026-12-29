import { defineConfig } from 'vite';
import vue from '@vitejs/plugin-vue';
import { resolve } from 'path';
import { lunaExternalGlobals } from './luna-external-globals.ts';

export default defineConfig({
  base: './',
  plugins: [
    lunaExternalGlobals(),
    vue(),
  ],
  resolve: {
    alias: {
      '@': resolve(import.meta.dirname, 'src'),
    },
  },
  build: {
    sourcemap: true,
    minify: 'terser',
    lib: {
      entry: [
        resolve(import.meta.dirname, 'src/views/admin/TelegramAdminView.vue'),
        resolve(import.meta.dirname, 'src/views/profile/TelegramProfileView.vue'),
      ],
      formats: ['es'],
    },
    rolldownOptions: {
      output: {
        entryFileNames: '[name].js',
        exports: 'named',
      },
    },
    outDir: resolve(import.meta.dirname, '../src/main/resources/frontend'),
    emptyOutDir: true,
  },
});
