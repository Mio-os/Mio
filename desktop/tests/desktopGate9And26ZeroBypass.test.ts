import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { describe, expect, it } from "vitest";
// @ts-expect-error ESM 门禁脚本无 .d.ts
import { runDesktopGates } from "../scripts/check-gates.mjs";
// @ts-expect-error ESM 扫描脚本无 .d.ts
import { scanStylePurityForFile } from "../scripts/stylePurityScanner.mjs";

function withTempSrc(
  files: Record<string, string>,
  fn: (dirs: { srcDir: string; baselineFilePath: string }) => void,
) {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), "mio-gate9-26-"));
  const srcDir = path.join(root, "src");
  const baselineFilePath = path.join(root, "non-existent-baseline.json");
  fs.mkdirSync(srcDir, { recursive: true });
  try {
    for (const [rel, content] of Object.entries(files)) {
      const full = path.join(srcDir, rel);
      fs.mkdirSync(path.dirname(full), { recursive: true });
      fs.writeFileSync(full, content, "utf8");
    }
    fn({ srcDir, baselineFilePath });
  } finally {
    fs.rmSync(root, { recursive: true, force: true });
  }
}

describe("Wave 4 T15: Gate #9 全格式色彩 & CSS 扫描 + Gate #26 裸 <textarea>/<select> AST 拦截", () => {
  it("Gate #9 负向反例：拦截 3/4/8 位 hex、rgba/hsl/oklch、Tailwind 色板/黑白工具类与非 packs/ CSS 硬编码色彩", () => {
    withTempSrc(
      {
        "features/demo/BadHex3.tsx": `export const A = () => <div data-c="#fff" data-d="#abc8" data-e="#11223344" />;`,
        "features/demo/BadFunc.tsx": `export const B = () => <div style={{ color: "rgba(255, 255, 255, 0.5)", background: "hsl(0, 0%, 100%)", borderColor: "oklch(0.7 0.1 200)", outlineColor: "oklab(0.5 0.1 -0.1)" }} />;`,
        "features/demo/BadTailwind.tsx": `export const C = () => <div className="bg-zinc-900 text-slate-400 bg-black text-black from-blue-500 divide-slate-200" />;`,
        "features/chat/builtInMioPack.ts": `export const SPOOF = "#123456";`,
        "designsystem/core/styles/swatchDeck.css": `.mio-swatch-card { border-color: rgba(255, 255, 255, 0.2); }`,
        "features/demo/bad.css": `.demo-box { color: #fff; }`,
      },
      ({ srcDir, baselineFilePath }) => {
        const { results } = runDesktopGates({ srcDir, baselineFilePath }) as {
          ok: boolean;
          results: Record<string, string[]>;
        };
        expect(results.hardcodedColorLeaks).toContain("features/demo/BadHex3.tsx");
        expect(results.hardcodedColorLeaks).toContain("features/demo/BadFunc.tsx");
        expect(results.hardcodedColorLeaks).toContain("features/demo/BadTailwind.tsx");
        expect(results.hardcodedColorLeaks).toContain("features/chat/builtInMioPack.ts");
        expect(results.hardcodedColorLeaks).toContain("designsystem/core/styles/swatchDeck.css");
        expect(results.hardcodedColorLeaks).toContain("features/demo/bad.css");
      },
    );
  });

  it("Gate #9 正向防误报：放行 packs CSS、color/、gradients.ts、styleKitCssCompiler.ts、surfaceLighting.ts 与 HTML 字符实体", () => {
    withTempSrc(
      {
        "designsystem/packs/custom/custom.css": `:root[data-style-kit="custom"][data-mode="dark"] { --mio-canvas-bg: #111; }`,
        "designsystem/color/presets.ts": `export const PRESET = { hex: "#fff", fn: "rgba(0, 0, 0, 0.2)" };`,
        "designsystem/core/styleKitCssCompiler.ts": `export const PIN = "rgba(0, 0, 0, 0.14)";`,
        "designsystem/core/surfaceLighting.ts": `export const LIGHT = "rgba(255, 255, 255, 0.5)";`,
        "designsystem/core/gradients.ts": `export const GRAD = "#123456";`,
        "features/demo/HtmlEntity.tsx": `export const Check = () => <span>&#x2713;</span>;`,
      },
      ({ srcDir, baselineFilePath }) => {
        const { results } = runDesktopGates({ srcDir, baselineFilePath }) as {
          ok: boolean;
          results: Record<string, string[]>;
        };
        expect(results.hardcodedColorLeaks).toEqual([]);
      },
    );
  });

  it("Gate #26 AST 拦截业务侧裸 <textarea> 与 <select>，放行 FormControls.tsx 底座", () => {
    const badTextareaHits = scanStylePurityForFile(
      "features/chat/BadComposer.tsx",
      `export function BadComposer() { return <textarea rows={2} />; }`,
    ) as string[];
    expect(badTextareaHits.some((h) => h.includes("[raw-textarea]"))).toBe(true);

    const badSelectHits = scanStylePurityForFile(
      "features/settings/BadSelect.tsx",
      `export function BadSelect() { return <select><option>A</option></select>; }`,
    ) as string[];
    expect(badSelectHits.some((h) => h.includes("[raw-select]"))).toBe(true);

    const allowedTextareaHits = scanStylePurityForFile(
      "designsystem/components/FormControls.tsx",
      `export function Controls() { return (<><textarea className="mio-field" /><input type="checkbox" /><input type="range" /></>); }`,
    ) as string[];
    expect(allowedTextareaHits).toEqual([]);

    const badCheckboxHits = scanStylePurityForFile(
      "features/chat/Foo.tsx",
      `export function Foo() { return <><input type="checkbox" /><input type="range" /></>; }`,
    ) as string[];
    expect(badCheckboxHits.some((h) => h.includes("[raw-text-input]") && h.includes("checkbox"))).toBe(true);
    expect(badCheckboxHits.some((h) => h.includes("[raw-text-input]") && h.includes("range"))).toBe(true);

    withTempSrc(
      {
        "features/chat/BadComposer.tsx": `export function BadComposer() { return <textarea rows={2} />; }`,
        "features/settings/BadSelect.tsx": `export function BadSelect() { return <select><option>A</option></select>; }`,
        "features/chat/Foo.tsx": `export const F = () => { const id = "mio_m3e"; return <><input type="checkbox" /><input type="range" /><span>{id}</span></>; };`,
      },
      ({ srcDir, baselineFilePath }) => {
        const { results } = runDesktopGates({ srcDir, baselineFilePath }) as {
          ok: boolean;
          results: Record<string, string[]>;
        };
        expect(results.stylePurityLeaks.some((h) => h.includes("BadComposer.tsx") && h.includes("[raw-textarea]"))).toBe(true);
        expect(results.stylePurityLeaks.some((h) => h.includes("BadSelect.tsx") && h.includes("[raw-select]"))).toBe(true);
        expect(results.stylePurityLeaks.some((h) => h.includes("Foo.tsx") && h.includes("[raw-text-input]"))).toBe(true);
        expect(results.styleSocketLeaks.some((h) => h.includes("Foo.tsx") && h.includes("mio_m3e"))).toBe(true);
      },
    );
  });

  it("全仓真入口回归：当前 desktop/src 运行 runDesktopGates() 严格通过", () => {
    const { ok, results } = runDesktopGates() as {
      ok: boolean;
      results: Record<string, string[]>;
    };
    expect(results.hardcodedColorLeaks).toEqual([]);
    expect(results.stylePurityLeaks).toEqual([]);
    expect(ok).toBe(true);
  }, 30_000);
});
