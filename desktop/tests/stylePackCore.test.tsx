import fs from "node:fs";
import path from "node:path";
import { render } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it } from "vitest";
import {
  applyMioThemeToDocument,
  applyResolvedStylePackToDocument,
  buildStyleKitCssRule,
  createPreferenceSuspensions,
  DEFAULT_STYLE_PACK_ID,
  defaultTuningValues,
  generateM3Palette,
  getAllStyleKits,
  getAllStylePacks,
  isTuningCustomized,
  parseHexRgb,
  registerStylePack,
  resolveStylePack,
  sanitizeTuningValues,
  srgbPerceptualLuma,
  StylePackProvider,
  SURFACE_SLOTS,
  THEME_PRESET_LIST,
  THEME_PRESETS,
  unregisterStylePack,
  useStylePack,
  useStylePackTuning,
  type StylePack,
  type StyleTuningSchema,
} from "@/designsystem";

const SRC_ROOT = path.resolve(__dirname, "../src");
const THEME_DIR = path.join(SRC_ROOT, "designsystem/theme");

function collectInlinePropNames(prefixRe: RegExp): string[] {
  const style = document.documentElement.style;
  const matched: string[] = [];
  for (let i = 0; i < style.length; i++) {
    const prop = style.item(i);
    if (prefixRe.test(prop) && style.getPropertyValue(prop).trim() !== "") {
      matched.push(prop);
    }
  }
  return matched;
}

function collectSourceFiles(dir: string, exts: readonly string[]): string[] {
  const out: string[] = [];
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    if (entry.name === "generated") continue;
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      out.push(...collectSourceFiles(full, exts));
    } else if (exts.some((ext) => entry.name.endsWith(ext))) {
      out.push(full);
    }
  }
  return out;
}

