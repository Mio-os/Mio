import fs from "node:fs";
import path from "node:path";
import react from "@vitejs/plugin-react";
import { defineConfig } from "vitest/config";
import { mioBrandSpritePlugin } from "./scripts/brandSpritePlugin.mjs";

const DESKTOP_PKG_VERSION: string =
  (JSON.parse(fs.readFileSync(path.resolve(__dirname, "./package.json"), "utf8")) as { version?: string })
    .version ?? "0.1.0";

export default defineConfig({
  define: {
    __MIO_APP_VERSION__: JSON.stringify(DESKTOP_PKG_VERSION),
    __MIO_DEV_STYLE_PACKS__: JSON.stringify(true),
  },
  plugins: [react(), mioBrandSpritePlugin()],
  resolve: {
    alias: {
      "@": path.resolve(__dirname, "./src"),
    },
  },
  test: {
    environment: "jsdom",
    setupFiles: ["./tests/setup.ts"],
    include: ["tests/**/*.test.{ts,tsx}", "src/**/*.test.{ts,tsx}"],
    server: {
      deps: {
        inline: ["@material/material-color-utilities"],
      },
    },
    testTimeout: 15_000,
    hookTimeout: 15_000,
  },
});
