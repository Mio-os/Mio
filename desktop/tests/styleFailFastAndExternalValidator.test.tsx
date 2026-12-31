import fs from "node:fs";
import path from "node:path";
import { cleanup, render } from "@testing-library/react";
import { afterEach, describe, expect, it } from "vitest";
import { initializeDesktopStyleSystem } from "@/bootstrapStyleSystem";
import {
  applyResolvedStylePackToDocument,
  Button,
  CODE_HIGHLIGHT_KEYS,
  codeHighlightCssVarName,
  getActiveAppliedStylePack,
  getAllStylePacks,
  getColorCatalogFacade,
  getPrimaryStylePackId,
  registerStylePack,
  resetStyleSystemForTest,
  resolveStylePack,
  StylePackValidationError,
  StyleSystemNotInitializedError,
  unregisterStylePack,
  validateResolvedStyleColors,
  type ResolvedStyleColors,
  type StylePack,
  type StyleTuningSchema,
  type SurfaceSlot,
  type SurfaceSlotSpec,
} from "@/designsystem";
import { useThemeStore } from "@/store/themeStore";

const SRC_ROOT = path.resolve(__dirname, "../src");
const DS_ROOT = path.join(SRC_ROOT, "designsystem");
const CORE_STYLES_DIR = path.join(DS_ROOT, "core/styles");