describe("Task D1: 开放式 StylePack 7+2 内核契约、明暗 CSS 编译与切包零残留", () => {
  beforeEach(() => {
    document.documentElement.removeAttribute("style");
    for (const key of Object.keys(document.documentElement.dataset)) {
      delete document.documentElement.dataset[key];
    }
  });

  afterEach(() => {
    unregisterStylePack("custom_test_pack");
    unregisterStylePack("custom_malicious_pack");
  });

  describe("T01: 3 套内置 StylePack 光学不变量、TuningSchema 白名单清洗与纯 Props PreviewCard", () => {
    it("注册表暴露全部 3 套内置 StylePack 并严格满足 7+2 契约与挂起声明", () => {
      const packs = getAllStylePacks();
      expect(packs.map((p) => p.id)).toEqual([
        "mio_fluid",
        "mio_neumorphism",
        "mio_liquid_glass",
      ]);

      const fluid = resolveStylePack("mio_fluid");
      const neu = resolveStylePack("mio_neumorphism");
      const lg = resolveStylePack("mio_liquid_glass");

      expect(fluid.id).toBe(DEFAULT_STYLE_PACK_ID);
      expect(fluid.suspensions.suspendWallpaper).toBe(false);
      expect(fluid.chromeMeta.bleedsLiveContent).toBe(false);
      expect(fluid.tuningSchema.map((p) => p.key)).toEqual([
        "surface_opacity",
        "surface_blur",
        "border_strength",
      ]);

      expect(neu.suspensions.suspendWallpaper).toBe(true);
      expect(neu.chromeMeta.bleedsLiveContent).toBe(false);
      expect(neu.tuningSchema.map((p) => p.key)).toEqual(["bevel_strength"]);

      expect(lg.suspensions.suspendWallpaper).toBe(false);
      expect(lg.chromeMeta.bleedsLiveContent).toBe(true);
      expect(lg.tuningSchema.map((p) => p.key)).toEqual([
        "glass_opacity",
        "glass_blur",
        "rim_strength",
      ]);
    });

    it("3 套内置包在全 5 预设 × 明暗 + 极端 M3 种子色下满足全部光学不变量", () => {
      const fluid = resolveStylePack("mio_fluid");
      const neu = resolveStylePack("mio_neumorphism");
      const lg = resolveStylePack("mio_liquid_glass");

      const fluidDef = defaultTuningValues(fluid.tuningSchema);
      const neuDef = defaultTuningValues(neu.tuningSchema);
      const lgDef = defaultTuningValues(lg.tuningSchema);

      const palettes: Array<{ name: string; light: typeof THEME_PRESETS.claude.light; dark: typeof THEME_PRESETS.claude.dark }> = [
        ...THEME_PRESET_LIST.map((p) => ({ name: p.id, light: p.light, dark: p.dark })),
        ...["#FFFFFF", "#000000", "#FF00AA", "#00FF66", "#1E40AF"].map((seed) => ({
          name: `m3:${seed}`,
          light: generateM3Palette(seed, false, "tonal_spot"),
          dark: generateM3Palette(seed, true, "tonal_spot"),
        })),
      ];

      for (const { name, light, dark } of palettes) {
        // 1. 纯新拟态：亮色 L∈[0.875,0.93] 禁纯白、暗色 L∈[0.15,0.225] 禁纯黑、全 9 槽零模糊
        const neuLightPal = neu.paletteTransform(light, false, neuDef);
        const neuLightLuma = srgbPerceptualLuma(parseHexRgb(neuLightPal.bg));
        expect(neuLightPal.bg, `${name} light`).not.toBe("#FFFFFF");
        expect(neuLightLuma, `${name} light luma`).toBeGreaterThanOrEqual(0.875);
        expect(neuLightLuma, `${name} light luma`).toBeLessThanOrEqual(0.93);
        expect(neuLightPal.surface).toBe(neuLightPal.bg);
        expect(neuLightPal.surfaceContainer).toBe(neuLightPal.bg);

        const neuDarkPal = neu.paletteTransform(dark, true, neuDef);
        const neuDarkLuma = srgbPerceptualLuma(parseHexRgb(neuDarkPal.bg));
        expect(neuDarkPal.bg, `${name} dark`).not.toBe("#000000");
        expect(neuDarkLuma, `${name} dark luma`).toBeGreaterThanOrEqual(0.15);
        expect(neuDarkLuma, `${name} dark luma`).toBeLessThanOrEqual(0.225);

        const neuSurface = neu.compileSurfaces(neuDarkPal, true, neuDef);
        expect(neuSurface.canvasMode).toBe("monolith");
        for (const slot of SURFACE_SLOTS) {
          expect(neuSurface.slots[slot].blurPx).toBe(0);
        }

        // 2. 液态玻璃：暗色真 OLED #000000，正文内容槽零模糊，悬浮控制槽开启模糊
        const lgLightPal = lg.paletteTransform(light, false, lgDef);
        expect(lgLightPal.surface, `${name} lg light sheet`).toBe("#FFFFFF");

        const lgDarkPal = lg.paletteTransform(dark, true, lgDef);
        expect(lgDarkPal.bg, `${name} lg dark oled`).toBe("#000000");
        expect(lgDarkPal.surface, `${name} lg dark sheet`).not.toBe("#000000");

        const lgSurface = lg.compileSurfaces(lgDarkPal, true, lgDef);
        expect(lgSurface.userBubbleUsesAccentFill).toBe(true);
        expect(lgSurface.userBubbleFg).toBe("var(--mio-accent-fg)");
        for (const floatingSlot of ["panel", "float", "pill"] as const) {
          expect(lgSurface.slots[floatingSlot].blurPx).toBeGreaterThan(0);
        }
        for (const contentSlot of [
          "card",
          "assistantBubble",
          "userBubble",
          "inset",
          "thinking",
          "codeBlock",
        ] as const) {
          expect(lgSurface.slots[contentSlot].blurPx).toBe(0);
        }

        // 3. Mio 流体画框（原风）：唯一毛玻璃基调，零 packVars，内嵌槽焊死零模糊
        const fluidPal = fluid.paletteTransform(light, false, fluidDef);
        expect(Object.keys(fluidPal.packVars)).toEqual([]);
        expect(fluidPal.bg).toBe(light.bg);

        const fluidSurface = fluid.compileSurfaces(fluidPal, false, fluidDef);
        expect(fluidSurface.canvasMode).toBe("ambient");
        expect(fluidSurface.fallbackGrainOpacity).toBeGreaterThan(0);
        expect(fluidSurface.slots.card.blurPx).toBe(20);
        expect(fluidSurface.slots.panel.blurPx).toBe(24);
        expect(fluidSurface.slots.float.blurPx).toBe(26);
        for (const insetSlot of ["inset", "thinking", "codeBlock"] as const) {
          expect(fluidSurface.slots[insetSlot].blurPx).toBe(0);
          expect(fluidSurface.slots[insetSlot].shadow).toBe("none");
        }
      }

      // 新拟态 bevel_strength=0 时关闭 135° 斜面高光边
      const neuFlat = neu.compileSurfaces(
        neu.paletteTransform(THEME_PRESETS.claude.light, false, { bevel_strength: 0 }),
        false,
        { bevel_strength: 0 },
      );
      expect(neuFlat.slots.card.bgImage).toBeUndefined();
      expect(neuFlat.slots.inset.bgImage).toBeUndefined();
    });

    it("sanitizeTuningValues 严格白名单清洗：拒收 baseKind/未声明键、过滤 NaN/Infinity 并按 step 钳位", () => {
      const fluid = resolveStylePack("mio_fluid");
      const cleaned = sanitizeTuningValues(fluid.tuningSchema, {
        baseKind: "solid",
        grainOpacity: 0.04,
        undeclaredKey: true,
        surface_opacity: 0.7000000000000001,
        surface_blur: 999,
        border_strength: -3,
      });
      expect(cleaned).toEqual({
        surface_opacity: 0.7,
        surface_blur: 32,
        border_strength: 0,
      });
      expect("baseKind" in cleaned).toBe(false);
      expect("grainOpacity" in cleaned).toBe(false);
      expect("undeclaredKey" in cleaned).toBe(false);

      const fallbackCleaned = sanitizeTuningValues(fluid.tuningSchema, {
        surface_opacity: Number.NaN,
        surface_blur: Number.POSITIVE_INFINITY,
        border_strength: "1.0" as unknown as number,
      });
      expect(fallbackCleaned).toEqual({
        surface_opacity: 0.7,
        surface_blur: 20,
        border_strength: 1,
      });
      expect(isTuningCustomized(fluid.tuningSchema, fallbackCleaned)).toBe(false);
      expect(isTuningCustomized(fluid.tuningSchema, { surface_blur: 28 })).toBe(true);

      // 验证 boolean 与 enum 参数清洗与非法值回落
      const mixedSchema: StyleTuningSchema = [
        { kind: "float_range", key: "step_val", label: "步进", min: 0.45, max: 0.95, step: 0.05, defaultValue: 0.65 },
        { kind: "boolean", key: "scanline", label: "扫描线", defaultValue: false },
        {
          kind: "enum",
          key: "corner",
          label: "圆角",
          options: [
            { value: "sharp", label: "直角" },
            { value: "soft", label: "柔和" },
          ],
          defaultValue: "sharp",
        },
      ];
      expect(
        sanitizeTuningValues(mixedSchema, {
          step_val: 0.63,
          scanline: "true",
          corner: "injected",
          extra: 123,
        }),
      ).toEqual({
        step_val: 0.65,
        scanline: false,
        corner: "sharp",
      });
      expect(
        sanitizeTuningValues(mixedSchema, {
          step_val: 0.88,
          scanline: true,
          corner: "soft",
        }),
      ).toEqual({
        step_val: 0.9,
        scanline: true,
        corner: "soft",
      });
    });

    it("3 套 PreviewCard 纯 Props 渲染零 store 依赖，且 packs/ 下无任何逆向层引用", () => {
      // 确保 :root 处于干净状态（无任何 --mio-neu-* / --mio-lg-* 变量）
      expect(collectInlinePropNames(/^--mio-(?:neu|lg|pack)-/)).toEqual([]);

      for (const pack of getAllStylePacks()) {
        const Preview = pack.PreviewCard;
        const lightView = render(
          <Preview palette={THEME_PRESETS.claude.light} isDark={false} />,
        );
        const lightRoot = lightView.container.firstElementChild as HTMLElement | null;
        expect(lightRoot).not.toBeNull();
        expect(lightRoot?.dataset.stylePackPreview).toBe(pack.id);
        lightView.unmount();

        const darkView = render(
          <Preview palette={THEME_PRESETS.indigo.dark} isDark={true} />,
        );
        const darkRoot = darkView.container.firstElementChild as HTMLElement | null;
        expect(darkRoot).not.toBeNull();
        if (pack.id === "mio_liquid_glass") {
          expect(darkRoot?.style.getPropertyValue("--mio-lg-canvas")).toBe("#000000");
        }
        if (pack.id === "mio_neumorphism") {
          expect(darkRoot?.style.getPropertyValue("--mio-neu-base")).toMatch(/^#[0-9A-F]{6}$/);
        }
        darkView.unmount();
      }

      // 静态守门：packs/ 目录零 store/shell/features/api/shared/tauri 依赖
      const packsDir = path.join(THEME_DIR, "packs");
      const packFiles = collectSourceFiles(packsDir, [".ts", ".tsx"]);
      expect(packFiles.length).toBeGreaterThanOrEqual(6);
      const forbiddenRe =
        /from\s+["']@\/(?:shell|store|features|api|shared)(?:\/|["'])|from\s+["']@tauri-apps\//;
      for (const file of packFiles) {
        const src = fs.readFileSync(file, "utf8");
        expect(forbiddenRe.test(src), `${file} 违反 designsystem 零逆向依赖红线`).toBe(false);
      }

      // StylePackProvider / useStylePack / useStylePackTuning 纯上下文测试
      function Probe() {
        const pack = useStylePack();
        const tuning = useStylePackTuning();
        return (
          <div
            data-testid="pack-ctx-probe"
            data-id={pack.id}
            data-blur={String(tuning.glass_blur ?? "")}
            data-has-base-kind={String("baseKind" in tuning)}
          />
        );
      }
      const ctxView = render(
        <StylePackProvider
          packId="mio_liquid_glass"
          tuning={{ glass_blur: 28, baseKind: "solid" }}
        >
          <Probe />
        </StylePackProvider>,
      );
      const probe = ctxView.getByTestId("pack-ctx-probe");
      expect(probe.getAttribute("data-id")).toBe("mio_liquid_glass");
      expect(probe.getAttribute("data-blur")).toBe("28");
      expect(probe.getAttribute("data-has-base-kind")).toBe("false");
      ctxView.unmount();
    });
  });

  describe("T02: 暗色 CSS 编译、切包零残留清理与全仓零悬空变量", () => {
    it("依次切换 mio_neumorphism(dark) → mio_liquid_glass(dark) → mio_fluid(light)，切包零残留", () => {
      const root = document.documentElement;
      const neu = resolveStylePack("mio_neumorphism");
      const lg = resolveStylePack("mio_liquid_glass");
      const fluid = resolveStylePack("mio_fluid");

      // Step 1: mio_neumorphism (dark)
      applyResolvedStylePackToDocument(neu, THEME_PRESETS.claude.dark, true, {}, "standard");
      expect(root.dataset.styleKit).toBe("mio_neumorphism");
      expect(root.dataset.mode).toBe("dark");
      expect(root.dataset.suspendsWallpaper).toBe("true");
      expect(root.dataset.motionMode).toBe("smooth");
      expect(root.style.getPropertyValue("--mio-font-ui")).toBeTruthy();
      expect(root.style.getPropertyValue("--mio-font-mono")).toBeTruthy();
      expect(root.style.getPropertyValue("--mio-color-transition-duration")).toBe("200ms");
      expect(collectInlinePropNames(/^--mio-neu-/).length).toBeGreaterThan(0);
      expect(collectInlinePropNames(/^--mio-lg-/)).toEqual([]);
      expect(collectInlinePropNames(/^--mio-pack-/)).toEqual([]);

      // Step 2: mio_liquid_glass (dark) — 必须清零全部 --mio-neu-*
      applyResolvedStylePackToDocument(lg, THEME_PRESETS.indigo.dark, true, {}, "standard");
      expect(root.dataset.styleKit).toBe("mio_liquid_glass");
      expect(root.dataset.mode).toBe("dark");
      expect(root.dataset.suspendsWallpaper).toBe("false");
      expect(root.dataset.bleedsLiveContent).toBe("true");
      expect(root.dataset.motionMode).toBe("expressive");
      expect(root.style.getPropertyValue("--mio-lg-canvas")).toBe("#000000");
      expect(collectInlinePropNames(/^--mio-lg-/).length).toBeGreaterThan(0);
      expect(collectInlinePropNames(/^--mio-neu-/)).toEqual([]);
      expect(collectInlinePropNames(/^--mio-pack-/)).toEqual([]);

      // Step 3: mio_fluid (light) — 必须清零全部 --mio-neu-* / --mio-lg-* / --mio-pack-*
      applyResolvedStylePackToDocument(fluid, THEME_PRESETS.claude.light, false, {}, "standard");
      expect(root.dataset.styleKit).toBe("mio_fluid");
      expect(root.dataset.mode).toBe("light");
      expect(root.dataset.suspendsWallpaper).toBe("false");
      expect(collectInlinePropNames(/^--mio-neu-/)).toEqual([]);
      expect(collectInlinePropNames(/^--mio-lg-/)).toEqual([]);
      expect(collectInlinePropNames(/^--mio-pack-/)).toEqual([]);

      // 同路径经 applyMioThemeToDocument 验证亦零残留
      applyMioThemeToDocument("claude", "dark", "neumorphism", null, "tonal_spot", "standard", "mio_neumorphism");
      expect(collectInlinePropNames(/^--mio-lg-/)).toEqual([]);
      applyMioThemeToDocument("indigo", "dark", "liquid_glass", null, "tonal_spot", "standard", "mio_liquid_glass");
      expect(collectInlinePropNames(/^--mio-neu-/)).toEqual([]);
      applyMioThemeToDocument("claude", "light", "glass", null, "tonal_spot", "standard", "mio_fluid");
      expect(collectInlinePropNames(/^--mio-(?:neu|lg|pack)-/)).toEqual([]);
    });

    it("动态注册自定义 StylePack 支持明暗双态 CSS 编译、注入拦截与卸载清理", () => {
      const fluid = resolveStylePack("mio_fluid");
      const customPack: StylePack = {
        ...fluid,
        id: "custom_test_pack",
        label: "测试自定义风格",
        suspensions: createPreferenceSuspensions({
          suspendInkPack: true,
          suspendColorTransition: true,
        }),
        controlPins: {
          "--mio-btn-primary-bg": "var(--mio-accent)",
        },
        lightPins: {
          "--mio-surface-opaque-bg": "#F7F4EC",
          "--mio-canvas-bg": "#FAF8F2",
        },
        darkPins: {
          "--mio-surface-opaque-bg": "#14161A",
          "--mio-canvas-bg": "#0B0D10",
        },
        paletteTransform: (base, isDark) => ({
          bg: isDark ? "#0B0D10" : "#FAF8F2",
          surface: base.surface,
          surfaceLow: base.surfaceLow,
          surfaceContainer: base.surfaceContainer,
          surfaceElevated: base.surfaceHigh,
          border: base.border,
          packVars: {
            "--mio-pack-custom-glow": isDark ? "rgba(96, 165, 250, 0.25)" : "rgba(37, 99, 235, 0.14)",
          },
        }),
      };

      // 明暗双态 CSS 规则编译
      const compiledCss = buildStyleKitCssRule(customPack);
      expect(compiledCss).toContain(':root[data-style-kit="custom_test_pack"] {');
      expect(compiledCss).toContain(':root[data-style-kit="custom_test_pack"][data-mode="light"] {');
      expect(compiledCss).toContain("--mio-surface-opaque-bg: #F7F4EC;");
      expect(compiledCss).toContain(':root[data-style-kit="custom_test_pack"][data-mode="dark"] {');
      expect(compiledCss).toContain("--mio-surface-opaque-bg: #14161A;");
      expect(compiledCss).toContain("--mio-font-ui:");
      expect(compiledCss).toContain("--mio-font-mono:");

      // 注册后双向同步 StylePackRegistry 与 StyleKitRegistry，并向 <head> 注入明暗规则
      registerStylePack(customPack);
      expect(getAllStylePacks().some((p) => p.id === "custom_test_pack")).toBe(true);
      expect(getAllStyleKits().some((k) => k.id === "custom_test_pack")).toBe(true);
      const sheet = document.getElementById("mio-dynamic-style-kits");
      expect(sheet?.textContent).toContain(':root[data-style-kit="custom_test_pack"][data-mode="dark"]');

      // 激活后验证 packVars、suspendInkPack 与 suspendColorTransition 真实生效
      applyResolvedStylePackToDocument(customPack, THEME_PRESETS.claude.dark, true, {}, "sunset_silk");
      expect(document.documentElement.style.getPropertyValue("--mio-pack-custom-glow")).toContain("rgba(96, 165, 250");
      expect(document.documentElement.dataset.inkPack).toBe("standard");
      expect(document.documentElement.style.getPropertyValue("--mio-color-transition-duration")).toBe("0ms");

      // 切回 mio_fluid 后自定义 --mio-pack-* 彻底清零
      applyResolvedStylePackToDocument(fluid, THEME_PRESETS.claude.light, false, {}, "standard");
      expect(collectInlinePropNames(/^--mio-pack-/)).toEqual([]);

      unregisterStylePack("custom_test_pack");
      expect(getAllStylePacks().some((p) => p.id === "custom_test_pack")).toBe(false);
      expect(getAllStyleKits().some((k) => k.id === "custom_test_pack")).toBe(false);

      // 敌对注入测试：lightPins / darkPins / fontFamily 夹带恶意载荷必须全部拦截
      const maliciousPack: StylePack = {
        ...fluid,
        id: "custom_malicious_pack",
        tokens: {
          ...fluid.tokens,
          typography: {
            ...fluid.tokens.typography,
            fontFamily: 'Inter; } body { display: none',
            monoFontFamily: 'url(https://evil.test/font.woff2)',
          },
        },
        lightPins: {
          "--mio-safe-light": "#FAFAFA",
          "--mio-bad-light": "red; } body { visibility: hidden",
          "--mio-url-light": "url(https://evil.test/bg.png)",
        },
        darkPins: {
          "--mio-safe-dark": "#101012",
          "--mio-bad-dark": "</style><script>alert(1)</script>",
          "--mio-import-dark": "@import url(evil.css)",
        },
      };
      const safeCss = buildStyleKitCssRule(maliciousPack);
      expect(safeCss).toContain("--mio-safe-light: #FAFAFA;");
      expect(safeCss).toContain("--mio-safe-dark: #101012;");
      expect(safeCss).not.toContain("display: none");
      expect(safeCss).not.toContain("visibility: hidden");
      expect(safeCss).not.toContain("evil.test");
      expect(safeCss).not.toContain("<script>");
      expect(safeCss).not.toContain("@import");
    });

    it("surfaces.css 彻底清除具体风格硬编码，且全仓零悬空 var(--mio-*) 引用", () => {
      const surfacesCss = fs.readFileSync(path.join(THEME_DIR, "surfaces.css"), "utf8");
      expect(surfacesCss).not.toContain("--mio-lg-");
      expect(surfacesCss).not.toContain("--mio-neu-");
      expect(surfacesCss).not.toContain("liquid_glass_oled");
      expect(surfacesCss).not.toContain('[data-surface-canvas="monolith"]');
      expect(surfacesCss).toContain("--mio-canvas-bg");
      expect(surfacesCss).toContain("--mio-surface-opaque-bg");

      const defined = new Set<string>();
      for (const file of collectSourceFiles(SRC_ROOT, [".css", ".ts", ".tsx"])) {
        const content = fs.readFileSync(file, "utf8");
        for (const m of content.matchAll(/(--mio-[a-z0-9-]+)\s*:/g)) {
          defined.add(m[1]);
        }
        for (const m of content.matchAll(/["'](--mio-[a-z0-9-]+)["']\s*:/g)) {
          defined.add(m[1]);
        }
        for (const m of content.matchAll(/setProperty\(\s*["'](--mio-[a-z0-9-]+)["']/g)) {
          defined.add(m[1]);
        }
        if (file.endsWith("inkEngine.ts")) {
          for (const role of ["heading", "metric", "assistant", "thinking"]) {
            defined.add(`--mio-ink-${role}-color`);
            defined.add(`--mio-ink-${role}-bg`);
          }
        }
        if (file.endsWith("surfaceEngine.ts")) {
          for (const slot of [
            "panel",
            "card",
            "float",
            "inset",
            "assistant-bubble",
            "user-bubble",
            "pill",
            "thinking",
            "code-block",
          ]) {
            for (const prop of [
              "bg",
              "opaque-bg",
              "bg-image",
              "bg-repeat",
              "bg-size",
              "bg-origin",
              "bg-clip",
              "grain-image",
              "backdrop",
              "border",
              "shadow",
            ]) {
              defined.add(`--mio-slot-${slot}-${prop}`);
            }
          }
        }
      }

      const dangling: string[] = [];
      for (const file of collectSourceFiles(SRC_ROOT, [".css", ".ts", ".tsx"])) {
        const content = fs.readFileSync(file, "utf8");
        const rel = path.relative(SRC_ROOT, file).replace(/\\/g, "/");
        for (const m of content.matchAll(/var\(\s*(--mio-[a-z0-9-]+)/g)) {
          if (!defined.has(m[1])) {
            dangling.push(`${rel}: ${m[1]}`);
          }
        }
      }
      expect(dangling, `发现悬空 --mio-* 引用: ${dangling.join(", ")}`).toEqual([]);
    });
  });
});
