/**
 * 构建期 Shiki 语法包与主题裁剪器（供 `vite.config.ts` 的 `mioSlimShikiPlugin` 使用）：
 * - `@streamdown/code` 默认从 `shiki` 全量入口导入全部 242 种语言、65 套主题与未使用的 Oniguruma WASM，
 *   导致 `desktop/dist` 凭空多出 ~9.5 MB 的生僻语言块（如 `emacs-lisp` 790 KB、`wolfram` 262 KB）打包进 `Mio.exe`；
 * - 裁剪为 48 种常用开发语言 + 仅保留 `github-light` / `github-dark` 双主题 + 剔除未使用的 `shiki/wasm`，
 *   未收录的生僻语言由 `@streamdown/code` 自动优雅降级为纯文本代码块，零报错。
 */

export const SHIKI_ALLOWED_THEMES = new Set<string>(["github-light", "github-dark"]);

export const SHIKI_ALLOWED_LANGS = new Set<string>([
  "bat",
  "c",
  "cmake",
  "cpp",
  "csharp",
  "css",
  "csv",
  "dart",
  "diff",
  "docker",
  "go",
  "graphql",
  "groovy",
  "html",
  "http",
  "ini",
  "java",
  "javascript",
  "json",
  "jsonc",
  "jsx",
  "kotlin",
  "log",
  "lua",
  "make",
  "markdown",
  "mdx",
  "nginx",
  "php",
  "powershell",
  "proto",
  "python",
  "regexp",
  "ruby",
  "rust",
  "scss",
  "shellscript",
  "shellsession",
  "sql",
  "svelte",
  "swift",
  "toml",
  "tsx",
  "typescript",
  "vue",
  "xml",
  "yaml",
  "zig",
]);

const ENTRY_BLOCK_RE = /\t\{\s*"id":\s*"([^"]+)"[\s\S]*?\n\t\}/g;

/**
 * 过滤 Shiki 模块内 `const <arrayName> = [ ... ];` 的条目，仅保留白名单 ID。
 * 若上游 Shiki 产物格式变更导致未命中任何有效条目，则原样返回避免构建静默产出空表。
 */
export function filterShikiInfoArray(
  code: string,
  arrayName: string,
  allowedIds: ReadonlySet<string>,
): string {
  const decl = `const ${arrayName} = [`;
  const start = code.indexOf(decl);
  if (start < 0) return code;
  const endMarker = "\n];";
  const end = code.indexOf(endMarker, start + decl.length);
  if (end < 0) return code;

  const body = code.slice(start + decl.length, end);
  const kept: string[] = [];
  for (const match of body.matchAll(ENTRY_BLOCK_RE)) {
    const id = match[1];
    if (id && allowedIds.has(id)) {
      kept.push(match[0]);
    }
  }
  if (kept.length === 0) return code;
  return `${code.slice(0, start + decl.length)}\n${kept.join(",\n")}${code.slice(end)}`;
}

/**
 * `@streamdown/code` 显式使用 `createJavaScriptRegexEngine`，不会调用 Oniguruma WASM；
 * 移除 `bundle-full.mjs` 中的 `import("shiki/wasm")` 默认引擎回落，便于 Rollup 整块 tree-shake 掉 ~212 KB WASM 块。
 */
export function stripUnusedOnigurumaWasm(code: string): string {
  if (!code.includes('import("shiki/wasm")')) return code;
  return code
    .replace(/^import \{[^}]*engine_oniguruma_exports[^}]*\} from "[^"]+";\r?\n/m, "")
    .replace(
      /engine:\s*\(\)\s*=>\s*\([^)]*createOnigurumaEngine\)\(import\("shiki\/wasm"\)\)/,
      'engine: () => Promise.reject(new Error("Mio desktop uses JS regex engine"))',
    );
}
