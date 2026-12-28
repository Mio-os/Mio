import fs from "node:fs";
import path from "node:path";
import { describe, expect, it } from "vitest";
import {
  applyMioThemeToDocument,
  applyResolvedStylePackToDocument,
  buildCompiledPackSlotCssVars,
  buildStyleKitCssRule,
  DEFAULT_STYLE_PACK_ID,
  defaultTuningValues,
  deriveLiquidGlassPalette,
  deriveMonolithPalette,
  fluidPack,
  generateM3Palette,
  getAllStylePacks,
  liquidGlassPack,
  neumorphismPack,
  registerStylePack,
  resolveStylePack,
  STYLE_PACK_LIST,
  SURFACE_SLOTS,
  THEME_PRESET_LIST,
  unregisterStylePack,
  type StylePack,
} from "@/designsystem";
import { useThemeStore } from "@/store/themeStore";

describe("4 通道光学底座与光影派生（StylePack 单源管线）", () => {
  it("纯新拟态母板色学在全 5 套内置主题与极端自定义 M3 种子色下永不漂移至纯白或纯黑", () => {
    for (const preset of THEME_PRESET_LIST) {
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

    // 反例边界：暗色收到异常高亮输入、浅色收到异常暗输入时依然严格钳位回目标明度区间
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
    for (const preset of THEME_PRESET_LIST) {
      const light = deriveLiquidGlassPalette(preset.light, false);
      expect(light.sheet).toBe("#FFFFFF");
      expect(light.glassBg).toContain("rgba(255, 255, 255");

      const dark = deriveLiquidGlassPalette(preset.dark, true);
      expect(dark.canvas).toBe("#000000");
      expect(dark.sheet).not.toBe("#000000");
      expect(dark.glassBg).toContain("rgba(38, 38, 42");
    }
  });

  it("三套内置 StylePack 单源编译表面：内嵌槽焊死零模糊，纯新拟态与液态玻璃正确绑定 4 通道变量", () => {
    expect(STYLE_PACK_LIST.map((p) => p.id)).toEqual([
      "mio_fluid",
      "mio_neumorphism",
      "mio_liquid_glass",
    ]);

    const claudeLight = THEME_PRESET_LIST[0].light;
    const claudeDark = THEME_PRESET_LIST[0].dark;

    const neuDef = defaultTuningValues(neumorphismPack.tuningSchema);
    const neuPal = neumorphismPack.paletteTransform(claudeLight, false, neuDef);
    const neuCompiled = neumorphismPack.compileSurfaces(neuPal, false, neuDef);

    expect(neuCompiled.canvasMode).toBe("monolith");
    expect(neuCompiled.userBubbleFg).toBe("var(--mio-text)");
    for (const slot of SURFACE_SLOTS) {
      expect(neuCompiled.slots[slot].blurPx).toBe(0);
      expect(neuCompiled.slots[slot].bg).toBe("var(--mio-neu-base)");
    }
    expect(neuCompiled.slots.card.shadow).toBe("var(--mio-neu-shadow-card)");
    expect(neuCompiled.slots.card.bgImage).toBe("var(--mio-neu-bevel-raised)");
    expect(neuCompiled.slots.inset.shadow).toBe("var(--mio-neu-shadow-inset)");
    expect(neuCompiled.slots.inset.bgImage).toBe("var(--mio-neu-bevel-inset)");
    expect(neuCompiled.slots.codeBlock.shadow).toBe("var(--mio-neu-shadow-inset)");

    // bevel_strength = 0 时自动关闭通道 4 斜面微描边
    const noBevelPal = neumorphismPack.paletteTransform(claudeDark, true, { bevel_strength: 0 });
    const noBevelCompiled = neumorphismPack.compileSurfaces(noBevelPal, true, { bevel_strength: 0 });
    expect(noBevelCompiled.slots.card.blurPx).toBe(0);
    expect(noBevelCompiled.slots.card.bgImage).toBeUndefined();
    const noBevelVars = buildCompiledPackSlotCssVars(noBevelCompiled);
    expect(noBevelVars["--mio-slot-bg-clip"]).toBe("border-box");

    // 液态玻璃：悬浮控制层（panel/float/pill）开启真透明模糊，正文内容层零模糊高可读
    const lgDef = defaultTuningValues(liquidGlassPack.tuningSchema);
    const lgPal = liquidGlassPack.paletteTransform(claudeDark, true, lgDef);
    const lgCompiled = liquidGlassPack.compileSurfaces(lgPal, true, lgDef);
    expect(lgCompiled.userBubbleFg).toBe("var(--mio-accent-fg)");
    expect(lgCompiled.slots.panel.blurPx).toBe(22);
    expect(lgCompiled.slots.float.blurPx).toBe(25);
    expect(lgCompiled.slots.pill.blurPx).toBe(20);
    for (const opaqueSlot of [
      "card",
      "assistantBubble",
      "userBubble",
      "inset",
      "thinking",
      "codeBlock",
    ] as const) {
      expect(lgCompiled.slots[opaqueSlot].blurPx).toBe(0);
    }
  });

  it("applyMioThemeToDocument 同步派发 data-group-card、data-corner-curve 与光学 CSS 变量，零死属性写入", () => {
    for (const key of Object.keys(document.documentElement.dataset)) {
      delete document.documentElement.dataset[key];
    }
    applyMioThemeToDocument(
      "claude",
      "light",
      null,
      null,
      "tonal_spot",
      "standard",
      "mio_neumorphism",
    );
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
    expect(root.style.getPropertyValue("--mio-slot-bg-clip")).toBe("padding-box, border-box");
    expect(root.style.getPropertyValue("--mio-user-bubble-fg")).toBe("var(--mio-text)");

    applyMioThemeToDocument(
      "indigo",
      "dark",
      null,
      null,
      "tonal_spot",
      "standard",
      "mio_liquid_glass",
    );
    expect(root.dataset.styleKit).toBe("mio_liquid_glass");
    expect(root.dataset.shellVariant).toBeUndefined();
    expect(root.dataset.canvasTheme).toBeUndefined();
    expect(root.dataset.groupCard).toBe("single_hairline_inset");
    expect(root.dataset.cornerCurve).toBe("squircle");
    expect(root.style.getPropertyValue("--mio-lg-canvas")).toBe("#000000");
    expect(root.style.getPropertyValue("--mio-bg")).toBe("#000000");
    expect(root.style.getPropertyValue("--mio-slot-bg-clip")).toBe("border-box");
    expect(root.style.getPropertyValue("--mio-user-bubble-fg")).toBe("var(--mio-accent-fg)");
  });

  it("CPU 插槽热插拔证明：虚拟第 4 套自定义 StylePack 零特判接入全栈管线，通道 2 纸纹与通道 4 斜面正交共存", () => {
    const claudeLight = THEME_PRESET_LIST[0].light;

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
    applyResolvedStylePackToDocument(syntheticCpuPack, claudeLight, false, {}, "standard");
    expect(document.documentElement.dataset.styleKit).toBe("custom_ceramic_cpu");
    expect(document.documentElement.dataset.surfaceCanvas).toBe("monolith");
    expect(document.documentElement.style.getPropertyValue("--mio-radius-md")).toBe("");
    const dynamicSheet = document.getElementById("mio-dynamic-style-kits");
    expect(dynamicSheet?.textContent).toContain(':root[data-style-kit="custom_ceramic_cpu"]');
    expect(dynamicSheet?.textContent).toContain("--mio-radius-md: 17px;");

    const pal = syntheticCpuPack.paletteTransform(claudeLight, false, {});
    const compiled = syntheticCpuPack.compileSurfaces(pal, false, {});
    expect(syntheticCpuPack.suspensions.suspendWallpaper).toBe(true);
    expect(compiled.slots.card.bg).toBe("var(--mio-neu-base)");
    expect(compiled.slots.inset.shadow).toBe("var(--mio-neu-shadow-inset)");

    // 通道 2 纸纹颗粒与通道 4 斜面微描边在同一槽位正交共存（互不覆盖 background-repeat/clip）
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
    const themeDir = path.resolve(__dirname, "../src/designsystem/theme");
    const surfacesCss = fs.readFileSync(path.join(themeDir, "surfaces.css"), "utf8");

    const slotBlocks = surfacesCss.match(/\.mio-slot-[a-z-]+\s*\{[^}]*\}/g) ?? [];
    expect(slotBlocks.length).toBeGreaterThanOrEqual(9);
    for (const block of slotBlocks) {
      expect(block, `槽位严禁声明 position: relative:\n${block}`).not.toMatch(/position\s*:\s*relative/i);
    }

    // 分组卡片拓扑与超椭圆曲率规则全部按能力属性归口至 surfaces.css（所有内置及自定义 StylePack 自动复用）
    expect(surfacesCss).toContain(':root[data-group-card="single_etched"] .mio-group-divided > :not(:last-child)');
    expect(surfacesCss).toContain(':root[data-group-card="single_hairline_inset"] .mio-group-divided > :not(:last-child)');
    expect(surfacesCss).toContain("border-bottom: 0;");
    expect(surfacesCss).toContain("@supports (corner-shape: squircle)");

    // 100% 纯引脚表守门：3 套内置 StylePack 编译产物严禁包含任何类选择器
    for (const pack of STYLE_PACK_LIST) {
      const compiledCss = buildStyleKitCssRule(pack);
      expect(compiledCss).not.toMatch(/\.[a-zA-Z_-][a-zA-Z0-9_-]*\s*\{/);
    }

    // 开放式 StylePack 内核防回归守门：surfaces.css 彻底清除具体风格硬编码，改由通用标准引脚驱动
    expect(surfacesCss).not.toContain("--mio-lg-");
    expect(surfacesCss).not.toContain("--mio-neu-");
    expect(surfacesCss).not.toContain("liquid_glass_oled");
    expect(surfacesCss).not.toContain('[data-surface-canvas="monolith"]');
    expect(surfacesCss).toContain("var(--mio-canvas-bg");
    expect(surfacesCss).toContain("var(--mio-surface-opaque-bg)");
    expect(surfacesCss).toContain("var(--mio-surface-opaque-border)");
    expect(surfacesCss).toContain("var(--mio-surface-opaque-float-shadow)");
    expect(surfacesCss).toContain("var(--mio-surface-opaque-pill-shadow)");

    const neuCompiledCss = buildStyleKitCssRule(neumorphismPack);
    expect(neuCompiledCss).toContain(':root[data-style-kit="mio_neumorphism"][data-mode="dark"]');
    expect(neuCompiledCss).toContain("--mio-canvas-bg: var(--mio-neu-base);");
    const lgCompiledCss = buildStyleKitCssRule(liquidGlassPack);
    expect(lgCompiledCss).toContain(':root[data-style-kit="mio_liquid_glass"][data-mode="dark"]');
    expect(lgCompiledCss).toContain("--mio-canvas-bg: var(--mio-lg-canvas);");
  });

  it("液态玻璃强调色实底用户气泡自动切换高对比链接/行内代码/引用/选区引脚，避免与 --mio-accent 同色隐身", () => {
    applyMioThemeToDocument(
      "claude",
      "light",
      null,
      null,
      "tonal_spot",
      "standard",
      "mio_liquid_glass",
    );
    const root = document.documentElement;
    expect(root.style.getPropertyValue("--mio-user-bubble-link")).toBe("var(--mio-accent-fg)");
    expect(root.style.getPropertyValue("--mio-user-bubble-code-fg")).toBe("var(--mio-accent-fg)");
    expect(root.style.getPropertyValue("--mio-user-bubble-code-bg")).toContain("var(--mio-accent-fg)");
    expect(root.style.getPropertyValue("--mio-user-bubble-quote-border")).toContain("var(--mio-accent-fg)");
    expect(root.style.getPropertyValue("--mio-user-bubble-selection-bg")).toContain("var(--mio-accent-fg)");

    // 切回标准毛玻璃时恢复常规强调色引脚
    applyMioThemeToDocument(
      "claude",
      "light",
      null,
      null,
      "tonal_spot",
      "standard",
      "mio_fluid",
    );
    expect(root.style.getPropertyValue("--mio-user-bubble-link")).toBe("var(--mio-accent)");
    expect(root.style.getPropertyValue("--mio-user-bubble-code-fg")).toBe("var(--mio-accent)");
    expect(root.style.getPropertyValue("--mio-user-bubble-selection-bg")).toContain("var(--mio-accent)");

    const surfacesCss = fs.readFileSync(
      path.resolve(__dirname, "../src/designsystem/theme/surfaces.css"),
      "utf8",
    );
    expect(surfacesCss).toContain(".mio-slot-user-bubble::selection");
    expect(surfacesCss).toContain("var(--mio-user-bubble-selection-bg)");
    expect(surfacesCss).toContain(".mio-slot-user-bubble a");
    expect(surfacesCss).toContain("var(--mio-user-bubble-link)");
    expect(surfacesCss).toContain(".mio-slot-user-bubble code:not(pre code)");
    expect(surfacesCss).toContain(".mio-slot-user-bubble blockquote");
  });

  it("unregisterStylePack 同步回退 useThemeStore 状态与 4 通道 DOM 变量，且 buildStyleKitCssRule 拦截 CSS 注入逃逸", () => {
    const customMonoPack: StylePack = {
      ...neumorphismPack,
      id: "custom_temp_mono",
      label: "临时新拟态",
    };
    registerStylePack(customMonoPack);
    useThemeStore.getState().setStyleKitId("custom_temp_mono");
    expect(useThemeStore.getState().styleKitId).toBe("custom_temp_mono");
    expect(useThemeStore.getState().suspendsWallpaper).toBe(true);
    expect(document.documentElement.dataset.surfaceCanvas).toBe("monolith");

    unregisterStylePack("custom_temp_mono");
    expect(useThemeStore.getState().styleKitId).toBe(DEFAULT_STYLE_PACK_ID);
    expect(useThemeStore.getState().suspendsWallpaper).toBe(false);
    expect(document.documentElement.dataset.styleKit).toBe(DEFAULT_STYLE_PACK_ID);
    expect(document.documentElement.dataset.surfaceCanvas).toBe("ambient");

    // 恶意 controlPins / easeOut 注入载荷必须被编译层拦截，不得拼入生成的 CSS 规则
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
    const rule = buildStyleKitCssRule(maliciousPack);
    expect(rule).toContain("--mio-safe-pin: color-mix(in srgb, var(--mio-accent) 24%, transparent);");
    expect(rule).not.toContain("visibility: hidden");
    expect(rule).not.toContain("position: fixed");
    expect(rule).not.toContain("evil.example");
    expect(rule).not.toContain("opacity: 0");
    expect(rule).toContain("--mio-ease-out: cubic-bezier(0.22, 1, 0.36, 1);");

    // 迟到注册恢复：若 localStorage 保存了启动后才由插件注册的自定义 StylePack 与专属 v4 微调参数，
    // 启动初态安全回退至默认风格，待 registerStylePack 到达后自动恢复用户选中的风格与微调参数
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
    expect(useThemeStore.getState().styleKitId).toBe(DEFAULT_STYLE_PACK_ID);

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
