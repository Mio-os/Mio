import fs from "node:fs";
import http from "node:http";
import https from "node:https";
import path from "node:path";
import { defineConfig, type Plugin } from "vite";
import react from "@vitejs/plugin-react";
import tailwindcss from "@tailwindcss/vite";
import { mioBrandSpritePlugin } from "./scripts/brandSpritePlugin.mjs";
import {
  filterShikiInfoArray,
  SHIKI_ALLOWED_LANGS,
  SHIKI_ALLOWED_THEMES,
  stripUnusedOnigurumaWasm,
} from "./src/shared/render/shikiSlim";

const host = process.env.TAURI_DEV_HOST;
const PROXY_PREFIX = "/__mio_proxy";
const DESKTOP_PKG_VERSION: string =
  (JSON.parse(fs.readFileSync(path.resolve(__dirname, "./package.json"), "utf8")) as { version?: string })
    .version ?? "0.1.0";

/**
 * 本地浏览器开发态同源代理插件（仅 `vite dev` 生效，打包产物不包含）：
 * 解决浏览器直连未开 CORS 的远端/本机 `mio-server` 被跨域拦截的问题，原样透传 REST、二进制流与 SSE。
 */
function mioDevProxyPlugin(): Plugin {
  return {
    name: "mio-dev-proxy",
    configureServer(server) {
      server.middlewares.use(PROXY_PREFIX, (req, res) => {
        const rawTarget = req.headers["x-mio-target"];
        const targetStr = Array.isArray(rawTarget) ? rawTarget[0] : rawTarget;
        if (!targetStr || !/^https?:\/\//i.test(targetStr)) {
          res.statusCode = 400;
          res.setHeader("Content-Type", "application/json");
          res.end(JSON.stringify({ error: "Missing or invalid X-Mio-Target header" }));
          return;
        }

        const base = targetStr.replace(/\/+$/, "");
        const suffix = req.url || "/";
        let dest: URL;
        try {
          dest = new URL(base + suffix);
        } catch {
          res.statusCode = 400;
          res.end("Invalid proxy target URL");
          return;
        }

        const headers: Record<string, string | string[] | undefined> = { ...req.headers };
        delete headers.host;
        delete headers.origin;
        delete headers.referer;
        delete headers["x-mio-target"];
        headers.host = dest.host;

        const mod = dest.protocol === "https:" ? https : http;
        const upstream = mod.request(
          {
            protocol: dest.protocol,
            hostname: dest.hostname,
            port: dest.port || (dest.protocol === "https:" ? 443 : 80),
            path: `${dest.pathname}${dest.search}`,
            method: req.method,
            headers,
            // 兼容旧版 Ktor /media/content 同时携带 Content-Length 与 Transfer-Encoding: chunked
            insecureHTTPParser: true,
          },
          (upRes) => {
            res.statusCode = upRes.statusCode ?? 502;
            // RFC 9112 §6.3：若上游同时返回 Transfer-Encoding 与 Content-Length，代理必须移除 Content-Length 防止浏览器拒收
            const hasTransferEncoding = Boolean(upRes.headers["transfer-encoding"]);
            for (const [k, v] of Object.entries(upRes.headers)) {
              if (v === undefined) continue;
              if (hasTransferEncoding && k.toLowerCase() === "content-length") continue;
              res.setHeader(k, v);
            }
            // SSE 帧立即冲刷，禁止 Node 缓冲
            if (String(upRes.headers["content-type"] || "").includes("text/event-stream")) {
              res.flushHeaders();
            }
            upRes.pipe(res);
          },
        );

        upstream.on("error", (err) => {
          if (!res.headersSent) {
            res.statusCode = 502;
            res.setHeader("Content-Type", "application/json");
          }
          res.end(JSON.stringify({ error: `Proxy upstream error: ${err.message}` }));
        });

        res.on("close", () => {
          if (!res.writableEnded) upstream.destroy();
        });
        req.pipe(upstream);
      });
    },
  };
}

/**
 * 构建期裁剪 `@streamdown/code` 间接引入的 Shiki 全量语法包（242 → 48 种常用语言）、65 套主题（→ 2 套）与未使用 WASM。
 */
