import { execFileSync } from "node:child_process";
import fs from "node:fs";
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
  evaluateStylePackBaseline?: (
    observedCounts: Record<string, number>,
    baseline: { modules?: Record<string, number> } | Record<string, number> | null | undefined,
    options?: { existingModules?: readonly string[] },
  ) => {
    ok: boolean;
    violations: string[];
    improved: string[];
  };
  findDevPackIsolationLeaks?: (rel: string, rawText: string) => string[];
};

const gateApi = gates as GateExports;

describe("T18: Desktop 27 条架构门禁 + style-pack-baseline.json Ratchet + Release 裁剪守门（正反例反安慰剂）", () => {
  it("Gate #9 & #23b 校准：packs/**/*.css 与 kits/*.css 同等按纯引脚表归类，并拦截非法非变量尺寸", () => {
    expect(typeof gateApi.isPackOrKitCss).toBe("function");
    expect(gateApi.isPackOrKitCss!("designsystem/theme/kits/mio-fluid.css")).toBe(true);
    expect(gateApi.isPackOrKitCss!("designsystem/theme/packs/neumorphism/neumorphism.css")).toBe(
      true,
    );
    expect(gateApi.isPackOrKitCss!("designsystem/theme/packs/liquid_glass/liquidGlass.css")).toBe(
      true,
    );
    expect(gateApi.isPackOrKitCss!("designsystem/theme/surfaces.css")).toBe(false);
    expect(gateApi.isPackOrKitCss!("designsystem/theme/packs/fluid/index.ts")).toBe(false);

    // Gate #23b：纯 --mio-* 引脚表在 packs/**/*.css 放行，非变量布局尺寸像素与 pin 表中的 --_* 私有变量必拦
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
    // Windows 反斜杠路径入参兼容
    expect(gateApi.isPackOrKitCss!("designsystem\\theme\\packs\\custom\\custom.css")).toBe(true);
  });

  it("Gate #24a：kits/*.css 与 packs/**/*.css 放行明暗双态 :root 选择器，严拦非 :root 或无风格域选择器", () => {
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
        gates.findDesktopStyleSocketLeaks("designsystem/theme/kits/custom.css", css),
        `kits CSS 合法明暗选择器被误杀: ${css}`,
      ).toEqual([]);
      expect(
        gates.findDesktopStyleSocketLeaks("designsystem/theme/packs/custom/custom.css", css),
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
        gates.findDesktopStyleSocketLeaks("designsystem/theme/packs/custom/custom.css", css).length,
        `packs CSS 漏放非法选择器: ${css}`,
      ).toBeGreaterThan(0);
    }
  });

  it("Gate #24b：核心主题层纯度校验严格拦截核心 TS 与非 packs/kits CSS 中的具体风格/私有变量/伪能力枚举", () => {
    const strictCoreFiles = [
      "designsystem/theme/stylePack.ts",
      "designsystem/theme/stylePackApplier.ts",
      "designsystem/theme/styleKitCssCompiler.ts",
      "designsystem/theme/stylePackContext.tsx",
      "designsystem/theme/surfacePack.ts",
      "designsystem/theme/styleTuning.ts",
      "designsystem/theme/devStylePackBridge.ts",
    ];

    const poisonedSnippets = [
      'const bg = "var(--mio-neu-base)";',
      'const border = "var(--mio-lg-glass-border)";',
      'const cls = "mio-neu-ctrl";',
      'const cls = "mio-lg-island";',
      'if (id === "mio_neumorphism") return true;',
      'if (id === `mio_neumorphism`) return true;',
      'if (id === "mio_liquid_glass") return true;',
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
          `核心主题文件 ${file} 漏放违规: ${snippet}`,
        ).toBeGreaterThan(0);
      }
    }

    // stylePackRegistry.ts 无整文件豁免：写具体风格字符串/反引号/私有变量/baseKind 均必红
    expect(
      gates.findDesktopStyleSocketLeaks(
        "designsystem/theme/stylePackRegistry.ts",
        'if (id === "mio_neumorphism") return null;',
      ).length,
    ).toBeGreaterThan(0);
    expect(
      gates.findDesktopStyleSocketLeaks(
        "designsystem/theme/stylePackRegistry.ts",
        'const x = "var(--mio-neu-base)";',
      ).length,
    ).toBeGreaterThan(0);
    expect(
      gates.findDesktopStyleSocketLeaks(
        "designsystem/theme/stylePackRegistry.ts",
        'if ("monolith" === r.baseKind) return null;',
      ).length,
    ).toBeGreaterThan(0);

    // 全部非 packs/kits CSS 严禁具体风格变量/类名/mio_fluid/data-style-kit= 分支
    for (const cssFile of [
      "designsystem/theme/surfaces.css",
      "designsystem/theme/controls.css",
      "designsystem/theme/controlSockets.css",
      "designsystem/theme/base.css",
    ]) {
      expect(
        gates.findDesktopStyleSocketLeaks(cssFile, ".x { background: var(--mio-neu-base); }")
          .length,
        `${cssFile} 漏放 --mio-neu-*`,
      ).toBeGreaterThan(0);
      expect(
        gates.findDesktopStyleSocketLeaks(cssFile, ".x { border-color: var(--mio-lg-sep); }")
          .length,
        `${cssFile} 漏放 --mio-lg-*`,
      ).toBeGreaterThan(0);
      expect(
        gates.findDesktopStyleSocketLeaks(cssFile, ".mio_fluid { opacity: 1; }").length,
        `${cssFile} 漏放 .mio_fluid`,
      ).toBeGreaterThan(0);
      expect(
        gates.findDesktopStyleSocketLeaks(
          cssFile,
          ':root[data-style-kit="mio_neumorphism"] .x { color: red; }',
        ).length,
        `${cssFile} 漏放 data-style-kit=`,
      ).toBeGreaterThan(0);
    }

    // 正例：真实核心文件 stylePack.ts（仅含编译期 BuiltinStylePackId 类型别名）、stylePackApplier.ts、base.css 必放行
    for (const cleanRel of [
      "designsystem/theme/stylePack.ts",
      "designsystem/theme/stylePackApplier.ts",
      "designsystem/theme/styleKitCssCompiler.ts",
      "designsystem/theme/stylePackContext.tsx",
      "designsystem/theme/styleTuning.ts",
      "designsystem/theme/devStylePackBridge.ts",
      "designsystem/theme/stylePackRegistry.ts",
      "designsystem/theme/base.css",
      "designsystem/theme/surfaces.css",
    ]) {
      const content = fs.readFileSync(path.join(srcRoot, cleanRel), "utf8");
      expect(
        gates.findDesktopStyleSocketLeaks(cleanRel, content),
        `合法核心文件 ${cleanRel} 被误报`,
      ).toEqual([]);
    }
  });

  it("Gate #24c–d：拦截基础组件类名剥离正则回流（含 buttonBase.tsx）与全 desktop/src/ 魔法 z-index", () => {
    // 基础组件零类名剥离正则（含 match/replace）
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
        "designsystem/components/Badge.tsx",
        'const stripped = className?.replace(/\\bpx-\\d+/g, "");',
      ).length,
    ).toBeGreaterThan(0);
    expect(
      gates.findDesktopStyleSocketLeaks(
        "designsystem/components/EntityIcon.tsx",
        'const isImageUrl = /^(https?:\\/\\/|data:image\\/)/i.test(imgSrc);',
      ),
    ).toEqual([]);

    // designsystem/ 零魔法 z-10..z-50 / -z-10 / !z-20 / z-[...] / 内联 zIndex 字面量（仅排除 layers.ts）
    for (const badZ of [
      '<div className="absolute z-10" />',
      '<div className="sticky top-0 z-20" />',
      '<div className="fixed inset-0 z-30" />',
      '<div className="fixed inset-0 z-40" />',
      '<div className="fixed inset-0 z-50" />',
      '<div className="fixed z-[45]" />',
      '<div className="sm:z-20" />',
      '<div className="!z-20" />',
      '<div className="z-30!" />',
      '<div className="-z-10" />',
      '<div style={{ zIndex: 50 }} />',
      'el.style.zIndex = "42";',
    ]) {
      expect(
        gates.findDesktopStyleSocketLeaks("designsystem\\components\\BadOverlay.tsx", badZ).length,
        `Gate #24 漏放 designsystem 魔法 z-index: ${badZ}`,
      ).toBeGreaterThan(0);
    }

    // 业务模块（features/chat/、shell/）同样强制拦截裸魔法 z-index
    for (const [rel, badZ] of [
      ["features/chat/BadChatBanner.tsx", '<div className="absolute z-20" />'],
      ["features/chat/BadChatPopover.tsx", '<div className="fixed z-[45]" />'],
      ["shell/BadShellDrawer.tsx", '<div style={{ zIndex: 30 }} />'],
    ] as const) {
      expect(
        gates.findDesktopStyleSocketLeaks(rel, badZ).length,
        `Gate #24 漏放 ${rel} 魔法 z-index: ${badZ}`,
      ).toBeGreaterThan(0);
    }

    // 正例：layers.ts、Z_CLASS、Z_LAYER.toast + 10、z-0、zIndex: 0 均放行
    expect(
      gates.findDesktopStyleSocketLeaks(
        "designsystem/theme/layers.ts",
        'export const Z_CLASS = { content: "z-10", popover: "z-[45]", modal: "z-50" };',
      ),
    ).toEqual([]);
    expect(
      gates.findDesktopStyleSocketLeaks(
        "designsystem/components/GoodOverlay.tsx",
        'import { Z_CLASS, Z_LAYER } from "../theme/layers"; export const A = () => <div style={{ zIndex: Z_LAYER.toast + 10 }} className={`z-0 ${Z_CLASS.floating}`} />;',
      ),
    ).toEqual([]);
    expect(
      gates.findDesktopStyleSocketLeaks(
        "designsystem/components/ZeroZ.tsx",
        "export const Z = () => <div style={{ zIndex: 0 }} />;",
      ),
    ).toEqual([]);
  });

  it("Gate #26a：主路径 TSX AST + CSS 6 维纯度扫描对全部带变体前缀/撇号/内联过渡/混挂/字体违规必红，正例必绿", () => {
    expect(typeof gateApi.scanStylePurityForFile).toBe("function");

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
    expect(hits.some((h) => h.includes("sm:rounded-full"))).toBe(true);
    expect(hits.some((h) => h.includes('data-[state="open"]:rounded-full'))).toBe(true);
    expect(hits.some((h) => h.includes("!rounded-full"))).toBe(true);
    expect(hits.some((h) => h.includes("rounded-full!"))).toBe(true);
    expect(hits.some((h) => h.includes("lg:divide-x"))).toBe(true);
    expect(hits.some((h) => h.includes("divide-y-2"))).toBe(true);
    expect(hits.some((h) => h.includes("divide-y-[0.5px]"))).toBe(true);
    expect(hits.some((h) => h.includes("hover:duration-200"))).toBe(true);
    expect(hits.some((h) => h.includes("duration-200!"))).toBe(true);
    expect(hits.some((h) => h.includes("delay-150"))).toBe(true);
    expect(hits.some((h) => h.includes("md:ease-out"))).toBe(true);
    expect(hits.some((h) => h.includes("border-s"))).toBe(true);
    expect(hits.some((h) => h.includes("border-[2px]"))).toBe(true);
    expect(hits.some((h) => h.includes("border-[0.5px]"))).toBe(true);
    expect(hits.some((h) => h.includes("[&>svg]:border"))).toBe(true);
    expect(hits.some((h) => h.includes("(!border)"))).toBe(true);
    expect(hits.some((h) => h.includes("data-[active=true]:border"))).toBe(true);
    expect(hits.some((h) => h.includes("font-['Inter']"))).toBe(true);
    expect(hits.some((h) => h.includes("<button>"))).toBe(true);
    expect(hits.some((h) => h.includes("mio-pressable"))).toBe(true);
    expect(hits.some((h) => h.includes("180ms"))).toBe(true);
    expect(hits.some((h) => h.includes("200ms"))).toBe(true);
    expect(hits.some((h) => h.includes("transitionDuration:"))).toBe(true);
    expect(hits.some((h) => h.includes("transitionTimingFunction:"))).toBe(true);
    expect(hits.some((h) => h.includes("transitionDelay:"))).toBe(true);
    expect(hits.some((h) => h.includes("animation:"))).toBe(true);
    expect(hits.some((h) => h.includes("animationDuration:"))).toBe(true);
    expect(hits.some((h) => h.includes("animationTimingFunction:"))).toBe(true);
    expect(hits.some((h) => h.includes("animationDelay:"))).toBe(true);
    expect(hits.some((h) => h.includes("animationDuration ="))).toBe(true);
    expect(hits.some((h) => h.includes("Helvetica"))).toBe(true);
    expect(hits.some((h) => h.includes("Arial"))).toBe(true);
    expect(hits.some((h) => h.includes("Times"))).toBe(true);

    // CSS：省分号、逗号多动画（混入非白名单动画）、前导小数回退 .2s、字体与 1px 边框全部必红
    const poisonedCss = `
      .a { transition: opacity 200ms ease }
      .b { animation: mio-turn-pill-pulse 1.6s ease-in-out infinite, evil-fade 450ms ease forwards }
      .c { --x: var(--mio-motion-fast, .2s); font-family: "Arial", sans-serif; border-bottom: 1px solid var(--mio-border) }
    `;
    const cssHits = gateApi.scanStylePurityForFile!("shared\\render\\markdown.css", poisonedCss);
    expect(cssHits.some((h) => h.includes("200ms"))).toBe(true);
    expect(cssHits.some((h) => h.includes("evil-fade"))).toBe(true);
    expect(cssHits.some((h) => h.includes(".2s"))).toBe(true);
    expect(cssHits.some((h) => h.includes("Arial"))).toBe(true);
    expect(cssHits.some((h) => h.includes("1px"))).toBe(true);

    // 正例：合规语义类 + 合法重置类 + 令牌内联样式 + 叶子原语白名单必须 0 误报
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
    expect(
      gateApi.scanStylePurityForFile!(
        "designsystem/components/buttonBase.tsx",
        'export const X = () => <button type="button">ok</button>;',
      ),
    ).toEqual([]);
  });

  it("Gate #26b：style-pack-baseline.json Ratchet 铁律（+1 必红、-1/持平放行、新增未知模块默认基线 0、缺基线 fail-closed）", () => {
    expect(typeof gateApi.evaluateStylePackBaseline).toBe("function");
    expect(fs.existsSync(baselinePath), "缺少 desktop/scripts/style-pack-baseline.json").toBe(true);

    const sampleBaseline = { modules: { tools: 10, creation: 5, debug: 1 } };

    // 持平放行
    expect(
      gateApi.evaluateStylePackBaseline!({ tools: 10, creation: 5, debug: 1 }, sampleBaseline).ok,
    ).toBe(true);

    // -1 放行并记录可下调改进项
    const reduced = gateApi.evaluateStylePackBaseline!(
      { tools: 9, creation: 5, debug: 0 },
      sampleBaseline,
    );
    expect(reduced.ok).toBe(true);
    expect(reduced.improved.length).toBe(2);

    // +1 必红
    const regressed = gateApi.evaluateStylePackBaseline!(
      { tools: 11, creation: 5, debug: 1 },
      sampleBaseline,
    );
    expect(regressed.ok).toBe(false);
    expect(regressed.violations.some((v) => v.includes("tools"))).toBe(true);

    // 新增未知业务模块默认基线 0：出现 1 处违规立即报红，0 处放行
    const unknownBad = gateApi.evaluateStylePackBaseline!(
      { tools: 10, creation: 5, debug: 1, brandnew: 1 },
      sampleBaseline,
    );
    expect(unknownBad.ok).toBe(false);
    expect(unknownBad.violations.some((v) => v.includes("brandnew"))).toBe(true);
    expect(
      gateApi.evaluateStylePackBaseline!(
        { tools: 10, creation: 5, debug: 1, brandnew: 0 },
        sampleBaseline,
      ).ok,
    ).toBe(true);

    // 缺失/损坏基线（含 `{ schemaVersion: 1 }` 无 modules 伪绿）fail-closed
    expect(gateApi.evaluateStylePackBaseline!({ tools: 1 }, null).ok).toBe(false);
    expect(
      gateApi.evaluateStylePackBaseline!(
        { tools: 1 },
        { schemaVersion: 1 } as unknown as Record<string, number>,
      ).ok,
    ).toBe(false);
    expect(
      gateApi.evaluateStylePackBaseline!({ tools: 1 }, { schemaVersion: 1, modules: {} } as never)
        .ok,
    ).toBe(false);
    expect(gateApi.evaluateStylePackBaseline!({ tools: 1 }, { modules: { tools: -1 } }).ok).toBe(
      false,
    );

    // 偷渡主路径模块（chat / home / settings / designsystem / shell）或磁盘不存在的幽灵模块一律 fail-closed
    for (const mainMod of ["chat", "home", "settings", "designsystem", "shell"]) {
      const smuggled = gateApi.evaluateStylePackBaseline!(
        { tools: 10 },
        { modules: { tools: 10, [mainMod]: 0 } },
      );
      expect(smuggled.ok, `基线偷渡主路径模块 ${mainMod} 必拦截`).toBe(false);
      expect(smuggled.violations.some((v) => v.includes(mainMod))).toBe(true);
    }

    const ghostObserved = gateApi.evaluateStylePackBaseline!(
      { tools: 10 },
      { modules: { tools: 10, ghost_nonexistent: 3 } },
    );
    expect(ghostObserved.ok).toBe(false);
    expect(ghostObserved.violations.some((v) => v.includes("ghost_nonexistent"))).toBe(true);

    const ghostOnDisk = gateApi.evaluateStylePackBaseline!(
      { tools: 10, ghost_dir: 0 },
      { modules: { tools: 10, ghost_dir: 0 } },
      { existingModules: ["tools"] },
    );
    expect(ghostOnDisk.ok).toBe(false);
    expect(ghostOnDisk.violations.some((v) => v.includes("ghost_dir"))).toBe(true);

    // 实仓基线文件必包含全部 13 个非主路径业务模块
    const realBaseline = JSON.parse(fs.readFileSync(baselinePath, "utf8")) as {
      modules: Record<string, number>;
    };
    expect(Object.keys(realBaseline.modules).sort()).toEqual([
      "assistant",
      "automation",
      "creation",
      "data",
      "debug",
      "knowledge",
      "memory",
      "pets",
      "prompts",
      "provider",
      "skill",
      "tools",
      "workenv",
    ]);
  });

  it("Gate #27：严格隔离 packs/dev（静态引/跨文件动态引/无守卫动态引/字面量泄漏/CSS 必红，合法 devStylePackBridge 放行）", () => {
    expect(typeof gateApi.findDevPackIsolationLeaks).toBe("function");

    // 1. 静态导入/重导出/require（含 @/ 别名、相对路径、子文件、?query/#hash）必红
    const badStaticCases: Array<[string, string]> = [
      ["features/debug/Panel.tsx", 'import { registerDevStylePacks } from "@/designsystem/theme/packs/dev";'],
      ["features/debug/Panel.tsx", 'import { devBrutalistPack } from "@/designsystem/theme/packs/dev/brutalist?raw";'],
      ["features/debug/Panel.tsx", 'import "@/designsystem/theme/packs/dev/eink#hash";'],
      ["designsystem/theme/stylePackRegistry.ts", 'import { registerDevStylePacks } from "./packs/dev";'],
      ["designsystem/theme/packs/fluid/index.ts", 'import { devBrutalistPack } from "../dev/brutalist";'],
      ["designsystem/theme/devStylePackBridge.ts", 'import { registerDevStylePacks } from "./packs/dev";'],
      ["designsystem/theme/index.ts", 'export * from "./packs/dev";'],
      ["features/debug/Panel.tsx", 'const m = require("../../designsystem/theme/packs/dev");'],
    ];
    for (const [rel, code] of badStaticCases) {
      expect(
        gateApi.findDevPackIsolationLeaks!(rel, code).length,
        `Gate #27 漏放静态导入 (${rel}): ${code}`,
      ).toBeGreaterThan(0);
    }

    // 2. 动态 import("./packs/dev") 禁止出现在 devStylePackBridge.ts 之外，且桥接器内必须带 __MIO_DEV_STYLE_PACKS__ 守卫
    expect(
      gateApi.findDevPackIsolationLeaks!(
        "features/debug/Panel.tsx",
        'export async function load() { if (__MIO_DEV_STYLE_PACKS__) { return await import("@/designsystem/theme/packs/dev"); } }',
      ).length,
    ).toBeGreaterThan(0);
    expect(
      gateApi.findDevPackIsolationLeaks!(
        "designsystem/theme/devStylePackBridge.ts",
        'export async function load() { return await import("./packs/dev"); }',
      ).length,
    ).toBeGreaterThan(0);
    expect(
      gateApi.findDevPackIsolationLeaks!(
        "designsystem/theme/devStylePackBridge.ts",
        'export async function load() { if (__MIO_DEV_STYLE_PACKS__) return false; return await import("./packs/dev"); }',
      ).length,
    ).toBeGreaterThan(0);
    expect(
      gateApi.findDevPackIsolationLeaks!(
        "features/debug/Panel.tsx",
        'export async function load(name: string) { return await import(`./packs/dev/${name}`); }',
      ).length,
    ).toBeGreaterThan(0);
    expect(
      gateApi.findDevPackIsolationLeaks!(
        "features/debug/Panel.tsx",
        'export async function load() { return await import("./packs/" + "dev"); }',
      ).length,
    ).toBeGreaterThan(0);
    expect(
      gateApi.findDevPackIsolationLeaks!(
        "features/debug/Panel.tsx",
        'export async function load() { return await import(`./packs/${"dev"}`); }',
      ).length,
    ).toBeGreaterThan(0);
    expect(
      gateApi.findDevPackIsolationLeaks!(
        "features\\debug\\Panel.tsx",
        'export async function load() { const p = "@/designsystem/theme/packs/dev"; return await import(p); }',
      ).length,
    ).toBeGreaterThan(0);
    expect(
      gateApi.findDevPackIsolationLeaks!(
        "designsystem/theme/devStylePackBridge.ts",
        'export async function load() { if (!__MIO_DEV_STYLE_PACKS__) return false; const p = "./packs/dev"; return await import(p); }',
      ).length,
    ).toBeGreaterThan(0);

    // 3. packs/dev/ 之外严禁出现试金石字面量（含 devBrutalist / devEink / data-brutalist- 及字符串伪注释注入）
    for (const badLit of [
      'const id = "dev_brutalist";',
      'const id = "dev_eink";',
      '<div data-testid="dev-brutalist-card" />',
      '<div data-testid="dev-eink-card" />',
      'const x = "devBrutalist";',
      'const y = "devEink";',
      '<div data-brutalist-shell="true" />',
      'const a = "a/*b"; const leak = "dev_brutalist"; const b = "c*/d";',
      'const v = "var(--mio-pack-brutalist-ink)";',
      'const v = "var(--mio-pack-eink-paper)";',
    ]) {
      expect(
        gateApi.findDevPackIsolationLeaks!("features/settings/Bad.tsx", badLit).length,
        `Gate #27 漏放字面量泄漏: ${badLit}`,
      ).toBeGreaterThan(0);
    }

    // 4. packs/dev/ 严禁任何 .css 文件
    expect(
      gateApi.findDevPackIsolationLeaks!(
        "designsystem/theme/packs/dev/brutalist.css",
        ':root[data-style-kit="dev_brutalist"] { --mio-density: 1; }',
      ).length,
    ).toBeGreaterThan(0);

    // 5. 正例：真实 devStylePackBridge.ts、显式 if 守卫桥接器、packs/dev/*.tsx 必须 0 误报
    const realBridge = fs.readFileSync(
      path.join(srcRoot, "designsystem/theme/devStylePackBridge.ts"),
      "utf8",
    );
    expect(
      gateApi.findDevPackIsolationLeaks!("designsystem/theme/devStylePackBridge.ts", realBridge),
    ).toEqual([]);
    expect(
      gateApi.findDevPackIsolationLeaks!(
        "designsystem/theme/devStylePackBridge.ts",
        'export async function load() { if (__MIO_DEV_STYLE_PACKS__) { return await import("./packs/dev"); } return null; }',
      ),
    ).toEqual([]);
    expect(
      gateApi.findDevPackIsolationLeaks!(
        "designsystem/theme/packs/dev/brutalist.tsx",
        'export const ID = "dev_brutalist"; const v = "--mio-pack-brutalist-ink";',
      ),
    ).toEqual([]);
  });

  it("package.json 挂载 verify-release-strip.mjs 到 build 链，且实仓 27 条门禁 CLI 全绿", () => {
    const pkg = JSON.parse(fs.readFileSync(path.join(desktopRoot, "package.json"), "utf8")) as {
      scripts: Record<string, string>;
    };
    expect(pkg.scripts.build).toContain("verify-release-strip.mjs");
    expect(pkg.scripts["verify:strip"]).toContain("verify-release-strip.mjs");

    const stdout = execFileSync(process.execPath, [path.join(desktopRoot, "scripts/check-gates.mjs")], {
      cwd: desktopRoot,
      encoding: "utf8",
    });
    expect(stdout).toContain("mainPathStylePurityLeaks=0");
    expect(stdout).toContain("devPackIsolationLeaks=0");
    expect(stdout).toContain("ALL 27 DESKTOP ARCHITECTURE GATES PASSED");
  });
});
