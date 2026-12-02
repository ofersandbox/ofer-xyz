// @ts-check
import { defineConfig } from 'astro/config';

export default defineConfig({
  site: 'https://ofer-ceramics.studio',
  trailingSlash: 'ignore',
  build: {
    // Keep CSS/JS in separate files so the strict Content-Security-Policy
    // in public/_headers doesn't need 'unsafe-inline'.
    inlineStylesheets: 'never',
  },
  vite: {
    build: { assetsInlineLimit: 0 },
  },
});