describe("Track B1: 三层无环隔离、Fail-Fast、148 槽 Fail-Closed 校验、L1 外部配色导入与中性默认外壳", () => {
  const tempIds: string[] = [];

  afterEach(() => {
    cleanup();
    initializeDesktopStyleSystem();
    while (tempIds.length > 0) {
      unregisterStylePack(tempIds.pop()!);
    }
    localStorage.clear();
    useThemeStore.getState().reloadFromStorage();
    useThemeStore.getState().setStyleKitId(getPrimaryStylePackId());
  });

  it("T-D01: resetStyleSystemForTest 未装配态调用核心入口与渲染控件全抛 StyleSystemNotInitializedError，且 tokens.css 零静态色板与 fluid 默认", () => {
    expect(fs.existsSync(path.join(DS_ROOT, "theme"))).toBe(false);
    expect(fs.existsSync(path.join(CORE_STYLES_DIR, "tokens.css"))).toBe(true);

    const tokensCss = fs.readFileSync(path.join(CORE_STYLES_DIR, "tokens.css"), "utf8");
    const cleanTokens = tokensCss.replace(/\/\*[\s\S]*?\*\//g, "");
    expect(cleanTokens).not.toContain(':root:where([data-mode="dark"])');
    for (const forbidden of [
      "--mio-bg:",
      "--mio-surface:",
      "--mio-accent:",
      "--mio-text:",
      "--mio-flow-active:",
      "--mio-radius-md:",
      "--mio-motion-fast:",
      "--mio-font-ui:",
      "--mio-field-bg:",
      "--mio-shadow-card:",
      "--mio-btn-primary-bg:",
    ]) {
      expect(cleanTokens, `tokens.css 不得残留静态色板/风格默认: ${forbidden}`).not.toContain(
        forbidden,
      );
    }
    const declCount = Array.from(cleanTokens.matchAll(/--mio-[a-z0-9-]+\s*:/g)).length;
    expect(declCount).toBe(28);

    // surfaces.css / overlays.css / lockscreen.css / controlSockets.css / controls.css / markdown.css 零静态槽位 var() 回退
    const surfacesCss = fs.readFileSync(path.join(CORE_STYLES_DIR, "surfaces.css"), "utf8");
    expect(surfacesCss).not.toMatch(/var\(\s*--mio-slot-[a-z0-9-]+\s*,/);
    expect(surfacesCss).not.toMatch(/var\(\s*--mio-ink-[a-z0-9-]+\s*,/);
    expect(surfacesCss).not.toMatch(/var\(\s*--mio-canvas-bg\s*,/);
    const overlaysCss = fs.readFileSync(path.join(CORE_STYLES_DIR, "overlays.css"), "utf8");
    expect(overlaysCss).not.toContain("--mio-modal-scrim-backdrop:");
    const lockCss = fs.readFileSync(path.join(CORE_STYLES_DIR, "lockscreen.css"), "utf8");
    expect(lockCss).not.toContain("--mio-lock-capsule-backdrop:");
    expect(lockCss).not.toContain("--mio-lock-scrim-backdrop:");
    const socketsCss = fs.readFileSync(path.join(CORE_STYLES_DIR, "controlSockets.css"), "utf8");
    expect(socketsCss).not.toMatch(/var\(\s*--mio-slot-(?:pill|dialog-surface)-bg\s*,/);
    const controlsCss = fs.readFileSync(path.join(CORE_STYLES_DIR, "controls.css"), "utf8");
    expect(controlsCss).not.toMatch(/var\(\s*--mio-(?:press-scale|slot-control-inset-shadow)\s*,/);
    const mdCss = fs.readFileSync(path.join(SRC_ROOT, "shared/render/markdown.css"), "utf8");
    expect(mdCss).not.toMatch(/var\(\s*--mio-slot-code-block-[a-z0-9-]+\s*,/);

    resetStyleSystemForTest();
    expect(() => resolveStylePack("mio_fluid")).toThrow(StyleSystemNotInitializedError);
    expect(() => getActiveAppliedStylePack()).toThrow(StyleSystemNotInitializedError);
    expect(() => getColorCatalogFacade()).toThrow(StyleSystemNotInitializedError);
    expect(() => getPrimaryStylePackId()).toThrow(StyleSystemNotInitializedError);
    expect(() => getAllStylePacks()).toThrow(StyleSystemNotInitializedError);
    expect(() => render(<Button>未装配渲染</Button>)).toThrow(StyleSystemNotInitializedError);
  });

  it("T-D02: registerStylePack 与 stylePackApplier 对非法 ID / CSS 注入 / NaN / 缺色槽 / 缺表面槽整包 Fail-Closed 抛 StylePackValidationError 且零污染", () => {
    const fluid = resolveStylePack(getPrimaryStylePackId());
    const catalog = getColorCatalogFacade();
    const baseInput = catalog.resolveBaseColorInput("claude", false, null, "tonal_spot", "standard");
    applyResolvedStylePackToDocument(fluid, baseInput);

    const packsBefore = getAllStylePacks().map((p) => p.id);
    const styleBefore = document.documentElement.getAttribute("style");
    const sheetBefore = document.getElementById("mio-dynamic-style-kits")?.textContent ?? "";

    const defectivePacks: Array<{ label: string; pack: StylePack }> = [
      { label: "proto id", pack: { ...fluid, id: "__proto__" } },
      { label: "reserved id", pack: { ...fluid, id: "mio_classic" } },
      { label: "duplicate builtin id", pack: { ...fluid, id: "mio_fluid" } },
      { label: "html script tag in id (no newline)", pack: { ...fluid, id: "a</style><script>alert(1)</script>" } },
      { label: "css selector escape in id", pack: { ...fluid, id: 'evil"]{display:none}' } },
      {
        label: "malformed tuningSchema null entry",
        pack: { ...fluid, id: "bad_tuning_null", tuningSchema: [null] as unknown as StyleTuningSchema },
      },
      {
        label: "malformed tuningSchema float_range min > max & step 0",
        pack: {
          ...fluid,
          id: "bad_tuning_range",
          tuningSchema: [
            { kind: "float_range", key: "k", label: "K", min: 2, max: 1, step: 0, defaultValue: 1 },
          ],
        },
      },
      {
        label: "malformed tuningSchema __proto__ key",
        pack: {
          ...fluid,
          id: "bad_tuning_proto",
          tuningSchema: [{ kind: "boolean", key: "__proto__", label: "Bad", defaultValue: false }],
        },
      },
      {
        label: "malformed tuningSchema empty enum options",
        pack: {
          ...fluid,
          id: "bad_tuning_enum",
          tuningSchema: [{ kind: "enum", key: "mode", label: "Mode", options: [], defaultValue: "a" }],
        },
      },
      {
        label: "css url injection in controlPins",
        pack: { ...fluid, id: "bad_url_pin", controlPins: { "--mio-field-bg": "url(https://evil.test/a.png)" } },
      },
      {
        label: "css semicolon injection in fontFamily",
        pack: {
          ...fluid,
          id: "bad_font_semi",
          tokens: {
            ...fluid.tokens,
            typography: { ...fluid.tokens.typography, fontFamily: "Inter; color: red" },
          },
        },
      },
      {
        label: "NaN density",
        pack: { ...fluid, id: "bad_nan_density", tokens: { ...fluid.tokens, density: Number.NaN } },
      },
      {
        label: "missing ResolvedStyleColors.success",
        pack: {
          ...fluid,
          id: "bad_missing_color",
          resolveColors: (input, tuning) => {
            const full = fluid.resolveColors(input, tuning);
            const broken = { ...full } as Partial<ResolvedStyleColors>;
            delete broken.success;
            return broken as ResolvedStyleColors;
          },
        },
      },
      {
        label: "missing flow.thinking",
        pack: {
          ...fluid,
          id: "bad_missing_flow",
          resolveColors: (input, tuning) => {
            const full = fluid.resolveColors(input, tuning);
            return {
              ...full,
              flow: { ...full.flow, thinking: "" },
            };
          },
        },
      },
      {
        label: "missing ink.heading",
        pack: {
          ...fluid,
          id: "bad_missing_ink",
          resolveColors: (input, tuning) => {
            const full = fluid.resolveColors(input, tuning);
            const brokenInk = { ...full.ink } as Record<string, unknown>;
            delete brokenInk.heading;
            return { ...full, ink: brokenInk as ResolvedStyleColors["ink"] };
          },
        },
      },
      {
        label: "illegal core var override in packVars",
        pack: {
          ...fluid,
          id: "bad_pack_var_override",
          resolveColors: (input, tuning) => ({
            ...fluid.resolveColors(input, tuning),
            packVars: { "--mio-bg": "#FF0000" },
          }),
        },
      },
      {
        label: "missing SurfaceSlot codeBlock",
        pack: {
          ...fluid,
          id: "bad_missing_slot",
          compileSurfaces: (colors, isDark, tuning) => {
            const compiled = fluid.compileSurfaces(colors, isDark, tuning);
            const slots = { ...compiled.slots } as Partial<Record<SurfaceSlot, SurfaceSlotSpec>>;
            delete slots.codeBlock;
            return { ...compiled, slots: slots as Record<SurfaceSlot, SurfaceSlotSpec> };
          },
        },
      },
    ];

    for (const { label, pack } of defectivePacks) {
      expect(() => registerStylePack(pack), `应拒载缺陷包: ${label}`).toThrow(
        StylePackValidationError,
      );
      if (label !== "duplicate builtin id") {
        expect(() => applyResolvedStylePackToDocument(pack, baseInput), `applier 应拒载: ${label}`).toThrow(
          StylePackValidationError,
        );
      }
    }

    expect(getAllStylePacks().map((p) => p.id)).toEqual(packsBefore);
    expect(document.documentElement.getAttribute("style")).toBe(styleBefore);
    expect(document.getElementById("mio-dynamic-style-kits")?.textContent ?? "").toBe(sheetBefore);
  });

  it("T-D03: 物理退役 core/externalStylePackValidator.ts，L1 importColorPresetJson 与 148 槽 validateResolvedStyleColors 全量 Fail-Closed", () => {
    expect(fs.existsSync(path.join(DS_ROOT, "core/externalStylePackValidator.ts"))).toBe(false);

    // 1. 148 槽 ResolvedStyleColors 缺槽/非纯色 pinGlow 均 Fail-Closed
    const fluid = resolveStylePack(getPrimaryStylePackId());
    const catalog = getColorCatalogFacade();
    const baseInput = catalog.resolveBaseColorInput("claude", false, null, "tonal_spot", "standard");
    const validColors = fluid.resolveColors(baseInput, {});
    expect(validateResolvedStyleColors(validColors)).toEqual([]);

    const badColors = {
      ...validColors,
      colorScheme: { ...validColors.colorScheme, primary: "not-hex" },
      textColors: { ...validColors.textColors, tertiary: "" },
      extendColors: { ...validColors.extendColors, green9: "rgba(0,0,0,1)" },
      flow: { ...validColors.flow, pinGlow: "0 0 8px currentColor" },
    };
    const issues = validateResolvedStyleColors(badColors);
    const paths = issues.map((i) => i.path);
    expect(paths).toContain("resolvedColors.colorScheme.primary");
    expect(paths).toContain("resolvedColors.textColors.tertiary");
    expect(paths).toContain("resolvedColors.extendColors.green9");
    expect(paths).toContain("resolvedColors.flow.pinGlow");

    // 2. L1 ColorCatalogFacade.importColorPresetJson + useThemeStore.importColorPresetJson 原子导入与失败零脏写
    const validJson = JSON.stringify({
      schemaVersion: "mio.color.preset.v1",
      id: "imported_ocean",
      name: "导入深海",
      mode: "seed",
      colorMode: "one",
      spec: "spec2025",
      variant: "vibrant",
      seeds: ["#2E7D5B"],
      contrastLevel: 0.5,
    });
    const okRes = useThemeStore.getState().importColorPresetJson(validJson);
    expect(okRes.ok).toBe(true);
    expect(useThemeStore.getState().savedColorThemes.some((t) => t.id === "imported_ocean")).toBe(true);
    expect(useThemeStore.getState().activeCustomColorId).toBe("imported_ocean");

    const savedCountBefore = useThemeStore.getState().savedColorThemes.length;
    const rawSavedBefore = localStorage.getItem("mio.desktop.theme.savedColors.v3");
    const badProtoRes = useThemeStore
      .getState()
      .importColorPresetJson(`{"__proto__":{"polluted":true},${validJson.slice(1)}`);
    expect(badProtoRes.ok).toBe(false);
    expect(useThemeStore.getState().savedColorThemes.length).toBe(savedCountBefore);
    expect(localStorage.getItem("mio.desktop.theme.savedColors.v3")).toBe(rawSavedBefore);
  });

  it("T-D04: main.tsx 严格首两行加载 index.css -> bootstrapStyleSystem 早于 useThemeStore/App，且首帧 syncDocument 同步写全 148 槽+9 槽", () => {
    const mainTsx = fs.readFileSync(path.join(SRC_ROOT, "main.tsx"), "utf8");
    const cssIdx = mainTsx.indexOf('"@/designsystem/core/styles/index.css"');
    const bootIdx = mainTsx.indexOf('"./bootstrapStyleSystem"');
    const storeIdx = mainTsx.indexOf('"@/store/themeStore"');
    const appIdx = mainTsx.indexOf('"./App"');
    expect(cssIdx).toBeGreaterThan(-1);
    expect(bootIdx).toBeGreaterThan(cssIdx);
    expect(storeIdx).toBeGreaterThan(bootIdx);
    expect(appIdx).toBeGreaterThan(bootIdx);

    resetStyleSystemForTest();
    document.documentElement.removeAttribute("style");
    initializeDesktopStyleSystem();
    useThemeStore.getState().syncDocument();

    const root = document.documentElement;
    for (const prop of [
      "--mio-bg",
      "--mio-surface",
      "--mio-surface-low",
      "--mio-surface-container",
      "--mio-surface-elevated",
      "--mio-border",
      "--mio-outline",
      "--mio-text",
      "--mio-text-muted",
      "--mio-accent",
      "--mio-accent-fg",
      "--mio-accent-soft",
      "--mio-user-bubble",
      "--mio-user-bubble-fg",
      "--mio-assistant-bubble",
      "--mio-danger",
      "--mio-danger-fg",
      "--mio-danger-soft",
      "--mio-success",
      "--mio-scrim",
      "--mio-ambient-gradient-scrim",
      "--mio-ambient-image-scrim",
      "--mio-switch-thumb",
      "--mio-swatch-ring",
      "--mio-preview-scrim",
      "--mio-folder-trough",
      "--mio-flow-active",
      "--mio-flow-wait",
      "--mio-flow-thinking",
      "--mio-flow-subagent",
      "--mio-flow-pin-glow",
      ...CODE_HIGHLIGHT_KEYS.map(codeHighlightCssVarName),
      "--mio-ink-heading-color",
      "--mio-ink-heading-bg",
      "--mio-ink-metric-color",
      "--mio-ink-metric-bg",
      "--mio-ink-assistant-color",
      "--mio-ink-assistant-bg",
      "--mio-ink-thinking-color",
      "--mio-ink-thinking-bg",
      "--mio-slot-assistant-bubble-bg",
      "--mio-slot-user-bubble-bg",
      "--mio-slot-composer-bg",
      "--mio-slot-thinking-bg",
      "--mio-slot-summary-bg",
      "--mio-slot-code-block-bg",
      "--mio-slot-details-bg",
      "--mio-slot-image-block-bg",
      "--mio-slot-snackbar-success-bg",
      "--mio-slot-snackbar-error-bg",
      "--mio-slot-bottom-bar-bg",
      "--mio-slot-folded-box-bg",
      "--mio-slot-folded-box-dialog-bg",
      "--mio-slot-pill-bg",
      "--mio-slot-card-bg",
      "--mio-slot-card-selected-bg",
      "--mio-slot-control-raised-bg",
      "--mio-slot-control-inset-bg",
      "--mio-slot-dialog-surface-bg",
      "--mio-slot-dialog-inset-bg",
      "--mio-slot-badge-bg",
    ]) {
      expect(root.style.getPropertyValue(prop), `首帧缺少 CSS 变量: ${prop}`).toBeTruthy();
    }
    expect(root.style.getPropertyValue("--mio-flow-pin-active-shadow")).toBe("");
    const sheetText = document.getElementById("mio-dynamic-style-kits")?.textContent ?? "";
    expect(sheetText).toContain(':root[data-style-kit="mio_fluid"]');
    expect(sheetText).toContain(':root[data-style-kit="mio_fluid"][data-mode="dark"]');
  });
});
