import { execFileSync } from "node:child_process";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { describe, expect, it } from "vitest";
import * as gates from "../scripts/check-gates.mjs";

const desktopRoot = path.resolve(__dirname, "..");
const srcRoot = path.join(desktopRoot, "src");
const baselinePath = path.join(desktopRoot, "scripts/style-pack-baseline.json");

type GateExports = typeof gates & {
  KIT_PURE_ROOT_SELECTOR_RE?: RegExp;
  isPackOrKitCss?: (rel: string) => boolean;
  scanStylePurityForFile?: (rel: string, content: string) => string[];
  findDevPackIsolationLeaks?: (rel: string, rawText: string) => string[];
  findColorAndStyleTierLeaks?: (rel: string, rawText: string) => string[];
  findForbiddenLegacyFilesOnDisk?: (srcDir: string) => string[];
  checkNoLegacyStylePackBaseline?: (baselineFilePath?: string) => string[];
  runDesktopGates?: (options?: {
    srcDir?: string;
    baselineFilePath?: string;
  }) => {
    ok: boolean;
    results: Record<string, string[]>;
  };
};

const gateApi = gates as GateExports;

function withTempWorkspace(
  setup: (dirs: { root: string; srcDir: string; baselineFile: string }) => void,
  fn: (dirs: { root: string; srcDir: string; baselineFile: string }) => void,
) {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), "mio-gates-t08-"));
  const srcDir = path.join(root, "src");
  const baselineFile = path.join(root, "style-pack-baseline.json");
  fs.mkdirSync(srcDir, { recursive: true });
  try {
    setup({ root, srcDir, baselineFile });
    fn({ root, srcDir, baselineFile });
  } finally {
    fs.rmSync(root, { recursive: true, force: true });
  }
}

