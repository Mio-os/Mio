import fs from "node:fs";
import path from "node:path";
import { render } from "@testing-library/react";
import { beforeEach, describe, expect, it } from "vitest";
import {
  applyResolvedStylePackToDocument,
  buildStyleKitCssRule,
  defaultTuningValues,
  getAllStylePacks,
  getColorCatalogFacade,
  getPrimaryStylePackId,
  isSafeStyleKitCssValue,
  isTuningCustomized,
  packSupportsCapability,
  parseHexRgb,
  REQUIRED_STYLE_PACK_CSS_PIN_KEYS,
  resolveStylePack,
  sanitizeTuningValues,
  srgbPerceptualLuma,
  StylePackProvider,
  StylePackValidationError,
  SURFACE_SLOTS,
  syncDynamicStylePackSheet,
  useStylePack,
  useStylePackTuning,
  type BaseColorInput,
  type StylePack,
  type StyleTuningSchema,
} from "@/designsystem";
import { useThemeStore } from "@/store/themeStore";

const SRC_ROOT = path.resolve(__dirname, "../src");
const CORE_STYLES_DIR = path.join(SRC_ROOT, "designsystem/core/styles");
const PACKS_DIR = path.join(SRC_ROOT, "designsystem/packs");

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

describe("Task D1: 开放式 StylePack 7+2 内核契约、光学不变量与切包零残留", () => {
  beforeEach(() => {
    document.documentElement.removeAttribute("style");
    for (const key of Object.keys(document.documentElement.dataset)) {
      delete document.documentElement.dataset[key];
    }
  });

  describe("T01: 3 套内置 StylePack 光学不变量、TuningSchema 白名单清洗与纯 Props PreviewCard", () => {
    it("注册表暴露全部 4 套内置 StylePack 并严格满足 7+2 契约与挂起声明", () => {
      const packs = getAllStylePacks();
      expect(packs.map((p) => p.id)).toEqual([
        "mio_fluid",
        "mio_neumorphism",
        "mio_liquid_glass",
        "mio_m3e",
      ]);

      const fluid = resolveStylePack("mio_fluid");
      const neu = resolveStylePack("mio_neumorphism");
      const lg = resolveStylePack("mio_liquid_glass");

      expect(fluid.id).toBe(getPrimaryStylePackId());
      expect(packSupportsCapability(fluid, "wallpaper")).toBe(true);
      expect(fluid.chromeMeta.bleedsLiveContent).toBe(false);
      expect(fluid.tuningSchema.map((p) => p.key)).toEqual([
        "surface_opacity",
        "surface_blur",
        "border_strength",
        "show_message_bubble",
        "avatar_surge",
      ]);

      expect(packSupportsCapability(neu, "wallpaper")).toBe(false);
      expect(neu.chromeMeta.bleedsLiveContent).toBe(false);
      expect(neu.tuningSchema.map((p) => p.key)).toEqual([
        "bevel_strength",
        "show_message_bubble",
        "avatar_surge",
      ]);

      expect(packSupportsCapability(lg, "wallpaper")).toBe(true);
      expect(lg.chromeMeta.bleedsLiveContent).toBe(true);
      expect(lg.tuningSchema.map((p) => p.key)).toEqual([
        "glass_opacity",
        "glass_blur",
        "rim_strength",
        "show_message_bubble",
        "avatar_surge",
      ]);
    });

    it("3 套内置包在全 5 预设 × 明暗 + 极端 M3 种子色下满足全部光学不变量", () => {
      const fluid = resolveStylePack("mio_fluid");
      const neu = resolveStylePack("mio_neumorphism");
      const lg = resolveStylePack("mio_liquid_glass");

      const fluidDef = defaultTuningValues(fluid.tuningSchema);
      const neuDef = defaultTuningValues(neu.tuningSchema);
      const lgDef = defaultTuningValues(lg.tuningSchema);

      const catalog = getColorCatalogFacade();
      const palettes: Array<{
        name: string;
        light: BaseColorInput;
        dark: BaseColorInput;
      }> = [
        ...catalog.presets().map((p) => ({
          name: p.id,
          light: catalog.resolveBaseColorInput(p.id, false, null, "tonal_spot", "standard"),
          dark: catalog.resolveBaseColorInput(p.id, true, null, "tonal_spot", "standard"),
        })),
        ...["#FFFFFF", "#000000", "#FF00AA", "#00FF66", "#1E40AF"].map((seed) => ({
          name: `m3:${seed}`,
          light: catalog.resolveBaseColorInput("claude", false, seed, "tonal_spot", "standard"),
          dark: catalog.resolveBaseColorInput("claude", true, seed, "tonal_spot", "standard"),
        })),
      ];

      for (const { name, light, dark } of palettes) {
        // 1. 纯新拟态：亮色 L∈[0.875,0.93] 禁纯白、暗色 L∈[0.15,0.225] 禁纯黑、全 9 槽零模糊
        const neuLightPal = neu.resolveColors(light, neuDef);
        const neuLightLuma = srgbPerceptualLuma(parseHexRgb(neuLightPal.bg));
        expect(neuLightPal.bg, `${name} light`).not.toBe("#FFFFFF");
        expect(neuLightLuma, `${name} light luma`).toBeGreaterThanOrEqual(0.875);
        expect(neuLightLuma, `${name} light luma`).toBeLessThanOrEqual(0.93);
        expect(neuLightPal.surface).toBe(neuLightPal.bg);
        expect(neuLightPal.surfaceContainer).toBe(neuLightPal.bg);

        const neuDarkPal = neu.resolveColors(dark, neuDef);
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
        const lgLightPal = lg.resolveColors(light, lgDef);
        expect(lgLightPal.surface, `${name} lg light sheet`).toBe("#FFFFFF");

        const lgDarkPal = lg.resolveColors(dark, lgDef);
        expect(lgDarkPal.bg, `${name} lg dark oled`).toBe("#000000");
        expect(lgDarkPal.surface, `${name} lg dark sheet`).not.toBe("#000000");

        const lgSurface = lg.compileSurfaces(lgDarkPal, true, lgDef);
        expect(lgSurface.userBubbleUsesAccentFill).toBe(true);
        expect(lgDarkPal.userBubbleFg).toBe(dark.palette.onPrimary);
        for (const floatingSlot of ["controlRaised", "dialogSurface", "pill"] as const) {
          expect(lgSurface.slots[floatingSlot].blurPx).toBeGreaterThan(0);
        }
        for (const contentSlot of [
          "card",
          "assistantBubble",
          "userBubble",
          "controlInset",
          "thinking",
          "codeBlock",
        ] as const) {
          expect(lgSurface.slots[contentSlot].blurPx).toBe(0);
        }

        // 3. Mio 流体画框（原风）：亮暗双态唯一毛玻璃基调，零 packVars，内嵌槽焊死零模糊
        const fluidPal = fluid.resolveColors(light, fluidDef);
        expect(Object.keys(fluidPal.packVars)).toEqual([]);
        expect(fluidPal.bg).toBe(light.palette.bg);

        const fluidSurface = fluid.compileSurfaces(fluidPal, false, fluidDef);
        expect(fluidSurface.canvasMode).toBe("ambient");
        expect(fluidSurface.fallbackGrainOpacity).toBeGreaterThan(0);
        expect(fluidSurface.slots.card.blurPx).toBe(20);
        expect(fluidSurface.slots.controlRaised.blurPx).toBe(24);
        expect(fluidSurface.slots.dialogSurface.blurPx).toBe(26);
        for (const insetSlot of ["controlInset", "thinking", "codeBlock"] as const) {
          expect(fluidSurface.slots[insetSlot].blurPx).toBe(0);
          expect(fluidSurface.slots[insetSlot].shadow).toBe("none");
        }

        const fluidDarkPal = fluid.resolveColors(dark, fluidDef);
        expect(Object.keys(fluidDarkPal.packVars)).toEqual([]);
        expect(fluidDarkPal.bg).toBe(dark.palette.bg);
        const fluidDarkSurface = fluid.compileSurfaces(fluidDarkPal, true, fluidDef);
        expect(fluidDarkSurface.canvasMode).toBe("ambient");
        expect(fluidDarkSurface.slots.card.bg).toContain("var(--mio-surface-container)");
        expect(fluidDarkSurface.slots.card.blurPx).toBe(20);
        expect(fluidDarkSurface.slots.controlRaised.blurPx).toBe(24);
        for (const insetSlot of ["controlInset", "thinking", "codeBlock"] as const) {
          expect(fluidDarkSurface.slots[insetSlot].blurPx).toBe(0);
          expect(fluidDarkSurface.slots[insetSlot].shadow).toBe("none");
        }
      }

      // 新拟态 bevel_strength=0 时关闭 135° 斜面高光边
      const claudeLightInput = catalog.resolveBaseColorInput(
        "claude",
        false,
        null,
        "tonal_spot",
        "standard",
      );
      const neuFlat = neu.compileSurfaces(
        neu.resolveColors(claudeLightInput, { bevel_strength: 0 }),
        false,
        { bevel_strength: 0 },
      );
      expect(neuFlat.slots.card.bgImage).toBeUndefined();
      expect(neuFlat.slots.controlInset.bgImage).toBeUndefined();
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
        show_message_bubble: true,
        avatar_surge: true,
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
        show_message_bubble: true,
        avatar_surge: true,
      });
      expect(isTuningCustomized(fluid.tuningSchema, fallbackCleaned)).toBe(false);
      expect(isTuningCustomized(fluid.tuningSchema, { surface_blur: 28 })).toBe(true);

      // 验证 boolean 与 enum 参数清洗与非法值回落
      const mixedSchema: StyleTuningSchema = [
        {
          kind: "float_range",
          key: "step_val",
          label: "步进",
          min: 0.45,
          max: 0.95,
          step: 0.05,
          defaultValue: 0.65,
        },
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

      // I3 回归：非步进对齐的 defaultValue 在缺省/NaN 回退时必须同样步进对齐，避免 isTuningCustomized 误报 true
      const unalignedDefaultSchema: StyleTuningSchema = [
        {
          kind: "float_range",
          key: "unaligned",
          label: "非对齐默认",
          min: 0.45,
          max: 0.95,
          step: 0.05,
          defaultValue: 0.63,
        },
      ];
      expect(defaultTuningValues(unalignedDefaultSchema)).toEqual({ unaligned: 0.65 });
      expect(sanitizeTuningValues(unalignedDefaultSchema, {})).toEqual({ unaligned: 0.65 });
      expect(sanitizeTuningValues(unalignedDefaultSchema, { unaligned: Number.NaN })).toEqual({
        unaligned: 0.65,
      });
      expect(isTuningCustomized(unalignedDefaultSchema, {})).toBe(false);
      expect(isTuningCustomized(unalignedDefaultSchema, { unaligned: Number.NaN })).toBe(false);
      expect(isTuningCustomized(unalignedDefaultSchema, { unaligned: 0.7 })).toBe(true);
    });

    it("3 套 PreviewCard 纯 Props 渲染零 store 依赖，且 packs/ 下无任何逆向层引用", () => {
      expect(collectInlinePropNames(/^--mio-(?:neu|lg|pack)-/)).toEqual([]);

      const catalog = getColorCatalogFacade();
      const claudeLight = catalog.resolveBaseColorInput("claude", false, null, "tonal_spot", "standard");
      const indigoDark = catalog.resolveBaseColorInput("indigo", true, null, "tonal_spot", "standard");

      for (const pack of getAllStylePacks()) {
        const Preview = pack.PreviewCard;
        const lightView = render(<Preview baseInput={claudeLight} />);
        const lightRoot = lightView.container.firstElementChild as HTMLElement | null;
        expect(lightRoot).not.toBeNull();
        expect(lightRoot?.dataset.stylePackPreview).toBe(pack.id);
        lightView.unmount();

        const darkView = render(<Preview baseInput={indigoDark} />);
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
      const packFiles = collectSourceFiles(PACKS_DIR, [".ts", ".tsx"]);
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

  describe("T02: 切包零残留清理与包级明暗 CSS 引脚 1:1 一致性", () => {
    it("依次切换 mio_neumorphism(dark) → mio_liquid_glass(dark) → mio_fluid(light)，切包零残留", () => {
      const root = document.documentElement;
      const neu = resolveStylePack("mio_neumorphism");
      const lg = resolveStylePack("mio_liquid_glass");
      const fluid = resolveStylePack("mio_fluid");

      const catalog = getColorCatalogFacade();
      const claudeDark = catalog.resolveBaseColorInput("claude", true, null, "tonal_spot", "standard");
      const indigoDark = catalog.resolveBaseColorInput("indigo", true, null, "tonal_spot", "standard");
      const claudeLight = catalog.resolveBaseColorInput("claude", false, null, "tonal_spot", "standard");

      // Step 1: mio_neumorphism (dark)
      applyResolvedStylePackToDocument(neu, claudeDark, {});
      expect(root.dataset.styleKit).toBe("mio_neumorphism");
      expect(root.dataset.mode).toBe("dark");
      expect(root.dataset.suspendsWallpaper).toBeUndefined();
      expect(root.dataset.motionMode).toBe("smooth");
      expect(root.style.getPropertyValue("--mio-font-ui")).toBeTruthy();
      expect(root.style.getPropertyValue("--mio-font-mono")).toBeTruthy();
      expect(root.style.getPropertyValue("--mio-color-transition-duration")).toBe("200ms");
      expect(collectInlinePropNames(/^--mio-neu-/).length).toBeGreaterThan(0);
      expect(collectInlinePropNames(/^--mio-lg-/)).toEqual([]);
      expect(collectInlinePropNames(/^--mio-pack-/)).toEqual([]);

      // Step 2: mio_liquid_glass (dark) — 必须清零全部 --mio-neu-*
      applyResolvedStylePackToDocument(lg, indigoDark, {});
      expect(root.dataset.styleKit).toBe("mio_liquid_glass");
      expect(root.dataset.mode).toBe("dark");
      expect(root.dataset.suspendsWallpaper).toBeUndefined();
      expect(root.dataset.chromeBlur).toBe("live_content");
      expect(root.dataset.motionMode).toBe("expressive");
      expect(root.style.getPropertyValue("--mio-lg-canvas")).toBe("#000000");
      expect(collectInlinePropNames(/^--mio-lg-/).length).toBeGreaterThan(0);
      expect(collectInlinePropNames(/^--mio-neu-/)).toEqual([]);
      expect(collectInlinePropNames(/^--mio-pack-/)).toEqual([]);

      // Step 3: mio_fluid (light) — 必须清零全部 --mio-neu-* / --mio-lg-* / --mio-pack-*
      applyResolvedStylePackToDocument(fluid, claudeLight, {});
      expect(root.dataset.styleKit).toBe("mio_fluid");
      expect(root.dataset.mode).toBe("light");
      expect(root.dataset.suspendsWallpaper).toBeUndefined();
      expect(collectInlinePropNames(/^--mio-neu-/)).toEqual([]);
      expect(collectInlinePropNames(/^--mio-lg-/)).toEqual([]);
      expect(collectInlinePropNames(/^--mio-pack-/)).toEqual([]);

      // 同路径经 useThemeStore 验证亦零残留
      useThemeStore.getState().setColorMode("dark");
      useThemeStore.getState().setStyleKitId("mio_neumorphism");
      expect(collectInlinePropNames(/^--mio-lg-/)).toEqual([]);
      useThemeStore.getState().setStyleKitId("mio_liquid_glass");
      expect(collectInlinePropNames(/^--mio-neu-/)).toEqual([]);
      useThemeStore.getState().setColorMode("light");
      useThemeStore.getState().setStyleKitId("mio_fluid");
      expect(collectInlinePropNames(/^--mio-(?:neu|lg|pack)-/)).toEqual([]);
    });
  });

  describe("Tier1-D1 T01/T02/T03: 内置 3 包 TS 单源编译、暗色特异度契约与动效刻度入包", () => {
    function parseRuleBlocks(css: string): Map<string, Map<string, string>> {
      const cleaned = css.replace(/\/\*[\s\S]*?\*\//g, "");
      const blocks = new Map<string, Map<string, string>>();
      for (const match of cleaned.matchAll(/([^{}]+)\{([^{}]*)\}/g)) {
        const selector = match[1].trim();
        const body = match[2];
        const vars = new Map<string, string>();
        for (const decl of body.matchAll(/(--mio-[a-z0-9-]+)\s*:\s*([^;]+);/g)) {
          vars.set(decl[1], decl[2].trim().replace(/\s+/g, " "));
        }
        blocks.set(selector, vars);
      }
      return blocks;
    }

    it("T01: 内置 3 包全量由 TS 单源编译至 #mio-dynamic-style-kits，83/37 引脚 100% 过检且克隆等价，tokens.css 仅留 30 条物理/布局不变量", () => {
      const fluid = resolveStylePack("mio_fluid");
      const neu = resolveStylePack("mio_neumorphism");
      const lg = resolveStylePack("mio_liquid_glass");

      // 1) controlPins + lightPins/darkPins 各自 100% 自主覆盖全部 121 条 CSS 引脚且全部通过安全校验
      const neuControlEntries = Object.entries(neu.controlPins);
      const lgControlEntries = Object.entries(lg.controlPins);
      const neuLightEntries = Object.entries(neu.lightPins);
      const neuDarkEntries = Object.entries(neu.darkPins);
      const lgLightEntries = Object.entries(lg.lightPins);
      const lgDarkEntries = Object.entries(lg.darkPins);

      expect(REQUIRED_STYLE_PACK_CSS_PIN_KEYS).toHaveLength(121);
      for (const pack of [fluid, neu, lg]) {
        for (const key of REQUIRED_STYLE_PACK_CSS_PIN_KEYS) {
          expect(
            key in pack.controlPins || key in pack.lightPins,
            `${pack.id} light mode 缺失必需引脚: ${key}`,
          ).toBe(true);
          expect(
            key in pack.controlPins || key in pack.darkPins,
            `${pack.id} dark mode 缺失必需引脚: ${key}`,
          ).toBe(true);
        }
      }

      for (const [k] of neuControlEntries) {
        expect(k in (neu.lightPins ?? {}), `neu controlPins 与 lightPins 重复: ${k}`).toBe(false);
        expect(k in (neu.darkPins ?? {}), `neu controlPins 与 darkPins 重复: ${k}`).toBe(false);
      }
      for (const [k] of lgControlEntries) {
        expect(k in (lg.lightPins ?? {}), `lg controlPins 与 lightPins 重复: ${k}`).toBe(false);
        expect(k in (lg.darkPins ?? {}), `lg controlPins 与 darkPins 重复: ${k}`).toBe(false);
      }

      for (const [pin, val] of [
        ...neuControlEntries,
        ...neuLightEntries,
        ...neuDarkEntries,
        ...lgControlEntries,
        ...lgLightEntries,
        ...lgDarkEntries,
      ]) {
        expect(isSafeStyleKitCssValue(val), `内置引脚未通过安全校验: ${pin} = ${val}`).toBe(true);
      }

      // 2) syncDynamicStylePackSheet 无条件编译内置 3 包至 #mio-dynamic-style-kits，全量引脚零静默丢弃
      document.getElementById("mio-dynamic-style-kits")?.remove();
      syncDynamicStylePackSheet();
      const dynamicEl = document.getElementById("mio-dynamic-style-kits");
      expect(dynamicEl).not.toBeNull();
      const sheetText = dynamicEl?.textContent ?? "";
      const sheetBlocks = parseRuleBlocks(sheetText);

      const fluidBase = sheetBlocks.get(':root[data-style-kit="mio_fluid"]');
      const neuBase = sheetBlocks.get(':root[data-style-kit="mio_neumorphism"]');
      const neuLight = sheetBlocks.get(':root[data-style-kit="mio_neumorphism"][data-mode="light"]');
      const neuDark = sheetBlocks.get(':root[data-style-kit="mio_neumorphism"][data-mode="dark"]');
      const lgBase = sheetBlocks.get(':root[data-style-kit="mio_liquid_glass"]');
      const lgLight = sheetBlocks.get(':root[data-style-kit="mio_liquid_glass"][data-mode="light"]');
      const lgDark = sheetBlocks.get(':root[data-style-kit="mio_liquid_glass"][data-mode="dark"]');

      expect(fluidBase).toBeDefined();
      expect(neuBase).toBeDefined();
      expect(neuLight).toBeDefined();
      expect(neuDark).toBeDefined();
      expect(lgBase).toBeDefined();
      expect(lgLight).toBeDefined();
      expect(lgDark).toBeDefined();

      for (const [pin, val] of neuControlEntries) {
        expect(neuBase?.get(pin), `#mio-dynamic-style-kits 缺失 neu controlPin: ${pin}`).toBe(val);
      }
      for (const [pin, val] of neuLightEntries) {
        expect(neuLight?.get(pin), `#mio-dynamic-style-kits 缺失 neu lightPin: ${pin}`).toBe(val);
      }
      for (const [pin, val] of neuDarkEntries) {
        expect(neuDark?.get(pin), `#mio-dynamic-style-kits 缺失 neu darkPin: ${pin}`).toBe(val);
      }
      for (const [pin, val] of lgControlEntries) {
        expect(lgBase?.get(pin), `#mio-dynamic-style-kits 缺失 lg controlPin: ${pin}`).toBe(val);
      }
      for (const [pin, val] of lgLightEntries) {
        expect(lgLight?.get(pin), `#mio-dynamic-style-kits 缺失 lg lightPin: ${pin}`).toBe(val);
      }
      for (const [pin, val] of lgDarkEntries) {
        expect(lgDark?.get(pin), `#mio-dynamic-style-kits 缺失 lg darkPin: ${pin}`).toBe(val);
      }

      // 3) applyResolvedStylePackToDocument 同步触发时同样保持内置 3 包在 #mio-dynamic-style-kits 中
      document.getElementById("mio-dynamic-style-kits")?.remove();
      const claudeLight = getColorCatalogFacade().resolveBaseColorInput(
        "claude",
        false,
        null,
        "tonal_spot",
        "standard",
      );
      applyResolvedStylePackToDocument(neu, claudeLight, {});
      expect(document.getElementById("mio-dynamic-style-kits")?.textContent).toContain(
        ':root[data-style-kit="mio_neumorphism"]',
      );

      // 4) 克隆内置包换自定义 ID，编译出的引脚集合与原内置包 100% 一致（仅选择器 ID 不同）
      const cloneNeu: StylePack = { ...neu, id: "clone_neu" };
      const cloneLg: StylePack = { ...lg, id: "clone_lg" };
      expect(
        buildStyleKitCssRule(cloneNeu).replaceAll('data-style-kit="clone_neu"', 'data-style-kit="mio_neumorphism"'),
      ).toBe(buildStyleKitCssRule(neu));
      expect(
        buildStyleKitCssRule(cloneLg).replaceAll('data-style-kit="clone_lg"', 'data-style-kit="mio_liquid_glass"'),
      ).toBe(buildStyleKitCssRule(lg));

      // 5) tokens.css 仅留 28 条物理/布局不变量，fluidPack 49 条尺寸与动效变量均编译至 :root[data-style-kit="mio_fluid"]
      const tokensCss = fs.readFileSync(path.join(CORE_STYLES_DIR, "tokens.css"), "utf8");
      expect(tokensCss).not.toContain("[data-style-kit");
      const tokenBlocks = parseRuleBlocks(tokensCss);
      const rootVars = tokenBlocks.get(":root");
      expect(rootVars).toBeDefined();
      expect(rootVars!.size).toBe(28);

      const fluidDefault49: Array<[string, string]> = [
        ["--mio-density", String(fluid.tokens.density)],
        ["--mio-top-bar-inset", `${fluid.chromeMeta.topBarHeightPx}px`],
        ["--mio-frame-outer-radius", `${fluid.chromeMeta.frameOuterRadiusPx}px`],
        ...Object.entries(fluid.tokens.typography.scale).map(
          ([k, v]): [string, string] => [`--mio-text-${k}`, `${v}px`],
        ),
        ...Object.entries(fluid.tokens.radii).map(
          ([k, v]): [string, string] => [`--mio-radius-${k}`, `${v}px`],
        ),
        ...Object.entries(fluid.tokens.spacing).map(
          ([k, v]): [string, string] => [`--mio-space-${k}`, `calc(${v}px * var(--mio-density))`],
        ),
        ...Object.entries(fluid.tokens.icons).map(
          ([k, v]): [string, string] => [`--mio-icon-${k}`, `${v}px`],
        ),
        ...Object.entries(fluid.tokens.controls).map(
          ([k, v]): [string, string] => [`--mio-control-h-${k}`, `${v}px`],
        ),
        ["--mio-dialog-ideal-sm", `${fluid.tokens.overlays.dialogIdealSm}px`],
        ["--mio-dialog-ideal-md", `${fluid.tokens.overlays.dialogIdealMd}px`],
        ["--mio-dialog-ideal-lg", `${fluid.tokens.overlays.dialogIdealLg}px`],
        ["--mio-dialog-ideal-max-h", `${fluid.tokens.overlays.dialogIdealMaxH}px`],
        ["--mio-popover-ideal-sm", `${fluid.tokens.overlays.popoverIdealSm}px`],
        ["--mio-popover-ideal-md", `${fluid.tokens.overlays.popoverIdealMd}px`],
        ["--mio-popover-ideal-lg", `${fluid.tokens.overlays.popoverIdealLg}px`],
        ["--mio-popover-ideal-max-h", `${fluid.tokens.overlays.popoverIdealMaxH}px`],
        ["--mio-border-hairline", `${fluid.tokens.borders.hairline}px`],
        ["--mio-border-strong", `${fluid.tokens.borders.strong}px`],
        ["--mio-ease-out", fluid.tokens.motion.easeOut],
        ["--mio-press-duration", `${fluid.tokens.motion.pressDurationMs}ms`],
        ["--mio-press-scale", String(fluid.tokens.motion.pressScale)],
        ["--mio-view-fade-duration", `${fluid.tokens.motion.viewFadeDurationMs}ms`],
      ];
      expect(fluidDefault49).toHaveLength(49);
      for (const [k, v] of fluidDefault49) {
        expect(fluidBase?.get(k), `buildStyleKitCssRule(mio_fluid) 缺失或漂移变量: ${k}`).toBe(v);
        expect(rootVars?.has(k), `tokens.css 不得保留 fluid 专属默认变量: ${k}`).toBe(false);
      }

      // 6) main.tsx 导入顺序固定：core/styles/index.css → ./bootstrapStyleSystem 早于 store 与 App
      const mainTsx = fs.readFileSync(path.join(SRC_ROOT, "main.tsx"), "utf8");
      const indexCssImportIdx = mainTsx.indexOf('"@/designsystem/core/styles/index.css"');
      const bootstrapImportIdx = mainTsx.indexOf('"./bootstrapStyleSystem"');
      const storeImportIdx = mainTsx.indexOf('from "@/store/themeStore"');
      expect(indexCssImportIdx).toBeGreaterThan(-1);
      expect(bootstrapImportIdx).toBeGreaterThan(indexCssImportIdx);
      expect(storeImportIdx).toBeGreaterThan(bootstrapImportIdx);

      const indexCss = fs.readFileSync(path.join(CORE_STYLES_DIR, "index.css"), "utf8");
      for (const retiredImport of [
        "kits/mio-fluid.css",
        "kits/mio-neumorphism.css",
        "kits/mio-liquid-glass.css",
        "packs/neumorphism/neumorphism.css",
        "packs/liquid_glass/liquidGlass.css",
      ]) {
        expect(indexCss).not.toContain(retiredImport);
      }

      // 7) 退役目录 designsystem/theme/ 与历史旧壳文件已物理清退
      for (const retiredRel of [
        "designsystem/theme",
        "shell/DesktopFolderFrame.tsx",
        "shell/MobileShellFrame.tsx",
      ]) {
        expect(fs.existsSync(path.join(SRC_ROOT, retiredRel)), `退役路径未删: ${retiredRel}`).toBe(
          false,
        );
      }
    });

    it("T02: tokens.css 零暗色兜底，中性明暗引脚统一由编译器按 :root[data-style-kit][data-mode] 输出，且自定义 controlPins 不被中性明暗基线反压", () => {
      const tokensCss = fs.readFileSync(path.join(CORE_STYLES_DIR, "tokens.css"), "utf8");
      expect(tokensCss).not.toContain('[data-mode="dark"]');
      expect(tokensCss).not.toContain('[data-mode="light"]');

      const fluid = resolveStylePack("mio_fluid");
      const fluidRuleBlocks = parseRuleBlocks(buildStyleKitCssRule(fluid));
      const fluidCompiledLight = fluidRuleBlocks.get(':root[data-style-kit="mio_fluid"][data-mode="light"]');
      const fluidCompiledDark = fluidRuleBlocks.get(':root[data-style-kit="mio_fluid"][data-mode="dark"]');
      expect(fluidCompiledLight).toBeDefined();
      expect(fluidCompiledDark).toBeDefined();
      expect(fluidCompiledLight!.get("--mio-field-bg")).toBeTruthy();
      expect(fluidCompiledDark!.get("--mio-field-bg")).toBe("rgba(0, 0, 0, 0.24)");

      // 自定义包在 controlPins 覆盖 --mio-field-bg（并从 lightPins/darkPins 移除该键），编译器仅在基础块输出而不被明暗块反压；缺失 lightPins/darkPins 必须 Fail-Closed 抛错
      const { "--mio-field-bg": _lField, ...restLightPins } = fluid.lightPins as Record<string, string>;
      const { "--mio-field-bg": _dField, ...restDarkPins } = fluid.darkPins as Record<string, string>;
      const customFieldPack: StylePack = {
        ...fluid,
        id: "custom_dark_control_pin_pack",
        controlPins: { ...fluid.controlPins, "--mio-field-bg": "#123456" },
        lightPins: restLightPins,
        darkPins: restDarkPins,
      };
      const compiledCustom = buildStyleKitCssRule(customFieldPack);
      const customBlocks = parseRuleBlocks(compiledCustom);
      const customSelector = ':root[data-style-kit="custom_dark_control_pin_pack"]';
      expect(customBlocks.get(customSelector)?.get("--mio-field-bg")).toBe("#123456");
      expect(customBlocks.get(`${customSelector}[data-mode="light"]`)?.has("--mio-field-bg")).toBe(
        false,
      );
      expect(customBlocks.get(`${customSelector}[data-mode="dark"]`)?.has("--mio-field-bg")).toBe(
        false,
      );

      expect(() =>
        buildStyleKitCssRule({
          ...fluid,
          id: "custom_missing_mode_pins_pack",
          lightPins: undefined,
          darkPins: undefined,
        } as unknown as StylePack),
      ).toThrow(StylePackValidationError);
    });

    it("T03: StylePackMotionTokens fastMs/normalMs/slowMs 正常编译为 --mio-motion-*，paradigm === \"instant\" 全输出 0ms，非法数值 Fail-Closed 抛错", () => {
      const fluid = resolveStylePack("mio_fluid");

      // 默认值 140 / 200 / 300
      const fluidCss = buildStyleKitCssRule(fluid);
      expect(fluidCss).toContain("--mio-motion-fast: 140ms;");
      expect(fluidCss).toContain("--mio-motion-normal: 200ms;");
      expect(fluidCss).toContain("--mio-motion-slow: 300ms;");

      // 自定义刻度
      const customMotionPack: StylePack = {
        ...fluid,
        id: "custom_motion_scale",
        tokens: {
          ...fluid.tokens,
          motion: {
            ...fluid.tokens.motion,
            fastMs: 90,
            normalMs: 180,
            slowMs: 360,
          },
        },
      };
      const customCss = buildStyleKitCssRule(customMotionPack);
      expect(customCss).toContain("--mio-motion-fast: 90ms;");
      expect(customCss).toContain("--mio-motion-normal: 180ms;");
      expect(customCss).toContain("--mio-motion-slow: 360ms;");

      // instant 范式强制归 0ms（即使显式声明了非零刻度）
      const instantPack: StylePack = {
        ...customMotionPack,
        id: "custom_motion_instant",
        tokens: {
          ...customMotionPack.tokens,
          motion: {
            ...customMotionPack.tokens.motion,
            paradigm: "instant",
          },
        },
      };
      const instantCss = buildStyleKitCssRule(instantPack);
      expect(instantCss).toContain("--mio-motion-fast: 0ms;");
      expect(instantCss).toContain("--mio-motion-normal: 0ms;");
      expect(instantCss).toContain("--mio-motion-slow: 0ms;");
      expect(instantCss).toContain("--mio-press-duration: 0ms;");
      expect(instantCss).toContain("--mio-view-fade-duration: 0ms;");
      expect(instantCss).toContain("--mio-color-transition-duration: 0ms;");

      // Fail-Closed：敌对非有限/负数输入必须立即抛出 StylePackValidationError，严禁静默钳位/回落
      const badMotionPack: StylePack = {
        ...fluid,
        id: "custom_motion_bad",
        tokens: {
          ...fluid.tokens,
          motion: {
            ...fluid.tokens.motion,
            fastMs: Number.NaN,
            normalMs: Number.POSITIVE_INFINITY,
            slowMs: -50,
          },
        },
      };
      expect(() => buildStyleKitCssRule(badMotionPack)).toThrow(StylePackValidationError);
    });
  });
});
