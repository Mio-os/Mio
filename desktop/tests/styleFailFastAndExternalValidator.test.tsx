import fs from "node:fs";
import path from "node:path";
import { cleanup, render } from "@testing-library/react";
import { afterEach, describe, expect, it } from "vitest";
import { initializeDesktopStyleSystem } from "@/bootstrapStyleSystem";
import {
  applyResolvedStylePackToDocument,
  Button,
  getActiveAppliedStylePack,
  getAllStylePacks,
  getColorCatalogFacade,
  getPrimaryStylePackId,
  registerStylePack,
  resetStyleSystemForTest,
  resolveStylePack,
  StylePackValidationError,
  StyleSystemNotInitializedError,
  SURFACE_SLOTS,
  unregisterStylePack,
  validateExternalStylePackPayload,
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

function makeValidExternalV1Payload() {
  const mkColors = (isDark: boolean) => ({
    bg: isDark ? "#121212" : "#FAFAFA",
    surface: isDark ? "#1B1B1B" : "#FFFFFF",
    surfaceLow: isDark ? "#161616" : "#F4F4F4",
    surfaceContainer: isDark ? "#202020" : "#EEEEEE",
    surfaceElevated: isDark ? "#2A2A2A" : "#E5E5E5",
    border: isDark ? "#3A3A3A" : "#D4D4D4",
    outline: isDark ? "#666666" : "#999999",
    text: isDark ? "#F5F5F5" : "#111111",
    textMuted: isDark ? "#A8A8A8" : "#555555",
    accent: isDark ? "#93C5FD" : "#2563EB",
    accentFg: isDark ? "#0A192F" : "#FFFFFF",
    accentSoft: isDark ? "#1E3A5F" : "#DBEAFE",
    accentSoftFg: isDark ? "#DBEAFE" : "#1E3A8A",
    userBubble: isDark ? "#1E3A5F" : "#DBEAFE",
    userBubbleFg: isDark ? "#DBEAFE" : "#1E3A8A",
    assistantBubble: isDark ? "#1B1B1B" : "#FFFFFF",
    danger: isDark ? "#FCA5A5" : "#DC2626",
    dangerFg: isDark ? "#450A0A" : "#FFFFFF",
    dangerSoft: isDark ? "#450A0A" : "#FEE2E2",
    success: isDark ? "#86EFAC" : "#16A34A",
    scrim: isDark ? "rgba(0, 0, 0, 0.56)" : "rgba(0, 0, 0, 0.32)",
    ambientGradientScrim: isDark ? "rgba(0, 0, 0, 0.34)" : "rgba(24, 20, 16, 0.14)",
    ambientImageScrim: isDark ? "rgba(0, 0, 0, 0.42)" : "rgba(24, 20, 16, 0.18)",
    switchThumb: "#FFFFFF",
    swatchRing: "rgba(0, 0, 0, 0.12)",
    swatchInkFg: "#FFFFFF",
    previewScrim: "rgba(0, 0, 0, 0.06)",
    folderTrough: isDark ? "#0D0D0D" : "#E8E8E8",
    flow: {
      active: isDark ? "#60A5FA" : "#2563EB",
      wait: isDark ? "#FBBF24" : "#D97706",
      thinking: isDark ? "#B794F6" : "#7C5CBF",
      subagent: isDark ? "#2DD4BF" : "#0F766E",
      pinActiveShadow: "none",
    },
    ink: {
      heading: { kind: "solid", color: isDark ? "#F5F5F5" : "#111111" },
      metric: { kind: "solid", color: isDark ? "#F5F5F5" : "#111111" },
      assistant: { kind: "solid", color: isDark ? "#F5F5F5" : "#111111" },
      thinking: { kind: "solid", color: isDark ? "#A8A8A8" : "#555555" },
    },
    codeHighlight: {
      fg: isDark ? "#F5F5F5" : "#111111",
      comment: isDark ? "#A8A8A8" : "#555555",
      keyword: isDark ? "#C4B5FD" : "#6D28D9",
      string: isDark ? "#86EFAC" : "#15803D",
      number: isDark ? "#FCD34D" : "#B45309",
      function: isDark ? "#93C5FD" : "#1D4ED8",
      type: isDark ? "#5EEAD4" : "#0F766E",
      operator: isDark ? "#CBD5E1" : "#475569",
      punctuation: isDark ? "#A8A8A8" : "#555555",
      property: isDark ? "#A5B4FC" : "#4338CA",
      tag: isDark ? "#FDA4AF" : "#BE123C",
      link: isDark ? "#7DD3FC" : "#0369A1",
    },
    packVars: {
      "--mio-pack-ext-border": isDark ? "#3A3A3A" : "#D4D4D4",
    },
  });

  const mkSlot = (bg: string, border: string): SurfaceSlotSpec => ({
    bg,
    opaqueBg: bg,
    blurPx: 0,
    border,
    shadow: "none",
    grainOpacity: 0,
  });

  const mkSlots = (isDark: boolean) => {
    const bg = isDark ? "#1B1B1B" : "#FFFFFF";
    const border = isDark ? "#3A3A3A" : "#D4D4D4";
    const slots = {} as Record<SurfaceSlot, SurfaceSlotSpec>;
    for (const s of SURFACE_SLOTS) {
      slots[s] = mkSlot(bg, border);
    }
    return {
      canvasMode: "solid",
      frameBorder: border,
      userBubbleUsesAccentFill: false,
      slots,
    };
  };

  return {
    schemaVersion: 1,
    id: "ext_valid_pack_v1",
    label: "外部验证包",
    description: "纯数据 v1 外部风格包校验样本",
    colorPolicy: "full",
    suspensions: {
      suspendWallpaper: false,
      suspendInkPack: false,
      suspendAvatarSurge: false,
      suspendMessageBubble: false,
      suspendColorTransition: false,
    },
    chromeMeta: {
      topBarHeightPx: 52,
      frameOuterRadiusPx: 14,
      bleedsLiveContent: false,
    },
    tokens: {
      density: 1,
      radii: { xs: 4, sm: 8, md: 12, lg: 16, xl: 20, pill: 9999 },
      spacing: { "2xs": 2, xs: 4, sm: 6, md: 8, compact: 10, base: 12, lg: 16, xl: 20, "2xl": 24 },
      icons: { xs: 14, sm: 16, md: 18, lg: 20, xl: 22 },
      controls: { xs: 28, sm: 32, md: 36, lg: 40 },
      overlays: {
        dialogIdealSm: 376,
        dialogIdealMd: 460,
        dialogIdealLg: 600,
        dialogIdealMaxH: 720,
        popoverIdealSm: 260,
        popoverIdealMd: 300,
        popoverIdealLg: 360,
        popoverIdealMaxH: 420,
      },
      borders: { hairline: 1, strong: 2 },
      typography: {
        fontFamily: 'system-ui, -apple-system, sans-serif',
        monoFontFamily: 'ui-monospace, monospace',
        scale: { "2xs": 10.5, xs: 11.5, sm: 12.5, base: 13, md: 14.5, lg: 16, xl: 20, "2xl": 24 },
      },
      motion: {
        paradigm: "smooth",
        pressFeedback: "scale",
        popoverTransition: "fade",
        colorTransitionMs: 180,
        easeOut: "cubic-bezier(0.22, 1, 0.36, 1)",
        pressDurationMs: 140,
        pressScale: 0.97,
        viewFadeDurationMs: 160,
        fastMs: 140,
        normalMs: 200,
        slowMs: 300,
      },
      cornerCurve: "circular",
      groupCardVariant: "split",
    },
    colors: {
      light: mkColors(false),
      dark: mkColors(true),
    },
    slots: {
      light: mkSlots(false),
      dark: mkSlots(true),
    },
  };
}

describe("Track B1: 三层无环隔离、Fail-Fast、Fail-Closed 校验、v1 外部校验器与中性默认外壳", () => {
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
    expect(declCount).toBe(30);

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
    expect(socketsCss).not.toMatch(/var\(\s*--mio-slot-(?:pill|float)-bg\s*,/);
    const controlsCss = fs.readFileSync(path.join(CORE_STYLES_DIR, "controls.css"), "utf8");
    expect(controlsCss).not.toMatch(/var\(\s*--mio-(?:press-scale|slot-inset-shadow)\s*,/);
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

  it("T-D03: validateExternalStylePackPayload 对合法 v1 载荷返回 ok=true，对缺槽/非法策略/CSS注入/NaN 精确列出缺陷路径", () => {
    const valid = makeValidExternalV1Payload();
    const okFromObj = validateExternalStylePackPayload(valid);
    expect(okFromObj.ok).toBe(true);
    const okFromJson = validateExternalStylePackPayload(JSON.stringify(valid));
    expect(okFromJson.ok).toBe(true);

    const invalidJson = validateExternalStylePackPayload("{broken json");
    expect(invalidJson.ok).toBe(false);

    const badPayload = makeValidExternalV1Payload() as Record<string, unknown>;
    badPayload.schemaVersion = 2;
    badPayload.id = "__proto__";
    badPayload.colorPolicy = "rainbow";
    const colors = badPayload.colors as { light: Record<string, unknown>; dark: Record<string, unknown> };
    delete colors.light.success;
    (colors.dark.flow as Record<string, unknown>).thinking = "";
    delete (colors.light.ink as Record<string, unknown>).assistant;
    colors.light.bg = "url(https://evil.test/bg.png)";
    const slots = badPayload.slots as { dark: { slots: Record<string, unknown> } };
    delete slots.dark.slots.codeBlock;
    (badPayload.tokens as Record<string, unknown>).density = Number.NaN;

    const res = validateExternalStylePackPayload(badPayload);
    expect(res.ok).toBe(false);
    if (!res.ok) {
      const paths = res.errors.map((e) => e.path);
      expect(paths).toContain("schemaVersion");
      expect(paths).toContain("id");
      expect(paths).toContain("colorPolicy");
      expect(paths).toContain("tokens.density");
      expect(paths).toContain("colors.light.success");
      expect(paths).toContain("colors.light.bg");
      expect(paths).toContain("colors.dark.flow.thinking");
      expect(paths).toContain("colors.light.ink.assistant");
      expect(paths).toContain("slots.dark.slots.codeBlock");
    }

    // I2 回归：真实 JSON 字符串含顶层与深层 "__proto__" / "constructor" / "prototype" 必须全树 Fail-Closed 拦截
    const validStr = JSON.stringify(makeValidExternalV1Payload());
    const topProtoJson = `{"__proto__":{"polluted":true},${validStr.slice(1)}`;
    const topProtoRes = validateExternalStylePackPayload(topProtoJson);
    expect(topProtoRes.ok).toBe(false);
    if (!topProtoRes.ok) {
      expect(topProtoRes.errors.some((e) => e.path.includes("__proto__"))).toBe(true);
    }

    const nestedProtoJson = validStr.replace(
      '"radii":{',
      '"radii":{"__proto__":{"evil":1},',
    );
    const nestedProtoRes = validateExternalStylePackPayload(nestedProtoJson);
    expect(nestedProtoRes.ok).toBe(false);
    if (!nestedProtoRes.ok) {
      expect(nestedProtoRes.errors.some((e) => e.path.includes("tokens.radii.__proto__"))).toBe(
        true,
      );
    }
    const parsedNested = JSON.parse(nestedProtoJson) as unknown;
    expect(validateExternalStylePackPayload(parsedNested).ok).toBe(false);
  });

  it("T-D04: main.tsx 严格首两行加载 index.css -> bootstrapStyleSystem 早于 useThemeStore/App，且首帧 syncDocument 同步写全 33 色+9 槽", () => {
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
      "--mio-flow-pin-active-shadow",
      "--mio-ink-heading-color",
      "--mio-ink-heading-bg",
      "--mio-ink-metric-color",
      "--mio-ink-metric-bg",
      "--mio-ink-assistant-color",
      "--mio-ink-assistant-bg",
      "--mio-ink-thinking-color",
      "--mio-ink-thinking-bg",
      "--mio-slot-panel-bg",
      "--mio-slot-card-bg",
      "--mio-slot-float-bg",
      "--mio-slot-inset-bg",
      "--mio-slot-assistant-bubble-bg",
      "--mio-slot-user-bubble-bg",
      "--mio-slot-pill-bg",
      "--mio-slot-thinking-bg",
      "--mio-slot-code-block-bg",
    ]) {
      expect(root.style.getPropertyValue(prop), `首帧缺少 CSS 变量: ${prop}`).toBeTruthy();
    }
    const sheetText = document.getElementById("mio-dynamic-style-kits")?.textContent ?? "";
    expect(sheetText).toContain(':root[data-style-kit="mio_fluid"]');
    expect(sheetText).toContain(':root[data-style-kit="mio_fluid"][data-mode="dark"]');
  });
});