describe("T08 + T-G04: Desktop 28 条全仓零容忍门禁封口 + 三层色彩/风格隔离 + 退役路径防复辟 + Release 裁剪守门", () => {
  it("Gate #9 & #23b 校准：仅 designsystem/packs/**/*.css 归类纯引脚表（theme/ 与 kits/ 已清退），拦截非法非变量尺寸", () => {
    expect(typeof gateApi.isPackOrKitCss).toBe("function");
    expect(gateApi.isPackOrKitCss!("designsystem/packs/neumorphism/neumorphism.css")).toBe(true);
    expect(gateApi.isPackOrKitCss!("designsystem/packs/liquid_glass/liquidGlass.css")).toBe(true);
    expect(gateApi.isPackOrKitCss!("designsystem\\packs\\custom\\custom.css")).toBe(true);
    expect(gateApi.isPackOrKitCss!("designsystem/theme/packs/custom/custom.css")).toBe(false);
    expect(gateApi.isPackOrKitCss!("designsystem/theme/kits/mio-fluid.css")).toBe(false);
    expect(gateApi.isPackOrKitCss!("designsystem/core/styles/surfaces.css")).toBe(false);
    expect(gateApi.isPackOrKitCss!("designsystem/packs/fluid/index.ts")).toBe(false);

    expect(
      gates.findCssHardcodedSizes(
        ':root[data-style-kit="custom"][data-mode="dark"] { --mio-radius-md: 12px; }',
        { allowPrivateVars: false },
      ),
    ).toEqual([]);
    expect(
      gates.findCssHardcodedSizes(':root[data-style-kit="custom"] { padding: 12px; }', {
        allowPrivateVars: false,
      }).length,
    ).toBeGreaterThan(0);
    expect(
      gates.findCssHardcodedSizes(':root[data-style-kit="custom"] { --_private: 12px; }', {
        allowPrivateVars: false,
      }).length,
    ).toBeGreaterThan(0);
  });

  it("Gate #24a：designsystem/packs/**/*.css 放行明暗双态 :root 选择器，严拦非 :root / 嵌套 / @import / 非引脚声明", () => {
    const validSelectors = [
      ':root { --mio-density: 1; }',
      ':root[data-style-kit="custom"] { --mio-density: 1; }',
      ':root[data-style-kit="custom"][data-mode="light"] { --mio-canvas-bg: #fff; }',
      ':root[data-style-kit="custom"][data-mode="dark"] { --mio-canvas-bg: #000; }',
      ':root[data-mode="light"][data-style-kit="custom"] { --mio-canvas-bg: #fff; }',
      ':root[data-mode="dark"][data-style-kit="custom"] { --mio-canvas-bg: #000; }',
      `:root[data-style-kit="custom"],
       :root[data-style-kit="custom"][data-mode="light"],
       :root[data-style-kit="custom"][data-mode="dark"] { --mio-modal-bg: var(--mio-surface); }`,
    ];

    for (const css of validSelectors) {
      expect(
        gates.findDesktopStyleSocketLeaks("designsystem/packs/custom/custom.css", css),
        `packs CSS 合法明暗选择器被误杀: ${css}`,
      ).toEqual([]);
    }

    const forbiddenPackCss = [
      ".mio-btn-primary { color: red; }",
      ':root[data-style-kit="custom"] .mio-btn-primary { color: red; }',
      ':root[data-mode="dark"] { --mio-canvas-bg: #000; }',
      ':root[data-style-kit="custom"][data-mode="sepia"] { --mio-canvas-bg: #fff; }',
      ':root[data-style-kit="custom"] { --mio-density: 1; .mio-btn-primary { color: red; } }',
      ':root[data-style-kit="custom"] { color: red; }',
      ':root[data-style-kit="custom"] { --_private: 12px; }',
      '@import "./evil.css";\n:root[data-style-kit="custom"] { --mio-density: 1; }',
    ];

    for (const css of forbiddenPackCss) {
      expect(
        gates.findDesktopStyleSocketLeaks("designsystem/packs/custom/custom.css", css).length,
        `packs CSS 漏放非法选择器: ${css}`,
      ).toBeGreaterThan(0);
    }
  });

  it("Gate #24b：核心层 designsystem/core/（已撤除 BuiltinStylePackId/DEFAULT_STYLE_PACK_ID 豁免）与非 pack CSS 严禁具体风格泄漏", () => {
    const strictCoreFiles = [
      "designsystem/core/stylePack.ts",
      "designsystem/core/stylePackApplier.ts",
      "designsystem/core/styleKitCssCompiler.ts",
      "designsystem/core/stylePackContext.tsx",
      "designsystem/core/surfaceEngine.ts",
      "designsystem/core/styleTuning.ts",
      "designsystem/core/devStylePackBridge.ts",
      "designsystem/core/stylePackRegistry.ts",
      "designsystem/core/colorCatalog.ts",
      "designsystem/core/stylePackValidation.ts",
      "designsystem/core/styleColorValidation.ts",
    ];

    const poisonedSnippets = [
      'const bg = "var(--mio-neu-base)";',
      'const border = "var(--mio-lg-glass-border)";',
      'const cls = "mio-neu-ctrl";',
      'const cls = "mio-lg-island";',
      'if (id === "mio_neumorphism") return true;',
      'if (id === `mio_neumorphism`) return true;',
      'if (id === "mio_liquid_glass") return true;',
      'export const DEFAULT_STYLE_PACK_ID = "mio_fluid";',
      'export type BuiltinStylePackId = "mio_fluid" | "mio_neumorphism";',
      'if (recipe.baseKind === "monolith") return null;',
      'if ("monolith" === recipe.baseKind) return null;',
      'const a = "x/*"; const leak = "mio_neumorphism"; const b = "*/y";',
      "type Bad = ControlSkin;",
      "type Bad = SurfaceBaseKind;",
      "type Bad = CanvasThemeMode;",
    ];

    for (const file of strictCoreFiles) {
      for (const snippet of poisonedSnippets) {
        expect(
          gates.findDesktopStyleSocketLeaks(file, snippet).length,
          `核心文件 ${file} 漏放违规: ${snippet}`,
        ).toBeGreaterThan(0);
      }
    }

    for (const cssFile of [
      "designsystem/core/styles/surfaces.css",
      "designsystem/core/styles/controls.css",
      "designsystem/core/styles/controlSockets.css",
      "designsystem/core/styles/base.css",
    ]) {
      expect(
        gates.findDesktopStyleSocketLeaks(cssFile, ".x { background: var(--mio-neu-base); }")
          .length,
      ).toBeGreaterThan(0);
      expect(
        gates.findDesktopStyleSocketLeaks(cssFile, ".x { border-color: var(--mio-lg-sep); }")
          .length,
      ).toBeGreaterThan(0);
      expect(
        gates.findDesktopStyleSocketLeaks(cssFile, ".mio_fluid { opacity: 1; }").length,
      ).toBeGreaterThan(0);
      expect(
        gates.findDesktopStyleSocketLeaks(
          cssFile,
          ':root[data-style-kit="mio_neumorphism"] .x { color: red; }',
        ).length,
      ).toBeGreaterThan(0);
    }

    for (const cleanRel of [
      "designsystem/core/stylePack.ts",
      "designsystem/core/stylePackApplier.ts",
      "designsystem/core/styleKitCssCompiler.ts",
      "designsystem/core/stylePackContext.tsx",
      "designsystem/core/surfaceEngine.ts",
      "designsystem/core/styleTuning.ts",
      "designsystem/core/devStylePackBridge.ts",
      "designsystem/core/stylePackRegistry.ts",
      "designsystem/core/colorCatalog.ts",
      "designsystem/core/stylePackValidation.ts",
      "designsystem/core/styleColorValidation.ts",
      "designsystem/core/styles/tokens.css",
      "designsystem/core/styles/base.css",
      "designsystem/core/styles/surfaces.css",
      "designsystem/core/styles/lockscreen.css",
    ]) {
      const content = fs.readFileSync(path.join(srcRoot, cleanRel), "utf8");
      expect(
        gates.findDesktopStyleSocketLeaks(cleanRel, content),
        `合法核心文件 ${cleanRel} 被误报`,
      ).toEqual([]);
    }
  });

  it("T08-5 & Gate #24c–d：拦截基础组件类名正则、TSX 魔法 z-index 与 CSS 硬编码 z-index（放行 0/1/auto/inherit/initial/var(--mio-z-*)）", () => {
    expect(
      gates.findDesktopStyleSocketLeaks(
        "designsystem/components/buttonBase.tsx",
        "const HAS_RADIUS_CLS_RE = /\\brounded-/;",
      ).length,
    ).toBeGreaterThan(0);
    expect(
      gates.findDesktopStyleSocketLeaks(
        "designsystem/components/Button.tsx",
        "const skip = /\\bh-/.test(className);",
      ).length,
    ).toBeGreaterThan(0);
    expect(
      gates.findDesktopStyleSocketLeaks(
        "designsystem/components/EntityIcon.tsx",
        "const isImageUrl = /^(https?:\\/\\/|data:image\\/)/i.test(imgSrc);",
      ),
    ).toEqual([]);

    for (const [rel, badZ] of [
      ["designsystem\\components\\BadOverlay.tsx", '<div className="fixed inset-0 z-50" />'],
      ["designsystem/components/BadOverlay.tsx", '<div className="fixed z-[45] !z-20 -z-10" />'],
      ["designsystem/components/BadOverlay.tsx", "<div style={{ zIndex: 50 }} />"],
      ["designsystem/components/BadOverlay.tsx", 'el.style.zIndex = "42";'],
      ["features/chat/BadChatBanner.tsx", '<div className="absolute z-20" />'],
      ["shell/BadShellDrawer.tsx", "<div style={{ zIndex: 30 }} />"],
      ["features/chat/BadCastZ.tsx", "<div style={{ zIndex: 99 as number }} />"],
      ["features/chat/BadCastImport.tsx", 'export const f = () => import("@/designsystem/theme/styleKits" as string);'],
    ] as const) {
      expect(
        gates.findDesktopStyleSocketLeaks(rel, badZ).length,
        `Gate #24 漏放 TSX 魔法 z-index (${rel}): ${badZ}`,
      ).toBeGreaterThan(0);
    }

    expect(
      gates.findDesktopStyleSocketLeaks(
        "designsystem/core/layers.ts",
        'export const Z_CLASS = { content: "z-10", popover: "z-[45]", modal: "z-50" };',
      ),
    ).toEqual([]);
    expect(
      gates.findDesktopStyleSocketLeaks(
        "designsystem/components/GoodOverlay.tsx",
        'import { Z_CLASS, Z_LAYER } from "../core/layers"; export const A = () => <div style={{ zIndex: Z_LAYER.toast + 10 }} className={`z-0 ${Z_CLASS.floating}`} />;',
      ),
    ).toEqual([]);

    // T08-5：CSS 硬编码魔法 z-index 必红（含省略分号、!important、带回退值的 var()、负值）
    for (const badCss of [
      ".mio-pop { z-index: 12; }",
      ".mio-modal { z-index: 50 }",
      ".mio-top { z-index: 999 !important; }",
      ".mio-neg { z-index: -1; }",
      ".mio-fallback { z-index: var(--mio-z-content, 10); }",
      "@keyframes bump { to { z-index: 25; } }",
    ]) {
      expect(
        gates.findDesktopStyleSocketLeaks("designsystem/core/styles/overlays.css", badCss).length,
        `Gate #24 漏放 CSS 魔法 z-index: ${badCss}`,
      ).toBeGreaterThan(0);
    }

    // 正例：0 / 1 / auto / inherit / initial / var(--mio-z-*)、注释内 z-index、tokens.css 自定义变量声明全部放行
    const goodZCss = `
      /* z-index: 9999; 注释内不误报 */
      :root { --mio-z-modal: 50; --mio-z-content: 10; }
      .a { z-index: 0; }
      .b { z-index: 1; }
      .c { z-index: auto; }
      .d { z-index: inherit; }
      .e { z-index: initial; }
      .f { z-index: var(--mio-z-content); }
      .g { z-index: var(--mio-z-frame) !important; }
      .h::before { content: "z-index: 99"; }
    `;
    expect(
      gates.findDesktopStyleSocketLeaks("designsystem/core/styles/tokens.css", goodZCss),
    ).toEqual([]);
  });

  it("T08-1 / T08-2 / T08-3 / T08-4：shared/ 违规、<Surface as='button'>、裸 rounded（shape='rounded' 零误报）与裸 shadow-* 精确守门", () => {
    expect(typeof gateApi.scanStylePurityForFile).toBe("function");

    // T08-1：shared/Foo.tsx 含 border / rounded-full / <button> 必报红
    const sharedBad = `
      export function Foo() {
        return (
          <div className="border rounded-full">
            <button type="button">click</button>
          </div>
        );
      }
    `;
    const sharedHits = gateApi.scanStylePurityForFile!("shared/Foo.tsx", sharedBad);
    expect(sharedHits.some((h) => h.includes("[border]"))).toBe(true);
    expect(sharedHits.some((h) => h.includes("[rounded-full]"))).toBe(true);
    expect(sharedHits.some((h) => h.includes("[raw-button]"))).toBe(true);

    // T08-2：<Surface as="button">（含花括号表达式、模板字面量、三元分支、TS 类型断言）必报红，合法语义标签放行
    const surfaceBad = `
      export function BadSurfaces({ active }: { active: boolean }) {
        return (
          <>
            <Surface slot="card" as="button">a</Surface>
            <Surface slot="card" as={'button'} />
            <Surface slot="card" as={\`button\`} />
            <Surface slot="card" as={active ? "button" : "div"} />
            <Surface slot="card" as={"button" as SurfaceTag} />
            <Surface slot="card" as={"button" as never} />
          </>
        );
      }
    `;
    const surfaceHits = gateApi.scanStylePurityForFile!("features/tools/BadSurfaces.tsx", surfaceBad);
    expect(surfaceHits.filter((h) => h.includes("[surface-as-button]"))).toHaveLength(6);
    expect(
      gateApi.scanStylePurityForFile!(
        "features/chat/BadCastFont.tsx",
        'export const X = () => <div style={{ fontFamily: "Arial" as string }} />;',
      ).length,
    ).toBeGreaterThan(0);

    const surfaceGood = `
      export function GoodSurfaces() {
        return (
          <>
            <Surface slot="card" as="div">a</Surface>
            <Surface slot="panel" as="section">b</Surface>
            <Surface slot="inset" as={"header"}>c</Surface>
          </>
        );
      }
    `;
    expect(gateApi.scanStylePurityForFile!("features/tools/GoodSurfaces.tsx", surfaceGood)).toEqual(
      [],
    );

    // T08-3：裸 rounded 必报红，而 <IconButton shape="rounded" /> / shape={cond ? "pill" : "rounded"} / shape = "rounded" 零误报
    const roundedBad = `
      export function BadRounded() {
        return (
          <div>
            <div className="flex rounded items-center" />
            <div className="hover:rounded !rounded rounded-t" />
            <IconButton label="x" shape="rounded" className="rounded" />
          </div>
        );
      }
    `;
    const roundedHits = gateApi.scanStylePurityForFile!("shared/BadRounded.tsx", roundedBad);
    expect(roundedHits.filter((h) => h.includes("[bare-rounded]"))).toHaveLength(5);

    const roundedGood = `
      export function GoodRounded({ shape = "rounded", isChips = false }: { shape?: "rounded" | "pill"; isChips?: boolean }) {
        const helper = (shape = "rounded") => shape;
        const isRounded = shape === "rounded";
        return (
          <div className="rounded-mio-sm rounded-mio-pill rounded-none rounded-[var(--mio-radius-md)]">
            <IconButton label="a" shape="rounded" />
            <IconButton label="b" shape={"rounded"} />
            <ChoiceChip selected={isRounded} shape={isChips ? "pill" : "rounded"}>{helper(shape)}</ChoiceChip>
          </div>
        );
      }
    `;
    expect(gateApi.scanStylePurityForFile!("shared/GoodRounded.tsx", roundedGood)).toEqual([]);

    // T08-4：shadow / shadow-sm / shadow-md / shadow-lg / shadow-xl / shadow-2xl / shadow-inner / 透明度修饰符 / 任意非令牌阴影必红；shadow-none 与令牌阴影放行
    const shadowBad = `
      export function BadShadows() {
        return (
          <div className="shadow shadow-sm shadow-md hover:shadow-lg !shadow-xl shadow-2xl shadow-inner shadow-sm/50 shadow/20 shadow-[0_4px_12px_rgba(0,0,0,0.2)]" />
        );
      }
    `;
    const shadowHits = gateApi.scanStylePurityForFile!("features/tools/BadShadows.tsx", shadowBad);
    expect(shadowHits.filter((h) => h.includes("[raw-shadow]"))).toHaveLength(10);

    const shadowGood = `
      export function GoodShadows() {
        return (
          <div className="shadow-none disabled:shadow-none focus:shadow-none shadow-[var(--mio-shadow-card)] shadow-[var(--mio-shadow-control)]" />
        );
      }
    `;
    expect(gateApi.scanStylePurityForFile!("features/tools/GoodShadows.tsx", shadowGood)).toEqual(
      [],
    );

    // 测试文件与 __tests__ 目录自动跳过
    expect(
      gateApi.scanStylePurityForFile!(
        "features/tools/Foo.test.tsx",
        'export const X = () => <button className="rounded shadow-md border">ok</button>;',
      ),
    ).toEqual([]);
    expect(
      gateApi.scanStylePurityForFile!(
        "shared/__tests__/Foo.tsx",
        'export const X = () => <Surface as="button" className="rounded-full" />;',
      ),
    ).toEqual([]);

    // [raw-text-input]：业务层拦截可见裸文本 <input>，放行 file/color/hidden/checkbox/radio/range 及底层 FormControls/Select 底座
    const rawInputBad = `
      export function BadInputs({ show, dyn }: { show: boolean; dyn: string }) {
        return (
          <>
            <input type="text" />
            <input placeholder="搜索" />
            <input type="password" />
            <input type={"search"} />
            <input type={show ? "file" : "text"} />
            <input type={dyn} />
          </>
        );
      }
    `;
    for (const rel of ["features/chat/BadInputs.tsx", "shared/BadInputs.tsx", "shell/BadInputs.tsx"]) {
      const inputHits = gateApi.scanStylePurityForFile!(rel, rawInputBad);
      expect(
        inputHits.filter((h) => h.includes("[raw-text-input]")),
        `${rel} 漏拦可见裸文本 <input>`,
      ).toHaveLength(6);
    }

    const rawInputGood = `
      export function GoodInputs({ pickColor }: { pickColor: boolean }) {
        return (
          <>
            <input type="file" />
            <input type="color" />
            <input type="hidden" />
            <input type={pickColor ? "color" : "file"} />
          </>
        );
      }
    `;
    expect(gateApi.scanStylePurityForFile!("features/settings/GoodInputs.tsx", rawInputGood)).toEqual([]);
    expect(
      gateApi.scanStylePurityForFile!(
        "features/settings/BadControls.tsx",
        '<><input type="checkbox" /><input type="radio" /><input type="range" /></>',
      ).filter((h) => h.includes("[raw-text-input]")),
    ).toHaveLength(3);
    expect(
      gateApi.scanStylePurityForFile!("designsystem/components/formInputBase.tsx", 'export const NativeInput = () => <input type="text" />;'),
    ).toEqual([]);
    for (const [rel, code] of [
      ["designsystem/components/FormControls.tsx", 'export const TextInput = () => <input type="text" />;'],
      ["designsystem/components/Select.tsx", 'export const SearchBox = () => <input placeholder="筛选" />;'],
    ] as const) {
      expect(gateApi.scanStylePurityForFile!(rel, code).some((h) => h.includes("[raw-text-input]"))).toBe(true);
    }
  });

  it("Gate #26 6 维综合反安慰剂：全变体前缀、撇号、内联动效/字体、混挂 mio-pressable 与 CSS 动效/字体/边框", () => {
    const poisonedTsx = `
      export function PoisonedChatCard() {
        const node = document.createElement("div");
        node.style.transition = "height 180ms cubic-bezier(0.2, 0.8, 0.2, 1)";
        node.style.animationDuration = "120ms";
        node.style.fontFamily = \`\${"Times"}\`;
        return (
          <section>
            <p>Don't break AST parsing on apostrophes!</p>
            <div
              style={{
                transition: "opacity 200ms ease",
                transitionDuration: \`\${160}ms\`,
                transitionTimingFunction: "ease-out",
                transitionDelay: "0.1s",
                animation: "fade-in 300ms ease",
                animationDuration: "250ms",
                animationTimingFunction: "cubic-bezier(0.2, 0.8, 0.2, 1)",
                animationDelay: "50ms",
                fontFamily: "Helvetica, sans-serif",
              }}
              className={\`sm:rounded-full data-[state="open"]:rounded-full !rounded-full rounded-full! lg:divide-x divide-y-2 divide-y-[0.5px] hover:duration-200 duration-200! delay-150 md:ease-out border-s border-[2px] border-[0.5px] [&>svg]:border !border data-[active=true]:border font-['Inter']\`}
            />
            <span style={{ fontFamily: \`\${"Arial"}\` }} />
            <span style={{ fontFamily: "Helv" + "etica" }} />
            <button type="button">raw</button>
            <Button className="mio-pressable">bad button</Button>
            <IconButton label="x" className="mio-pressable">x</IconButton>
          </section>
        );
      }
    `;
    const hits = gateApi.scanStylePurityForFile!("features\\chat\\PoisonedChatCard.tsx", poisonedTsx);
    for (const needle of [
      "sm:rounded-full",
      'data-[state="open"]:rounded-full',
      "!rounded-full",
      "rounded-full!",
      "lg:divide-x",
      "divide-y-2",
      "divide-y-[0.5px]",
      "hover:duration-200",
      "duration-200!",
      "delay-150",
      "md:ease-out",
      "border-s",
      "border-[2px]",
      "border-[0.5px]",
      "[&>svg]:border",
      "(!border)",
      "data-[active=true]:border",
      "font-['Inter']",
      "<button>",
      "mio-pressable",
      "180ms",
      "200ms",
      "transitionDuration:",
      "transitionTimingFunction:",
      "transitionDelay:",
      "animation:",
      "animationDuration:",
      "animationTimingFunction:",
      "animationDelay:",
      "animationDuration =",
      "Helvetica",
      "Arial",
      "Times",
    ]) {
      expect(hits.some((h) => h.includes(needle)), `漏报: ${needle}`).toBe(true);
    }

    const poisonedCss = `
      .a { transition: opacity 200ms ease }
      .b { animation: mio-turn-pill-pulse 1.6s ease-in-out infinite, evil-fade 450ms ease forwards }
      .c { --x: var(--mio-motion-fast, .2s); font-family: "Arial", sans-serif; border-bottom: 1px solid var(--mio-border) }
    `;
    const cssHits = gateApi.scanStylePurityForFile!("shared\\render\\markdown.css", poisonedCss);
    for (const needle of ["200ms", "evil-fade", ".2s", "Arial", "1px"]) {
      expect(cssHits.some((h) => h.includes(needle)), `CSS 漏报: ${needle}`).toBe(true);
    }

    const cleanTsx = `
      export function CleanChatCard() {
        const opts = { animation: "instant" };
        return (
          <div
            style={{
              transitionDuration: "var(--mio-motion-fast)",
              transitionTimingFunction: "var(--mio-ease-out)",
              fontFamily: \`var(--mio-font-mono)\`,
            }}
            data-mode={opts.animation}
            className="rounded-mio-pill border-mio-hairline border-0 lg:divide-x-mio-hairline lg:divide-y-0 duration-mio-fast ease-mio-out font-[var(--mio-font-mono)]"
          >
            <span>It's clean!</span>
            <Button variant="ghost" pressFeedback="pressable">ok</Button>
          </div>
        );
      }
    `;
    expect(gateApi.scanStylePurityForFile!("features/chat/CleanChatCard.tsx", cleanTsx)).toEqual(
      [],
    );
  });

  it("T08-6：非主路径 features/tools/Foo.tsx 任意 1 条违规即报红（零 baseline 豁免），且残留 style-pack-baseline.json 时 Fail-Closed 报错", () => {
    expect(fs.existsSync(baselinePath), "style-pack-baseline.json 必须已物理删除").toBe(false);
    expect(typeof gateApi.runDesktopGates).toBe("function");
    expect(typeof gateApi.checkNoLegacyStylePackBaseline).toBe("function");

    // 1. 仅非主路径 features/tools/Foo.tsx 存在 1 条违规即报红（无任何 baseline 豁免）
    withTempWorkspace(
      ({ srcDir }) => {
        const toolsDir = path.join(srcDir, "features/tools");
        fs.mkdirSync(toolsDir, { recursive: true });
        fs.writeFileSync(
          path.join(toolsDir, "Foo.tsx"),
          'export const Foo = () => <div className="shadow-md">bad</div>;\n',
          "utf8",
        );
      },
      ({ srcDir, baselineFile }) => {
        const report = gateApi.runDesktopGates!({ srcDir, baselineFilePath: baselineFile });
        expect(report.ok).toBe(false);
        expect(
          report.results.stylePurityLeaks.some(
            (h) => h.includes("features/tools/Foo.tsx") && h.includes("shadow-md"),
          ),
        ).toBe(true);
      },
    );

    // 2. 源码全干净但存在残留 style-pack-baseline.json 时 Fail-Closed 报错
    withTempWorkspace(
      ({ srcDir, baselineFile }) => {
        const sharedDir = path.join(srcDir, "shared");
        fs.mkdirSync(sharedDir, { recursive: true });
        fs.writeFileSync(
          path.join(sharedDir, "Clean.tsx"),
          'export const Clean = () => <div className="rounded-mio-sm shadow-none">ok</div>;\n',
          "utf8",
        );
        fs.writeFileSync(baselineFile, '{"schemaVersion":1,"modules":{}}\n', "utf8");
      },
      ({ srcDir, baselineFile }) => {
        const report = gateApi.runDesktopGates!({ srcDir, baselineFilePath: baselineFile });
        expect(report.ok).toBe(false);
        expect(
          report.results.stylePurityLeaks.some((h) => h.includes("style-pack-baseline.json")),
        ).toBe(true);
      },
    );

    // 3. shared/Foo.tsx 违规经真实 runDesktopGates 端到端必红；全部干净且无 baseline 必绿
    withTempWorkspace(
      ({ srcDir }) => {
        const sharedDir = path.join(srcDir, "shared");
        fs.mkdirSync(sharedDir, { recursive: true });
        fs.writeFileSync(
          path.join(sharedDir, "Foo.tsx"),
          'export const Foo = () => <button className="border rounded-full">x</button>;\n',
          "utf8",
        );
      },
      ({ srcDir, baselineFile }) => {
        const bad = gateApi.runDesktopGates!({ srcDir, baselineFilePath: baselineFile });
        expect(bad.ok).toBe(false);
        expect(bad.results.stylePurityLeaks.some((h) => h.includes("shared/Foo.tsx"))).toBe(true);
      },
    );

    withTempWorkspace(
      ({ srcDir }) => {
        const toolsDir = path.join(srcDir, "features/tools");
        fs.mkdirSync(toolsDir, { recursive: true });
        fs.writeFileSync(
          path.join(toolsDir, "CleanTool.tsx"),
          'export const CleanTool = () => <div className="rounded-mio-sm shadow-[var(--mio-shadow-card)]">ok</div>;\n',
          "utf8",
        );
      },
      ({ srcDir, baselineFile }) => {
        const good = gateApi.runDesktopGates!({ srcDir, baselineFilePath: baselineFile });
        expect(good.ok).toBe(true);
      },
    );
  });

  it("T08-7：designsystem/theme/ 退役目录（含空目录）与旧兼容文件复辟或被导入必报红", () => {
    expect(typeof gateApi.findForbiddenLegacyFilesOnDisk).toBe("function");

    // 单文件级 Fail-Closed
    for (const resurrected of [
      ["designsystem/theme/presets.ts", "export const ok = 1;"],
      ["designsystem/theme/kits/mio-fluid.css", ':root[data-style-kit="x"] { --mio-density: 1; }'],
      ["designsystem/theme/styleKits.ts", "export const ok = 1;"],
      ["designsystem/theme/surfaceBaseProfiles.ts", "export const ok = 1;"],
      ["shell/DesktopFolderFrame.tsx", "export const DesktopFolderFrame = () => null;"],
      ["shell/MobileShellFrame.tsx", "export const MobileShellFrame = () => null;"],
      ["designsystem/core/externalStylePackValidator.ts", "export const ok = 1;"],
      ["designsystem/packs/fluid/index.ts", "export const x = { legacyV3Migration: {} };"],
      ["store/themeStore.ts", 'const k = "mio.desktop.theme.surfaceByStyle.v3";'],
    ] as const) {
      expect(
        gates.findDesktopStyleSocketLeaks(resurrected[0], resurrected[1]).length,
        `退役文件复辟漏放: ${resurrected[0]}`,
      ).toBeGreaterThan(0);
    }

    // 源码导入复辟必红（TS/TSX import、export、dynamic import、require 与 CSS @import）
    for (const [rel, snippet] of [
      ["designsystem/index.ts", 'export * from "./theme/styleKits";'],
      ["features/settings/Bad.tsx", 'import { x } from "@/designsystem/theme/presets";'],
      ["features/settings/Bad.tsx", 'import { x } from "@/designsystem/theme/surfaceBaseProfiles";'],
      ["shell/AppShell.tsx", 'import { DesktopFolderFrame } from "./DesktopFolderFrame";'],
      ["shell/AppShell.tsx", 'import { MobileShellFrame } from "./MobileShellFrame";'],
      ["designsystem/core/styles/index.css", '@import "../../theme/kits/mio-fluid.css";'],
      ["designsystem/core/stylePackApplier.ts", 'const m = import("../theme/presets");'],
    ] as const) {
      expect(
        gates.findDesktopStyleSocketLeaks(rel, snippet).length,
        `退役模块导入复辟漏放 (${rel}): ${snippet}`,
      ).toBeGreaterThan(0);
    }

    // 磁盘级 Fail-Closed：空 designsystem/theme/ 目录与 styleKits.ts 复辟经真实 runDesktopGates 必红
    withTempWorkspace(
      ({ srcDir }) => {
        fs.mkdirSync(path.join(srcDir, "designsystem/theme"), { recursive: true });
      },
      ({ srcDir, baselineFile }) => {
        const report = gateApi.runDesktopGates!({ srcDir, baselineFilePath: baselineFile });
        expect(report.ok).toBe(false);
        expect(
          report.results.styleSocketLeaks.some((h) => h.includes("designsystem/theme")),
        ).toBe(true);
      },
    );

    withTempWorkspace(
      ({ srcDir }) => {
        const coreDir = path.join(srcDir, "designsystem/core");
        fs.mkdirSync(coreDir, { recursive: true });
        fs.writeFileSync(path.join(coreDir, "styleKits.ts"), "export const legacy = true;\n", "utf8");
      },
      ({ srcDir, baselineFile }) => {
        const report = gateApi.runDesktopGates!({ srcDir, baselineFilePath: baselineFile });
        expect(report.ok).toBe(false);
        expect(
          report.results.styleSocketLeaks.some((h) => h.includes("styleKits.ts")),
        ).toBe(true);
      },
    );
  });

  it("Gate #27：严格隔离 designsystem/packs/dev（静态引/新旧路径/跨文件动态引/无守卫动态引/字面量泄漏/CSS 必红，仅 bootstrapStyleSystem.ts 放行守卫动态引）", () => {
    expect(typeof gateApi.findDevPackIsolationLeaks).toBe("function");

    for (const [rel, code] of [
      ["features/debug/Panel.tsx", 'import { registerDevStylePacks } from "@/designsystem/packs/dev";'],
      ["features/debug/Panel.tsx", 'import { registerDevStylePacks } from "@/designsystem/theme/packs/dev";'],
      ["designsystem/core/stylePackRegistry.ts", 'import { registerDevStylePacks } from "../packs/dev";'],
      ["designsystem/core/devStylePackBridge.ts", 'import { registerDevStylePacks } from "../packs/dev";'],
      ["designsystem/core/devStylePackBridge.ts", 'export async function load() { if (__MIO_DEV_STYLE_PACKS__) return import("../packs/dev"); }'],
      ["designsystem/index.ts", 'export * from "./packs/dev";'],
      ["features/debug/Panel.tsx", 'export async function load() { if (__MIO_DEV_STYLE_PACKS__) return import("@/designsystem/packs/dev"); }'],
      ["bootstrapStyleSystem.ts", 'export async function load() { return await import("@/designsystem/packs/dev"); }'],
      ["bootstrapStyleSystem.ts", 'import { registerDevStylePacks } from "@/designsystem/packs/dev";'],
      ["features/debug/Panel.tsx", 'export async function load() { return await import("./packs/" + "dev"); }'],
      ["features/settings/Bad.tsx", 'const id = "dev_brutalist";'],
      ["features/settings/Bad.tsx", 'const v = "var(--mio-pack-eink-paper)";'],
      ["designsystem/packs/dev/brutalist.css", ':root[data-style-kit="dev_brutalist"] { --mio-density: 1; }'],
      ["designsystem/packs/dev/brutalist/Bad.tsx", 'export const C = () => <div className="' + 'bg-[' + 'var(--mio-pack-brutalist-surface)]" />;'],
      ["designsystem/packs/dev/eink/Bad.tsx", 'export const C = () => <div className="' + 'text-[' + 'var(--mio-pack-eink-ink)]" />;'],
    ] as const) {
      expect(
        gateApi.findDevPackIsolationLeaks!(rel, code).length,
        `Gate #27 漏放 (${rel}): ${code}`,
      ).toBeGreaterThan(0);
    }

    const realBootstrap = fs.readFileSync(path.join(srcRoot, "bootstrapStyleSystem.ts"), "utf8");
    expect(
      gateApi.findDevPackIsolationLeaks!("bootstrapStyleSystem.ts", realBootstrap),
    ).toEqual([]);
    const realBridge = fs.readFileSync(
      path.join(srcRoot, "designsystem/core/devStylePackBridge.ts"),
      "utf8",
    );
    expect(
      gateApi.findDevPackIsolationLeaks!("designsystem/core/devStylePackBridge.ts", realBridge),
    ).toEqual([]);
    expect(
      gateApi.findDevPackIsolationLeaks!(
        "designsystem/packs/dev/brutalist.tsx",
        'export const ID = "dev_brutalist"; export const C = () => <div style={{ backgroundColor: "var(--mio-pack-brutalist-ink)" }} />;',
      ),
    ).toEqual([]);
  });

  it("T08-8：mainPathStylePurity.test.ts 直接调用 stylePurityScanner.mjs、实仓 28 条门禁全绿、build 链挂载 verify-release-strip.mjs", () => {
    const mainPurityTestSrc = fs.readFileSync(
      path.join(desktopRoot, "tests/mainPathStylePurity.test.ts"),
      "utf8",
    );
    expect(mainPurityTestSrc).toContain("../scripts/stylePurityScanner.mjs");
    expect(mainPurityTestSrc).toContain("scanStylePurityForFile");
    expect(mainPurityTestSrc).not.toMatch(/\bfunction\s+scanTsxSourcePurity\b/);
    expect(mainPurityTestSrc).not.toMatch(/\bfunction\s+scanCssMotionPurity\b/);

    const pkg = JSON.parse(fs.readFileSync(path.join(desktopRoot, "package.json"), "utf8")) as {
      scripts: Record<string, string>;
    };
    expect(pkg.scripts.build).toContain("verify-release-strip.mjs");
    expect(pkg.scripts["verify:strip"]).toContain("verify-release-strip.mjs");

    const stdout = execFileSync(
      process.execPath,
      [path.join(desktopRoot, "scripts/check-gates.mjs")],
      { cwd: desktopRoot, encoding: "utf8" },
    );
    expect(stdout).toContain("stylePurityLeaks=0");
    expect(stdout).toContain("styleSocketLeaks=0");
    expect(stdout).toContain("devPackIsolationLeaks=0");
    expect(stdout).toContain("colorAndStyleTierLeaks=0");
    expect(stdout).toContain("ALL 28 DESKTOP ARCHITECTURE GATES PASSED");
  }, 60_000);
});
