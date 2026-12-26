import path from "node:path";
import react from "@vitejs/plugin-react";
import { defineConfig } from "vitest/config";
import { mioBrandSpritePlugin } from "./scripts/brandSpritePlugin.mjs";

export default defineConfig({
  plugins: [react(), mioBrandSpritePlugin()],
  resolve: {
    alias: {
      "@": path.resolve(__dirname, "./src"),
    },
  },
  test: {
    environment: "jsdom",
    setupFiles: ["./tests/setup.ts"],
    include: ["tests/**/*.test.{ts,tsx}"],
    server: {
      deps: {
        inline: ["@material/material-color-utilities"],
      },
    },
    testTimeout: 15_000,
    hookTimeout: 15_000,
  },
});
