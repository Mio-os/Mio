import fs from "node:fs";
import path from "node:path";
import { describe, expect, it } from "vitest";
import {
  applyResolvedStylePackToDocument,
  buildCompiledPackSlotCssVars,
  buildStyleKitCssRule,
  defaultTuningValues,
  getAllStylePacks,
  getColorCatalogFacade,
  getPrimaryStylePackId,
  packSupportsCapability,
  registerStylePack,
  resolveStylePack,
  StylePackValidationError,
  SURFACE_SLOTS,
  unregisterStylePack,
  type StylePack,
} from "@/designsystem";
import { generateM3Palette } from "@/designsystem/color/m3Generator";
import { deriveLiquidGlassPalette } from "@/designsystem/packs/liquid_glass/liquidGlassPalette";
import { deriveMonolithPalette } from "@/designsystem/packs/neumorphism/monolithPalette";
import { useThemeStore } from "@/store/themeStore";

function applyPackWithSeed(
  presetId: "claude" | "indigo",
  isDark: boolean,
  packId: string,
) {
  const baseInput = getColorCatalogFacade().resolveBaseColorInput(
    presetId,
    isDark,
    null,
    "tonal_spot",
    "standard",
  );
  return applyResolvedStylePackToDocument(resolveStylePack(packId), baseInput, null);
}

