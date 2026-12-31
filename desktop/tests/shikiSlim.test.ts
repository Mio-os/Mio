import { describe, expect, it } from "vitest";
import {
  filterShikiInfoArray,
  SHIKI_ALLOWED_LANGS,
  SHIKI_ALLOWED_THEMES,
  stripUnusedOnigurumaWasm,
} from "@/shared/render/shikiSlim";

describe("shikiSlim", () => {
  it("keeps curated languages and drops obscure grammars like emacs-lisp and wolfram", () => {
    const sample = `const bundledLanguagesInfo = [
\t{
\t\t"id": "emacs-lisp",
\t\t"name": "Emacs Lisp",
\t\t"import": (() => import("@shikijs/langs/emacs-lisp"))
\t},
\t{
\t\t"id": "rust",
\t\t"name": "Rust",
\t\t"aliases": ["rs"],
\t\t"import": (() => import("@shikijs/langs/rust"))
\t},
\t{
\t\t"id": "wolfram",
\t\t"name": "Wolfram",
\t\t"import": (() => import("@shikijs/langs/wolfram"))
\t},
\t{
\t\t"id": "typescript",
\t\t"name": "TypeScript",
\t\t"aliases": ["ts"],
\t\t"import": (() => import("@shikijs/langs/typescript"))
\t}
];
export { bundledLanguagesInfo as i };`;

    const out = filterShikiInfoArray(sample, "bundledLanguagesInfo", SHIKI_ALLOWED_LANGS);
    expect(out).toContain('"id": "rust"');
    expect(out).toContain('"id": "typescript"');
    expect(out).toContain("export { bundledLanguagesInfo as i };");
    expect(out).not.toContain("emacs-lisp");
    expect(out).not.toContain("wolfram");
  });

  it("keeps only github-light and github-dark themes and preserves original on unmatched format", () => {
    const themesSample = `const bundledThemesInfo = [
\t{
\t\t"id": "github-dark",
\t\t"type": "dark",
\t\t"import": (() => import("@shikijs/themes/github-dark"))
\t},
\t{
\t\t"id": "tokyo-night",
\t\t"type": "dark",
\t\t"import": (() => import("@shikijs/themes/tokyo-night"))
\t},
\t{
\t\t"id": "github-light",
\t\t"type": "light",
\t\t"import": (() => import("@shikijs/themes/github-light"))
\t}
];`;
    const out = filterShikiInfoArray(themesSample, "bundledThemesInfo", SHIKI_ALLOWED_THEMES);
    expect(out).toContain("github-dark");
    expect(out).toContain("github-light");
    expect(out).not.toContain("tokyo-night");

    // 反例：上游格式不匹配时安全回退原文，绝不静默截成空数组
    const unknown = "export const somethingElse = [];";
    expect(filterShikiInfoArray(unknown, "bundledThemesInfo", SHIKI_ALLOWED_THEMES)).toBe(unknown);
  });

  it("strips unused shiki/wasm oniguruma loader from bundle-full", () => {
    const sample = `import "./rolldown-runtime.mjs";
import { t as engine_oniguruma_exports } from "./engine-oniguruma.mjs";
const createHighlighter = createBundledHighlighter({
\tlangs: bundledLanguages,
\tthemes: bundledThemes,
\tengine: () => (0, engine_oniguruma_exports.createOnigurumaEngine)(import("shiki/wasm"))
});`;
    const out = stripUnusedOnigurumaWasm(sample);
    expect(out).not.toContain('import("shiki/wasm")');
    expect(out).not.toContain("engine_oniguruma_exports");
    expect(out).toContain("Mio desktop uses JS regex engine");
  });
});
