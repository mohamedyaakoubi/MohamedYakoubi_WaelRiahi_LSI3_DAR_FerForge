import { defineConfig } from "vitest/config";

// The page's content security policy allows fonts and images from the page's own
// origin only (see vercel.json). Vite would inline small files as data: URLs, which
// font-src 'self' refuses, so nothing is inlined.
export default defineConfig({
  build: {
    assetsInlineLimit: 0,
    target: "es2022",
    sourcemap: false,
  },
  test: {
    include: ["test/**/*.test.ts"],
    environment: "node",
  },
});