describe("4 通道光学底座与光影派生（StylePack 单源管线）", () => {
  it("纯新拟态母板色学在全 5 套内置主题与极端自定义 M3 种子色下永不漂移至纯白或纯黑", () => {
    for (const preset of getColorCatalogFacade().presets()) {
      const light = deriveMonolithPalette(preset.light, false);
      expect(light.base).not.toBe("#FFFFFF");
      expect(light.baseLuma).toBeGreaterThanOrEqual(0.875);
      expect(light.baseLuma).toBeLessThanOrEqual(0.93);

      const dark = deriveMonolithPalette(preset.dark, true);
      expect(dark.base).not.toBe("#000000");
      expect(dark.baseLuma).toBeGreaterThanOrEqual(0.15);
      expect(dark.baseLuma).toBeLessThanOrEqual(0.225);
    }

    const extremeSeeds = ["#FFFFFF", "#000000", "#FF00AA", "#00FF66", "#1E40AF"];
    for (const seed of extremeSeeds) {
      const m3Light = generateM3Palette(seed, false, "tonal_spot");
      const m3Dark = generateM3Palette(seed, true, "tonal_spot");
      const neuLight = deriveMonolithPalette(m3Light, false);
      const neuDark = deriveMonolithPalette(m3Dark, true);
      expect(neuLight.baseLuma).toBeGreaterThanOrEqual(0.875);
      expect(neuLight.baseLuma).toBeLessThanOrEqual(0.93);
      expect(neuDark.baseLuma).toBeGreaterThanOrEqual(0.15);
      expect(neuDark.baseLuma).toBeLessThanOrEqual(0.225);
    }

    const brightDark = deriveMonolithPalette(
      { bg: "#999999", surfaceContainer: "#888888", surfaceHigh: "#999999" },
      true,
    );
    expect(brightDark.baseLuma).toBeGreaterThanOrEqual(0.15);
    expect(brightDark.baseLuma).toBeLessThanOrEqual(0.225);

    const dimLight = deriveMonolithPalette(
      { bg: "#444444", surfaceContainer: "#555555", surfaceHigh: "#555555" },
      false,
    );
    expect(dimLight.baseLuma).toBeGreaterThanOrEqual(0.875);
    expect(dimLight.baseLuma).toBeLessThanOrEqual(0.93);
  });

  it("液态玻璃派生无色水晶控制层与高对比内容层（暗色真 OLED #000000）", () => {
    for (const preset of getColorCatalogFacade().presets()) {
      const light = deriveLiquidGlassPalette(preset.light, false);
      expect(light.sheet).toBe("#FFFFFF");
      expect(light.glassBg).toContain("rgba(255, 255, 255");

      const dark = deriveLiquidGlassPalette(preset.dark, true);
      expect(dark.canvas).toBe("#000000");
      expect(dark.sheet).not.toBe("#000000");
      expect(dark.glassBg).toContain("rgba(38, 38, 42");
    }
  });

  it("四套内置 StylePack 单源编译表面：内嵌槽焊死零模糊，纯新拟态与液态玻璃正确绑定 4 通道变量", () => {
    expect(getAllStylePacks().map((p) => p.id)).toEqual([
      "mio_fluid",
      "mio_neumorphism",
      "mio_liquid_glass",
      "mio_m3e",
    ]);

    const facade = getColorCatalogFacade();
    const claudeLightInput = facade.resolveBaseColorInput("claude", false, null, "tonal_spot", "standard");
    const claudeDarkInput = facade.resolveBaseColorInput("claude", true, null, "tonal_spot", "standard");
    const neumorphismPack = resolveStylePack("mio_neumorphism");
    const liquidGlassPack = resolveStylePack("mio_liquid_glass");

    const neuDef = defaultTuningValues(neumorphismPack.tuningSchema);
    const neuColors = neumorphismPack.resolveColors(claudeLightInput, neuDef);
    const neuCompiled = neumorphismPack.compileSurfaces(neuColors, false, neuDef);

    expect(neuCompiled.canvasMode).toBe("monolith");
    expect(neuColors.userBubbleFg).toBe(claudeLightInput.palette.text);
    for (const slot of SURFACE_SLOTS) {
      expect(neuCompiled.slots[slot].blurPx).toBe(0);
      expect(neuCompiled.slots[slot].bg).toBe("var(--mio-neu-base)");
    }
    expect(neuCompiled.slots.card.shadow).toBe("var(--mio-neu-shadow-card)");
    expect(neuCompiled.slots.card.bgImage).toBe("var(--mio-neu-bevel-raised)");
    expect(neuCompiled.slots.controlInset.shadow).toBe("var(--mio-neu-shadow-inset)");
    expect(neuCompiled.slots.controlInset.bgImage).toBe("var(--mio-neu-bevel-inset)");
    expect(neuCompiled.slots.codeBlock.shadow).toBe("var(--mio-neu-shadow-inset)");

    const noBevelColors = neumorphismPack.resolveColors(claudeDarkInput, { bevel_strength: 0 });
    const noBevelCompiled = neumorphismPack.compileSurfaces(noBevelColors, true, { bevel_strength: 0 });
    expect(noBevelCompiled.slots.card.blurPx).toBe(0);
    expect(noBevelCompiled.slots.card.bgImage).toBeUndefined();
    const noBevelVars = buildCompiledPackSlotCssVars(noBevelCompiled);
    expect(noBevelVars["--mio-slot-card-bg-clip"]).toBe("border-box");
    expect(noBevelVars["--mio-slot-bg-clip"]).toBeUndefined();

    const lgDef = defaultTuningValues(liquidGlassPack.tuningSchema);
    const lgColors = liquidGlassPack.resolveColors(claudeDarkInput, lgDef);
    const lgCompiled = liquidGlassPack.compileSurfaces(lgColors, true, lgDef);
    expect(lgColors.userBubbleFg).toBe(claudeDarkInput.palette.onPrimary);
    expect(lgCompiled.slots.controlRaised.blurPx).toBe(22);
    expect(lgCompiled.slots.dialogSurface.blurPx).toBe(25);
    expect(lgCompiled.slots.pill.blurPx).toBe(20);
    for (const opaqueSlot of [
      "card",
      "assistantBubble",
      "userBubble",
      "controlInset",
      "thinking",
      "codeBlock",
    ] as const) {
      expect(lgCompiled.slots[opaqueSlot].blurPx).toBe(0);
    }
  });

  it("applyResolvedStylePackToDocument 同步派发 data-group-card、data-corner-curve 与光学 CSS 变量，零死属性写入", () => {
    for (const key of Object.keys(document.documentElement.dataset)) {
      delete document.documentElement.dataset[key];
    }
    const claudeLight = getColorCatalogFacade().findPreset("claude")!.light;
    const indigoDark = getColorCatalogFacade().findPreset("indigo")!.dark;

    applyPackWithSeed("claude", false, "mio_neumorphism");
    const root = document.documentElement;
    expect(root.dataset.styleKit).toBe("mio_neumorphism");
    expect(root.dataset.shellVariant).toBeUndefined();
    expect(root.dataset.canvasTheme).toBeUndefined();
    expect(root.dataset.groupCard).toBe("single_etched");
    expect(root.dataset.cornerCurve).toBe("circular");
    expect(root.dataset.surfaceCanvas).toBe("monolith");
    const neuBase = root.style.getPropertyValue("--mio-neu-base");
    expect(neuBase).toMatch(/^#[0-9A-F]{6}$/);
    expect(root.style.getPropertyValue("--mio-bg")).toBe(neuBase);
    expect(root.style.getPropertyValue("--mio-surface")).toBe(neuBase);
    expect(root.style.getPropertyValue("--mio-surface-container")).toBe(neuBase);
    expect(root.style.getPropertyValue("--mio-slot-control-raised-bg-clip")).toBe("padding-box, border-box");
    expect(root.style.getPropertyValue("--mio-slot-bg-clip")).toBe("");
    expect(root.style.getPropertyValue("--mio-user-bubble-fg")).toBe(claudeLight.text);

    applyPackWithSeed("indigo", true, "mio_liquid_glass");
    expect(root.dataset.styleKit).toBe("mio_liquid_glass");
    expect(root.dataset.shellVariant).toBeUndefined();
    expect(root.dataset.canvasTheme).toBeUndefined();
    expect(root.dataset.groupCard).toBe("single_hairline_inset");
    expect(root.dataset.cornerCurve).toBe("squircle");
    expect(root.style.getPropertyValue("--mio-lg-canvas")).toBe("#000000");
    expect(root.style.getPropertyValue("--mio-bg")).toBe("#000000");
    expect(root.style.getPropertyValue("--mio-slot-control-raised-bg-clip")).toBe("border-box");
    expect(root.style.getPropertyValue("--mio-slot-bg-clip")).toBe("");
    expect(root.style.getPropertyValue("--mio-user-bubble-fg")).toBe(indigoDark.onPrimary);
  });

  it("CPU 插槽热插拔证明：虚拟第 4 套自定义 StylePack 零特判接入全栈管线，通道 2 纸纹与通道 4 斜面正交共存", () => {
    const claudeLightInput = getColorCatalogFacade().resolveBaseColorInput(
      "claude",
      false,
      null,
      "tonal_spot",
      "standard",
    );
    const neumorphismPack = resolveStylePack("mio_neumorphism");

    const syntheticCpuPack: StylePack = {
      ...neumorphismPack,
      id: "custom_ceramic_cpu",
      label: "陶瓷微浮雕 CPU",
      tokens: {
        ...neumorphismPack.tokens,
        radii: { ...neumorphismPack.tokens.radii, md: 17 },
      },
    };
    registerStylePack(syntheticCpuPack);
    expect(getAllStylePacks().some((p) => p.id === "custom_ceramic_cpu")).toBe(true);
    expect(resolveStylePack("custom_ceramic_cpu").tokens.radii.md).toBe(17);

    document.documentElement.removeAttribute("style");
    applyResolvedStylePackToDocument(syntheticCpuPack, claudeLightInput, {});
    expect(document.documentElement.dataset.styleKit).toBe("custom_ceramic_cpu");
    expect(document.documentElement.dataset.surfaceCanvas).toBe("monolith");
    expect(document.documentElement.style.getPropertyValue("--mio-radius-md")).toBe("");
    const dynamicSheet = document.getElementById("mio-dynamic-style-kits");
    expect(dynamicSheet?.textContent).toContain(':root[data-style-kit="custom_ceramic_cpu"]');
    expect(dynamicSheet?.textContent).toContain("--mio-radius-md: 17px;");

    const colors = syntheticCpuPack.resolveColors(claudeLightInput, {});
    const compiled = syntheticCpuPack.compileSurfaces(colors, false, {});
    expect(packSupportsCapability(syntheticCpuPack, "wallpaper")).toBe(false);
    expect(compiled.slots.card.bg).toBe("var(--mio-neu-base)");
    expect(compiled.slots.controlInset.shadow).toBe("var(--mio-neu-shadow-inset)");

    const hybridCompiled = {
      ...compiled,
      slots: {
        ...compiled.slots,
        card: { ...compiled.slots.card, grainOpacity: 0.032 },
      },
    };
    const hybridVars = buildCompiledPackSlotCssVars(hybridCompiled);
    expect(hybridVars["--mio-slot-card-bg-image"]).toContain("var(--mio-neu-bevel-raised)");
    expect(hybridVars["--mio-slot-card-bg-repeat"]).toBe("repeat, no-repeat, no-repeat");
    expect(hybridVars["--mio-slot-card-bg-clip"]).toBe("padding-box, padding-box, border-box");

    unregisterStylePack("custom_ceramic_cpu");
    expect(getAllStylePacks().some((p) => p.id === "custom_ceramic_cpu")).toBe(false);
    expect(document.documentElement.dataset.styleKit).toBe("mio_fluid");
    expect(document.documentElement.dataset.surfaceCanvas).toBe("ambient");
  });

  it("CSS 防回归守门：surfaces.css 槽位禁写 position: relative 且彻底清除具体风格硬编码，内置 3 包纯由 TS 单源编译", () => {
    const coreStylesDir = path.resolve(__dirname, "../src/designsystem/core/styles");
    const surfacesCss = fs.readFileSync(path.join(coreStylesDir, "surfaces.css"), "utf8");

    const slotBlocks = surfacesCss.match(/\.mio-slot-[a-z-]+\s*\{[^}]*\}/g) ?? [];
    expect(slotBlocks.length).toBeGreaterThanOrEqual(21);
    for (const block of slotBlocks) {
      expect(block, `槽位严禁声明 position: relative:\n${block}`).not.toMatch(/position\s*:\s*relative/i);
    }

    expect(surfacesCss).toContain(':root[data-group-card="single_etched"] .mio-group-divided > :not(:last-child)');
    expect(surfacesCss).toContain(':root[data-group-card="single_hairline_inset"] .mio-group-divided > :not(:last-child)');
    expect(surfacesCss).toContain("border-bottom: 0;");
    expect(surfacesCss).toContain("@supports (corner-shape: squircle)");

    for (const pack of getAllStylePacks()) {
      const compiledCss = buildStyleKitCssRule(pack);
      expect(compiledCss).not.toMatch(/\.[a-zA-Z_-][a-zA-Z0-9_-]*\s*\{/);
    }

    expect(surfacesCss).not.toContain("--mio-lg-");
    expect(surfacesCss).not.toContain("--mio-neu-");
    expect(surfacesCss).not.toContain("liquid_glass_oled");
    expect(surfacesCss).not.toContain('[data-surface-canvas="monolith"]');
    expect(surfacesCss).toContain("var(--mio-canvas-bg)");
    expect(surfacesCss).toContain("var(--mio-surface-opaque-bg)");
    expect(surfacesCss).toContain("var(--mio-surface-opaque-border)");
    expect(surfacesCss).toContain("var(--mio-surface-opaque-float-shadow)");
    expect(surfacesCss).toContain("var(--mio-surface-opaque-pill-shadow)");

    const neuCompiledCss = buildStyleKitCssRule(resolveStylePack("mio_neumorphism"));
    expect(neuCompiledCss).toContain(':root[data-style-kit="mio_neumorphism"][data-mode="dark"]');
    expect(neuCompiledCss).toContain("--mio-canvas-bg: var(--mio-neu-base);");
    const lgCompiledCss = buildStyleKitCssRule(resolveStylePack("mio_liquid_glass"));
    expect(lgCompiledCss).toContain(':root[data-style-kit="mio_liquid_glass"][data-mode="dark"]');
    expect(lgCompiledCss).toContain("--mio-canvas-bg: var(--mio-lg-canvas);");
  });

  it("液态玻璃强调色实底用户气泡自动切换高对比链接/行内代码/引用/选区引脚，避免与 --mio-accent 同色隐身", () => {
    applyPackWithSeed("claude", false, "mio_liquid_glass");
    const root = document.documentElement;
    expect(root.style.getPropertyValue("--mio-user-bubble-link")).toBe("var(--mio-accent-fg)");
    expect(root.style.getPropertyValue("--mio-user-bubble-code-fg")).toBe("var(--mio-accent-fg)");
    expect(root.style.getPropertyValue("--mio-user-bubble-code-bg")).toContain("var(--mio-accent-fg)");
    expect(root.style.getPropertyValue("--mio-user-bubble-quote-border")).toContain("var(--mio-accent-fg)");
    expect(root.style.getPropertyValue("--mio-user-bubble-selection-bg")).toContain("var(--mio-accent-fg)");

    applyPackWithSeed("claude", false, "mio_fluid");
    expect(root.style.getPropertyValue("--mio-user-bubble-link")).toBe("var(--mio-accent)");
    expect(root.style.getPropertyValue("--mio-user-bubble-code-fg")).toBe("var(--mio-accent)");
    expect(root.style.getPropertyValue("--mio-user-bubble-selection-bg")).toContain("var(--mio-accent)");

    const surfacesCss = fs.readFileSync(
      path.resolve(__dirname, "../src/designsystem/core/styles/surfaces.css"),
      "utf8",
    );
    expect(surfacesCss).toContain(".mio-slot-user-bubble::selection");
    expect(surfacesCss).toContain("var(--mio-user-bubble-selection-bg)");
    expect(surfacesCss).toContain(".mio-slot-user-bubble a");
    expect(surfacesCss).toContain("var(--mio-user-bubble-link)");
    expect(surfacesCss).toContain(".mio-slot-user-bubble code:not(pre code)");
    expect(surfacesCss).toContain(".mio-slot-user-bubble blockquote");
  });

  it("unregisterStylePack 同步回退 useThemeStore 状态与 4 通道 DOM 变量，且 buildStyleKitCssRule Fail-Closed 拦截 CSS 注入逃逸", () => {
    const fluidPack = resolveStylePack("mio_fluid");
    const neumorphismPack = resolveStylePack("mio_neumorphism");
    const primaryId = getPrimaryStylePackId();

    const customMonoPack: StylePack = {
      ...neumorphismPack,
      id: "custom_temp_mono",
      label: "临时新拟态",
    };
    registerStylePack(customMonoPack);
    useThemeStore.getState().setStyleKitId("custom_temp_mono");
    expect(useThemeStore.getState().styleKitId).toBe("custom_temp_mono");
    expect(useThemeStore.getState().supportsWallpaper).toBe(false);
    expect(document.documentElement.dataset.surfaceCanvas).toBe("monolith");

    unregisterStylePack("custom_temp_mono");
    expect(useThemeStore.getState().styleKitId).toBe(primaryId);
    expect(useThemeStore.getState().supportsWallpaper).toBe(true);
    expect(document.documentElement.dataset.styleKit).toBe(primaryId);
    expect(document.documentElement.dataset.surfaceCanvas).toBe("ambient");

    // 恶意 controlPins / easeOut / ID 注入载荷一律 Fail-Closed 整包抛 StylePackValidationError
    const maliciousPack: StylePack = {
      ...fluidPack,
      id: 'evil"\n} body { display: none } :root[data-x="',
      tokens: {
        ...fluidPack.tokens,
        motion: {
          ...fluidPack.tokens.motion,
          easeOut: "ease; } body { visibility: hidden",
        },
      },
      controlPins: {
        "--mio-safe-pin": "color-mix(in srgb, var(--mio-accent) 24%, transparent)",
        "--mio-bad-name: 0; } body { opacity: 0; --mio-x": "1",
        "--mio-bad-semi": "10px; position: fixed",
        "--mio-bad-url": "url(https://evil.example/x.png)",
      },
    };
    expect(() => buildStyleKitCssRule(maliciousPack)).toThrow(StylePackValidationError);

    localStorage.setItem("mio.desktop.theme.styleKit.v3", "late_plugin_kit");
    localStorage.setItem(
      "mio.desktop.theme.tuningByStyle.v4",
      JSON.stringify({
        late_plugin_kit: {
          surface_blur: 28,
          surface_opacity: 0.74,
          border_strength: 0.25,
        },
      }),
    );
    useThemeStore.getState().reloadFromStorage();
    expect(useThemeStore.getState().styleKitId).toBe(primaryId);

    const latePack: StylePack = {
      ...fluidPack,
      id: "late_plugin_kit",
      label: "延迟加载风格",
    };
    registerStylePack(latePack);
    expect(useThemeStore.getState().styleKitId).toBe("late_plugin_kit");
    expect(useThemeStore.getState().activeTuning.surface_blur).toBe(28);
    expect(document.documentElement.dataset.styleKit).toBe("late_plugin_kit");
    unregisterStylePack("late_plugin_kit");
  });
});