function mioSlimShikiPlugin(): Plugin {
  return {
    name: "mio-slim-shiki",
    enforce: "pre",
    transform(code, id) {
      const norm = id.replace(/\\/g, "/");
      if (!norm.includes("/shiki/dist/")) return null;
      if (/\/shiki\/dist\/themes\.mjs$/.test(norm)) {
        const next = filterShikiInfoArray(code, "bundledThemesInfo", SHIKI_ALLOWED_THEMES);
        return next === code ? null : { code: next, map: null };
      }
      if (/\/shiki\/dist\/langs-bundle-full[^/]*\.mjs$/.test(norm)) {
        const next = filterShikiInfoArray(code, "bundledLanguagesInfo", SHIKI_ALLOWED_LANGS);
        return next === code ? null : { code: next, map: null };
      }
      if (/\/shiki\/dist\/bundle-full\.mjs$/.test(norm)) {
        const next = stripUnusedOnigurumaWasm(code);
        return next === code ? null : { code: next, map: null };
      }
      return null;
    },
  };
}

const EMPTY_DEV_STYLE_PACKS_VIRTUAL_ID = "\0mio-empty-dev-style-packs";

/**
 * 构建期物理裁剪开发试金石风格包（`apply: "build"`、`enforce: "pre"`）：
 * 拦截任何解析到 `designsystem/theme/packs/dev`（含 `@/designsystem/theme/packs/dev` 与相对路径 `./packs/dev`）
 * 的模块请求并返回空虚拟模块，与 `__MIO_DEV_STYLE_PACKS__ === false` 死代码消除构成双保险。
 */
function mioStripDevStylePacksPlugin(): Plugin {
  return {
    name: "mio-strip-dev-style-packs",
    apply: "build",
    enforce: "pre",
    resolveId(source, importer) {
      const normSource = source.replace(/\\/g, "/");
      if (
        normSource === "@/designsystem/theme/packs/dev" ||
        normSource.startsWith("@/designsystem/theme/packs/dev/") ||
        /(?:^|\/)designsystem\/theme\/packs\/dev(?:\/|$|\.)/.test(normSource)
      ) {
        return EMPTY_DEV_STYLE_PACKS_VIRTUAL_ID;
      }
      if (importer && normSource.startsWith(".")) {
        const cleanImporter = importer.split("?")[0];
        const resolved = path.resolve(path.dirname(cleanImporter), normSource).replace(/\\/g, "/");
        if (/(?:^|\/)src\/designsystem\/theme\/packs\/dev(?:\/|$|\.)/.test(resolved)) {
          return EMPTY_DEV_STYLE_PACKS_VIRTUAL_ID;
        }
      }
      return null;
    },
    load(id) {
      if (id === EMPTY_DEV_STYLE_PACKS_VIRTUAL_ID) {
        return [
          "export const DEV_STYLE_PACKS = Object.freeze([]);",
          "export function registerDevStylePacks() { return []; }",
          "export function unregisterDevStylePacks() {}",
          "",
        ].join("\n");
      }
      return null;
    },
  };
}

export default defineConfig(({ command }) => ({
  define: {
    __MIO_APP_VERSION__: JSON.stringify(DESKTOP_PKG_VERSION),
    __MIO_DEV_STYLE_PACKS__: JSON.stringify(command === "serve"),
  },
  plugins: [
    react(),
    tailwindcss(),
    mioBrandSpritePlugin(),
    mioDevProxyPlugin(),
    mioSlimShikiPlugin(),
    mioStripDevStylePacksPlugin(),
  ],
  resolve: {
    alias: {
      "@": path.resolve(__dirname, "./src"),
    },
  },
  build: {
    rollupOptions: {
      output: {
        // 将高稳定第三方依赖与业务代码拆离：每次更新 UI 时核心 vendor 哈希不变，保活 WebView2 V8 字节码编译缓存
        manualChunks(id) {
          if (!id.includes("node_modules")) return undefined;
          const norm = id.replace(/\\/g, "/");
          if (/\/node_modules\/(react|react-dom|scheduler|zustand)\//.test(norm)) {
            return "vendor-react";
          }
          if (/\/node_modules\/lucide-react\//.test(norm)) {
            return "vendor-icons";
          }
          if (/\/node_modules\/katex\//.test(norm)) {
            return "vendor-katex";
          }
          if (
            /\/node_modules\/(@tanstack|fflate|@material\/material-color-utilities|@tauri-apps)\//.test(
              norm,
            )
          ) {
            return "vendor-core";
          }
          if (
            /\/node_modules\/(streamdown|@streamdown\/(code|math|mermaid)|remark-|rehype-|unified|mdast-|hast-|micromark)/.test(
              norm,
            )
          ) {
            return "vendor-markdown";
          }
          return undefined;
        },
      },
    },
  },
  clearScreen: false,
  server: {
    port: 1420,
    strictPort: true,
    host: host || false,
    hmr: host
      ? {
          protocol: "ws",
          host,
          port: 1421,
        }
      : undefined,
    watch: {
      ignored: ["**/src-tauri/**", "**/out/**"],
    },
  },
}));
