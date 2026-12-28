import fs from "node:fs";
import path from "node:path";
import { describe, expect, it } from "vitest";
import {
  applyMioThemeToDocument,
  applyStyleKitToDocument,
  buildComposedSlotCssVars,
  buildStyleKitCssRule,
  buildSurfaceMaterialPack,
  composeSurfacePack,
  DEFAULT_STYLE_KIT_ID,
  deriveLiquidGlassPalette,
  deriveMonolithPalette,
  generateM3Palette,
  getAllStyleKits,
  registerStyleKit,
  resolveSemanticSurfaceVars,
  resolveStyleKit,
  resolveSurfaceMaterialPack,
  STYLE_KIT_LIST,
  STYLE_KITS,
  SURFACE_SLOTS,
  THEME_PRESET_LIST,
  unregisterStyleKit,
  type StyleKitDefinition,
  type SurfacePackRecipe,
} from "@/designsystem";
import { useThemeStore } from "@/store/themeStore";

describe("4 通道光学底座与光影派生（Desktop Phase 1）", () => {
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

  it("三套 StyleKit × 任意材质正交合成：内嵌槽全组合焊死零模糊，纯新拟态与液态玻璃正确绑定 4 通道变量", () => {
    expect(STYLE_KIT_LIST.map((k) => k.id)).toEqual([
      "mio_fluid",
      "mio_neumorphism",
      "mio_liquid_glass",
    ]);

    const neuKit = resolveStyleKit("mio_neumorphism");
    const neuPack = resolveSurfaceMaterialPack("neumorphism", false);
    const neuComposed = composeSurfacePack(neuPack, neuKit);

    expect(neuComposed.canvasMode).toBe("monolith");
    expect(neuComposed.userBubbleFg).toBe("var(--mio-text)");
    for (const slot of SURFACE_SLOTS) {
      expect(neuComposed.slots[slot].blurPx).toBe(0);
      expect(neuComposed.slots[slot].bg).toBe("var(--mio-neu-base)");
    }
    expect(neuComposed.slots.card.shadow).toBe("var(--mio-neu-shadow-card)");
    expect(neuComposed.slots.card.bgImage).toBe("var(--mio-neu-bevel-raised)");
    expect(neuComposed.slots.inset.shadow).toBe("var(--mio-neu-shadow-inset)");
    expect(neuComposed.slots.inset.bgImage).toBe("var(--mio-neu-bevel-inset)");
    expect(neuComposed.slots.codeBlock.shadow).toBe("var(--mio-neu-shadow-inset)");

    // borderOpacity = 0 时自动关闭通道 4 斜面微描边
    const noBevelRecipe: SurfacePackRecipe = {
      id: "custom-neu-flat",
      name: "无斜面压模",
      baseKind: "monolith",
      opacity: 0.7, // 归一器强制钳位为 1
      blurPx: 18, // 归一器强制归零
      grainOpacity: 0.05, // 归一器强制归零
      borderOpacity: 0,
    };
    const noBevelComposed = composeSurfacePack(
      buildSurfaceMaterialPack(noBevelRecipe, true),
      neuKit,
    );
    expect(noBevelComposed.slots.card.blurPx).toBe(0);
    expect(noBevelComposed.slots.card.bgImage).toBeUndefined();
    const noBevelVars = buildComposedSlotCssVars(noBevelComposed);
    expect(noBevelVars["--mio-slot-bg-clip"]).toBe("border-box");

    // 液态玻璃：悬浮控制层（panel/float/pill）开启真透明模糊，正文内容层零模糊高可读
    const lgKit = resolveStyleKit("mio_liquid_glass");
    const lgPack = resolveSurfaceMaterialPack("liquid_glass", true);
    const lgComposed = composeSurfacePack(lgPack, lgKit);
    expect(lgComposed.userBubbleFg).toBe("var(--mio-accent-fg)");
    expect(lgComposed.slots.panel.blurPx).toBe(22);
    expect(lgComposed.slots.float.blurPx).toBe(25);
    expect(lgComposed.slots.pill.blurPx).toBe(20);
    for (const opaqueSlot of [
      "card",
      "assistantBubble",
      "userBubble",
      "inset",
      "thinking",
      "codeBlock",
    ] as const) {
      expect(lgComposed.slots[opaqueSlot].blurPx).toBe(0);
    }
  });

  it("applyMioThemeToDocument 同步派发 data-group-card、data-corner-curve 与光学 CSS 变量", () => {
    applyMioThemeToDocument(
      "claude",
      "light",
      "neumorphism",
      null,
      "tonal_spot",
      "standard",
      "mio_neumorphism",
    );
    const root = document.documentElement;
    expect(root.dataset.styleKit).toBe("mio_neumorphism");
    expect(root.dataset.shellVariant).toBe("monolith_slab");
    expect(root.dataset.groupCard).toBe("single_etched");
    expect(root.dataset.cornerCurve).toBe("circular");
    expect(root.dataset.canvasTheme).toBe("monolith_base");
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
      "liquid_glass",
      null,
      "tonal_spot",
      "standard",
      "mio_liquid_glass",
    );
    expect(root.dataset.styleKit).toBe("mio_liquid_glass");
    expect(root.dataset.shellVariant).toBe("floating_islands");
    expect(root.dataset.groupCard).toBe("single_hairline_inset");
    expect(root.dataset.cornerCurve).toBe("squircle");
    expect(root.dataset.canvasTheme).toBe("liquid_glass_oled");
    expect(root.style.getPropertyValue("--mio-lg-canvas")).toBe("#000000");
    expect(root.style.getPropertyValue("--mio-bg")).toBe("#000000");
    expect(root.style.getPropertyValue("--mio-slot-bg-clip")).toBe("border-box");
    expect(root.style.getPropertyValue("--mio-user-bubble-fg")).toBe("var(--mio-accent-fg)");
  });

  it("CPU 插槽热插拔证明：语义表面校准器 + 虚拟第 4 套自定义 CPU 风格零特判接入全栈管线", () => {
    const claudeLight = THEME_PRESET_LIST[0].light;
    const claudeDark = THEME_PRESET_LIST[0].dark;

    // 1. 标准模式原样透传，零回归
    const std = resolveSemanticSurfaceVars(claudeLight, false, "ambient", "standard");
    expect(std.bg).toBe(claudeLight.bg);
    expect(std.surface).toBe(claudeLight.surface);

    // 2. 正交混搭：liquid_glass_oled 骨相 + monolith 材质时，monolith 同色母板胜出
    const mixed = resolveSemanticSurfaceVars(claudeDark, true, "monolith", "liquid_glass_oled");
    const expectedNeu = deriveMonolithPalette(claudeDark, true);
    expect(mixed.bg).toBe(expectedNeu.base);
    expect(mixed.surface).toBe(expectedNeu.base);
    expect(mixed.surfaceContainer).toBe(expectedNeu.base);

    // 3. 动态注册第 4 套自定义 CPU StyleKit，自动向 <head> 投射 :root[data-style-kit] 槽位规则且零 root.style 内联污染
    const syntheticCpuKit: StyleKitDefinition = {
      ...STYLE_KITS.mio_neumorphism,
      id: "custom_ceramic_cpu",
      label: "陶瓷微浮雕 CPU",
      canvasThemeMode: "monolith_base",
      radii: { ...STYLE_KITS.mio_neumorphism.radii, md: 17 },
    };
    registerStyleKit(syntheticCpuKit);
    expect(getAllStyleKits().some((k) => k.id === "custom_ceramic_cpu")).toBe(true);
    expect(resolveStyleKit("custom_ceramic_cpu").radii.md).toBe(17);

    document.documentElement.removeAttribute("style");
    applyStyleKitToDocument(syntheticCpuKit);
    expect(document.documentElement.dataset.styleKit).toBe("custom_ceramic_cpu");
    expect(document.documentElement.dataset.canvasTheme).toBe("monolith_base");
    expect(document.documentElement.style.getPropertyValue("--mio-radius-md")).toBe("");
    const dynamicSheet = document.getElementById("mio-dynamic-style-kits");
    expect(dynamicSheet?.textContent).toContain(':root[data-style-kit="custom_ceramic_cpu"]');
    expect(dynamicSheet?.textContent).toContain("--mio-radius-md: 17px;");

    const composed = composeSurfacePack(
      resolveSurfaceMaterialPack("neumorphism", false),
      syntheticCpuKit,
    );
    expect(composed.suspendsWallpaper).toBe(true);
    expect(composed.slots.card.bg).toBe("var(--mio-neu-base)");
    expect(composed.slots.inset.shadow).toBe("var(--mio-neu-shadow-inset)");

    // 4. 通道 2 纸纹颗粒与通道 4 斜面微描边在同一槽位正交共存（互不覆盖 background-repeat/clip）
    const hybridComposed = {
      ...composed,
      slots: {
        ...composed.slots,
        card: { ...composed.slots.card, grainOpacity: 0.032 },
      },
    };
    const hybridVars = buildComposedSlotCssVars(hybridComposed);
    expect(hybridVars["--mio-slot-card-bg-image"]).toContain("var(--mio-neu-bevel-raised)");
    expect(hybridVars["--mio-slot-card-bg-repeat"]).toBe("repeat, no-repeat, no-repeat");
    expect(hybridVars["--mio-slot-card-bg-clip"]).toBe("padding-box, padding-box, border-box");

    unregisterStyleKit("custom_ceramic_cpu");
    expect(getAllStyleKits().some((k) => k.id === "custom_ceramic_cpu")).toBe(false);
    expect(document.documentElement.dataset.styleKit).toBe("mio_fluid");
    expect(document.documentElement.dataset.canvasTheme).toBe("standard");
  });

  it("CSS 防回归守门：surfaces.css 槽位禁写 position: relative，两套套件 CSS 为纯 CPU 引脚表且清零 divide-y 底边", () => {
    const themeDir = path.resolve(__dirname, "../src/designsystem/theme");
    const surfacesCss = fs.readFileSync(path.join(themeDir, "surfaces.css"), "utf8");
    const fluidCss = fs.readFileSync(path.join(themeDir, "kits/mio-fluid.css"), "utf8");
    const neuCss = fs.readFileSync(path.join(themeDir, "kits/mio-neumorphism.css"), "utf8");
    const lgCss = fs.readFileSync(path.join(themeDir, "kits/mio-liquid-glass.css"), "utf8");

    const slotBlocks = surfacesCss.match(/\.mio-slot-[a-z-]+\s*\{[^}]*\}/g) ?? [];
    expect(slotBlocks.length).toBeGreaterThanOrEqual(9);
    for (const block of slotBlocks) {
      expect(block, `槽位严禁声明 position: relative:\n${block}`).not.toMatch(/position\s*:\s*relative/i);
    }

    // 分组卡片拓扑与超椭圆曲率规则全部按能力属性归口至 surfaces.css（所有内置及自定义 StyleKit 自动复用）
    expect(surfacesCss).toContain(':root[data-group-card="single_etched"] .mio-group-divided > :not(:last-child)');
    expect(surfacesCss).toContain(':root[data-group-card="single_hairline_inset"] .mio-group-divided > :not(:last-child)');
    expect(surfacesCss).toContain("border-bottom: 0;");
    expect(surfacesCss).toContain('@supports (corner-shape: squircle)');

    // 100% 纯引脚表守门：三套 kits/*.css 与两套 packs/*/*.css 严禁包含任何类选择器（零 .mio-neu-* / .mio-lg-* / 控件覆写）
    const neuPackCss = fs.readFileSync(
      path.join(themeDir, "packs/neumorphism/neumorphism.css"),
      "utf8",
    );
    const lgPackCss = fs.readFileSync(
      path.join(themeDir, "packs/liquid_glass/liquidGlass.css"),
      "utf8",
    );
    for (const kitCss of [fluidCss, neuCss, lgCss, neuPackCss, lgPackCss]) {
      expect(kitCss).not.toMatch(/\.[a-zA-Z_-][a-zA-Z0-9_-]*\s*\{/);
    }

    // 开放式 StylePack 内核防回归守门：surfaces.css 彻底清除具体风格硬编码，改由通用标准引脚驱动，
    // 具体风格的画布与不透明浮层覆写归口至各自 packs/*/*.css 的明暗双态引脚。
    expect(surfacesCss).not.toContain("--mio-lg-");
    expect(surfacesCss).not.toContain("--mio-neu-");
    expect(surfacesCss).not.toContain("liquid_glass_oled");
    expect(surfacesCss).not.toContain('[data-surface-canvas="monolith"]');
    expect(surfacesCss).toContain("var(--mio-canvas-bg");
    expect(surfacesCss).toContain("var(--mio-surface-opaque-bg)");
    expect(surfacesCss).toContain("var(--mio-surface-opaque-border)");
    expect(surfacesCss).toContain("var(--mio-surface-opaque-float-shadow)");
    expect(surfacesCss).toContain("var(--mio-surface-opaque-pill-shadow)");
    expect(neuPackCss).toContain(':root[data-style-kit="mio_neumorphism"][data-mode="dark"]');
    expect(neuPackCss).toContain("--mio-canvas-bg: var(--mio-neu-base);");
    expect(lgPackCss).toContain(':root[data-style-kit="mio_liquid_glass"][data-mode="dark"]');
    expect(lgPackCss).toContain("--mio-canvas-bg: var(--mio-lg-canvas);");
  });

  it("液态玻璃强调色实底用户气泡自动切换高对比链接/行内代码/引用/选区引脚，避免与 --mio-accent 同色隐身", () => {
    applyMioThemeToDocument(
      "claude",
      "light",
      "liquid_glass",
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

    // 切回标准毛玻璃或纯新拟态时恢复常规强调色引脚
    applyMioThemeToDocument(
      "claude",
      "light",
      "glass",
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

  it("unregisterStyleKit 同步回退 useThemeStore 状态与 4 通道 DOM 变量，且 buildStyleKitCssRule 拦截 CSS 注入逃逸", () => {
    const customMonoKit: StyleKitDefinition = {
      ...STYLE_KITS.mio_neumorphism,
      id: "custom_temp_mono",
      label: "临时新拟态",
    };
    registerStyleKit(customMonoKit);
    useThemeStore.getState().setStyleKitId("custom_temp_mono");
    expect(useThemeStore.getState().styleKitId).toBe("custom_temp_mono");
    expect(useThemeStore.getState().suspendsWallpaper).toBe(true);
    expect(document.documentElement.dataset.surfaceCanvas).toBe("monolith");

    unregisterStyleKit("custom_temp_mono");
    expect(useThemeStore.getState().styleKitId).toBe(DEFAULT_STYLE_KIT_ID);
    expect(useThemeStore.getState().suspendsWallpaper).toBe(false);
    expect(document.documentElement.dataset.styleKit).toBe(DEFAULT_STYLE_KIT_ID);
    expect(document.documentElement.dataset.canvasTheme).toBe("standard");
    expect(document.documentElement.dataset.surfaceCanvas).toBe("ambient");

    // 恶意 controlPins / easeOut 注入载荷必须被编译层拦截，不得拼入生成的 CSS 规则
    const maliciousKit: StyleKitDefinition = {
      ...STYLE_KITS.mio_fluid,
      id: 'evil"\n} body { display: none } :root[data-x="',
      motion: {
        ...STYLE_KITS.mio_fluid.motion,
        easeOut: "ease; } body { visibility: hidden",
      },
      controlPins: {
        "--mio-safe-pin": "color-mix(in srgb, var(--mio-accent) 24%, transparent)",
        "--mio-bad-name: 0; } body { opacity: 0; --mio-x": "1",
        "--mio-bad-semi": "10px; position: fixed",
        "--mio-bad-url": "url(https://evil.example/x.png)",
      },
    };
    const rule = buildStyleKitCssRule(maliciousKit);
    expect(rule).toContain("--mio-safe-pin: color-mix(in srgb, var(--mio-accent) 24%, transparent);");
    expect(rule).not.toContain("visibility: hidden");
    expect(rule).not.toContain("position: fixed");
    expect(rule).not.toContain("evil.example");
    expect(rule).not.toContain("opacity: 0");
    expect(rule).toContain("--mio-ease-out: cubic-bezier(0.22, 1, 0.36, 1);");

    // 迟到注册恢复：若 localStorage 保存了启动后才由插件注册的自定义 StyleKit 与专属材质微调，
    // 启动初态安全回退至默认风格，待 registerStyleKit 到达后自动恢复用户选中的风格与受支持材质
    localStorage.setItem("mio.desktop.theme.styleKit.v3", "late_plugin_kit");
    localStorage.setItem(
      "mio.desktop.theme.surfaceByStyle.v3",
      JSON.stringify({
        late_plugin_kit: {
          id: "late_plugin_kit-surface",
          baseKind: "glass",
          blurPx: 28,
          opacity: 0.74,
          grainOpacity: 0.02,
          borderOpacity: 0.24,
        },
      }),
    );
    useThemeStore.getState().reloadFromStorage();
    expect(useThemeStore.getState().styleKitId).toBe(DEFAULT_STYLE_KIT_ID);

    const lateKit: StyleKitDefinition = {
      ...STYLE_KITS.mio_fluid,
      id: "late_plugin_kit",
      label: "延迟加载风格",
    };
    registerStyleKit(lateKit);
    expect(useThemeStore.getState().styleKitId).toBe("late_plugin_kit");
    expect(useThemeStore.getState().activeSurfaceRecipe.blurPx).toBe(28);
    expect(document.documentElement.dataset.styleKit).toBe("late_plugin_kit");
    unregisterStyleKit("late_plugin_kit");
  });
});
