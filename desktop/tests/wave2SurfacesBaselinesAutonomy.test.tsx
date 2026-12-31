import fs from "node:fs";
import path from "node:path";
import { act, cleanup, fireEvent, render, screen } from "@testing-library/react";
import { useRef, useState } from "react";
import { afterEach, beforeEach, describe, expect, it } from "vitest";
import type { ChatMessage } from "@/api/types";
import {
  applyResolvedStylePackToDocument,
  Badge,
  buildStyleKitCssRule,
  EntityCard,
  EntityIcon,
  getAllStylePacks,
  getColorCatalogFacade,
  ModalDialog,
  packSupportsCapability,
  Popover,
  registerStylePack,
  resolveStyleBoolSetting,
  resolveStylePack,
  setDevStylePacksEnabled,
  showToast,
  StylePackProvider,
  StylePackValidationError,
  StyleTuningPanel,
  SURFACE_SLOTS,
  ToastHost,
  unregisterStylePack,
  validateCompiledPackSurface,
  validateStylePackDefinition,
  type StylePack,
  type StyleTuningSchema,
  type StyleTuningValues,
  type SurfaceSlot,
  type SurfaceSlotSpec,
} from "@/designsystem";
import { computeSelectMenuCoords } from "@/designsystem/components/selectUtils";
import { MessageBubble } from "@/features/chat/timeline/MessageBubble";
import { PreferenceChatPanel } from "@/features/settings/PreferenceOtherPanels";
import { PreferenceVisualPanel } from "@/features/settings/PreferenceVisualPanel";
import { LockScreenBackdropView, useLockscreenBackdropState } from "@/shell/AuthLockBackdrop";
import {
  PREFERENCES_STORAGE_KEY,
  useEffectiveBackground,
  usePreferencesStore,
} from "@/store/preferencesStore";
import { useThemeStore } from "@/store/themeStore";

const SRC_ROOT = path.resolve(__dirname, "../src");
const TOKENS_CSS_PATH = path.join(SRC_ROOT, "designsystem/core/styles/tokens.css");
const KEY_TUNING_V4 = "mio.desktop.theme.tuningByStyle.v4";

const EXPECTED_21_SLOTS: readonly string[] = [
  "assistantBubble",
  "userBubble",
  "composer",
  "thinking",
  "summary",
  "codeBlock",
  "details",
  "imageBlock",
  "snackbarSuccess",
  "snackbarError",
  "bottomBar",
  "foldedBox",
  "foldedBoxDialog",
  "pill",
  "card",
  "cardSelected",
  "controlRaised",
  "controlInset",
  "dialogSurface",
  "dialogInset",
  "badge",
];

function camelToKebab(name: string): string {
  return name.replace(/[A-Z]/g, (m) => `-${m.toLowerCase()}`);
}

function stripComments(src: string): string {
  return src
    .replace(/\/\*[\s\S]*?\*\//g, "")
    .replace(/(^|[^:\\])\/\/[^\n]*/g, "$1");
}

function buildStrictSlotConsumerRe(slot: string): RegExp {
  const kebab = camelToKebab(slot);
  return new RegExp(
    `\\b(?:slot|surfaceSlot)\\s*=\\s*(?:["']${slot}["']|\\{[^}]*["']${slot}["'][^}]*\\})|` +
      `\\bsurfaceSlotClass\\(\\s*["']${slot}["']\\s*\\)|` +
      `\\bmio-slot-${kebab}\\b|--mio-slot-${kebab}-`,
  );
}

function walkSourceFiles(dir: string): string[] {
  const out: string[] = [];
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      if (entry.name === "generated" || entry.name === "__tests__") continue;
      out.push(...walkSourceFiles(full));
    } else if (/\.(?:ts|tsx|css)$/.test(entry.name) && !entry.name.includes(".test.")) {
      out.push(full);
    }
  }
  return out;
}

function makeProbePack(overrides: Partial<StylePack> & { id: string }): StylePack {
  const base = resolveStylePack("mio_fluid");
  return {
    ...base,
    label: overrides.label ?? overrides.id,
    description: overrides.description ?? "Wave 2 试金石测试包",
    ...overrides,
  };
}

describe("Wave 2 Desktop 契约与前置测试题 (T1 / T2 / T3 / T4 / T6 / T7 / T8 / T9 / T14)", () => {
  const tempPackIds: string[] = [];

  function registerTemp(pack: StylePack) {
    tempPackIds.push(pack.id);
    registerStylePack(pack);
  }

  beforeEach(async () => {
    await setDevStylePacksEnabled(false);
    localStorage.clear();
    document.documentElement.removeAttribute("style");
    for (const k of Object.keys(document.documentElement.dataset)) {
      delete document.documentElement.dataset[k];
    }
    usePreferencesStore.getState().resetDefaults();
    useThemeStore.getState().reloadFromStorage();
    useThemeStore.getState().setStyleKitId("mio_fluid");
  });

  afterEach(async () => {
    cleanup();
    while (tempPackIds.length > 0) {
      unregisterStylePack(tempPackIds.pop()!);
    }
    await setDevStylePacksEnabled(false);
    localStorage.clear();
    usePreferencesStore.getState().resetDefaults();
    useThemeStore.getState().reloadFromStorage();
  });

  it("T1: 6 包 × 明暗产出全部 21 槽非空规范并注入合法 DOM CSS 变量，且全仓生产源码 21/21 槽零死槽、零旧槽残留", async () => {
    expect([...SURFACE_SLOTS]).toEqual(EXPECTED_21_SLOTS);
    await setDevStylePacksEnabled(true);
    const catalog = getColorCatalogFacade();
    const packs = getAllStylePacks();
    expect(packs).toHaveLength(6);

    for (const pack of packs) {
      for (const isDark of [false, true]) {
        const input = catalog.resolveBaseColorInput("claude", isDark, null, "tonal_spot", "standard");
        const { compiledSurface } = applyResolvedStylePackToDocument(pack, input, null);
        expect(Object.keys(compiledSurface.slots).sort()).toEqual([...EXPECTED_21_SLOTS].sort());
        for (const slot of SURFACE_SLOTS) {
          const kebab = camelToKebab(slot);
          expect(
            document.documentElement.style.getPropertyValue(`--mio-slot-${kebab}-bg`).trim(),
            `${pack.id}[${isDark}] missing --mio-slot-${kebab}-bg`,
          ).toBeTruthy();
        }
      }
    }

    const allFiles = walkSourceFiles(SRC_ROOT);
    const consumerTexts: string[] = [];
    const legacyHits: string[] = [];
    const LEGACY_SLOT_RE =
      /\bslot\s*=\s*["'](?:panel|float|inset)["']|\bsurfaceSlot\s*=\s*["']float["']|\bmio-slot-(?:panel|float|inset)\b/g;

    for (const file of allFiles) {
      const rel = path.relative(SRC_ROOT, file).replace(/\\/g, "/");
      const rawContent = fs.readFileSync(file, "utf8");
      const content = stripComments(rawContent);
      for (const m of content.matchAll(LEGACY_SLOT_RE)) {
        legacyHits.push(`${rel}: ${m[0]}`);
      }
      const isPackRendererFile =
        /^designsystem\/packs\/(?:[^/]+|dev\/[^/]+)\/(?:controls|composites|chrome|chatStage)\//.test(
          rel,
        );
      if (
        rel === "designsystem/core/surfaceEngine.ts" ||
        rel === "designsystem/components/Surface.tsx" ||
        rel === "designsystem/core/styles/surfaces.css" ||
        (rel.startsWith("designsystem/packs/") && !isPackRendererFile) ||
        rel.startsWith("api/generated/")
      ) {
        continue;
      }
      consumerTexts.push(content);
    }

    expect(legacyHits, `发现未清零的旧槽残留: ${legacyHits.join(", ")}`).toEqual([]);

    // 校验严格正则不会误匹配普通字面量或注释中的死槽
    const thinkingRe = buildStrictSlotConsumerRe("thinking");
    expect(thinkingRe.test(stripComments('if (part.type === "thinking") return null;'))).toBe(false);
    expect(thinkingRe.test(stripComments('// <Surface slot="thinking" />'))).toBe(false);
    expect(thinkingRe.test('<Surface slot="thinking">ok</Surface>')).toBe(true);

    const combined = consumerTexts.join("\n");
    const deadSlots: string[] = [];
    for (const slot of EXPECTED_21_SLOTS) {
      if (!buildStrictSlotConsumerRe(slot).test(combined)) {
        deadSlots.push(slot);
      }
    }
    expect(deadSlots, `发现 0 消费死槽: ${deadSlots.join(", ")}`).toEqual([]);
  });

  it("T2: validateCompiledPackSurface 与 registerStylePack 拒收缺槽（20/21）、旧键（panel/float/inset）与空值槽", () => {
    const fluid = resolveStylePack("mio_fluid");
    const catalog = getColorCatalogFacade();
    const input = catalog.resolveBaseColorInput("claude", false, null, "tonal_spot", "standard");
    const validColors = fluid.resolveColors(input, {});
    const validSurface = fluid.compileSurfaces(validColors, false, {});
    expect(validateCompiledPackSurface(validSurface)).toEqual([]);

    // 1. 缺 1 槽（20/21）
    const missingSlots = { ...validSurface.slots } as Partial<Record<SurfaceSlot, SurfaceSlotSpec>>;
    delete missingSlots.thinking;
    expect(
      validateCompiledPackSurface({ ...validSurface, slots: missingSlots }).some(
        (i) => i.code === "MISSING_SLOT" && i.path.endsWith(".thinking"),
      ),
    ).toBe(true);

    const missingPack = makeProbePack({
      id: "bad_missing_thinking_t2",
      compileSurfaces: (c, d, t) => {
        const s = fluid.compileSurfaces(c, d, t);
        const slots = { ...s.slots } as Partial<Record<SurfaceSlot, SurfaceSlotSpec>>;
        delete slots.thinking;
        return { ...s, slots: slots as Record<SurfaceSlot, SurfaceSlotSpec> };
      },
    });
    expect(() => registerStylePack(missingPack)).toThrow(StylePackValidationError);

    // 2. 携带旧键 panel / float / inset
    for (const legacyKey of ["panel", "float", "inset"] as const) {
      const legacySurface = {
        ...validSurface,
        slots: {
          ...validSurface.slots,
          [legacyKey]: validSurface.slots.card,
        },
      };
      expect(
        validateCompiledPackSurface(legacySurface).some(
          (i) => i.code === "UNKNOWN_SLOT" && i.path.endsWith(`.${legacyKey}`),
        ),
        `应拒绝旧槽键 ${legacyKey}`,
      ).toBe(true);

      const legacyPack = makeProbePack({
        id: `bad_legacy_${legacyKey}_t2`,
        compileSurfaces: (c, d, t) => {
          const s = fluid.compileSurfaces(c, d, t);
          return {
            ...s,
            slots: { ...s.slots, [legacyKey]: s.slots.card } as Record<SurfaceSlot, SurfaceSlotSpec>,
          };
        },
      });
      expect(() => registerStylePack(legacyPack)).toThrow(StylePackValidationError);
    }

    // 3. 空值槽
    const emptySlotPack = makeProbePack({
      id: "bad_empty_slot_t2",
      compileSurfaces: (c, d, t) => {
        const s = fluid.compileSurfaces(c, d, t);
        return {
          ...s,
          slots: { ...s.slots, summary: { ...s.slots.summary, bg: "" } },
        };
      },
    });
    expect(() => registerStylePack(emptySlotPack)).toThrow(StylePackValidationError);
  });

  it("T3: StylePackBaselines 硬底线与异常数值全量 Fail-Closed 拒载，6 套内置包全部合法", async () => {
    await setDevStylePacksEnabled(true);
    for (const pack of getAllStylePacks()) {
      expect(pack.tokens.baselines.touchTargetMinPx).toBeGreaterThanOrEqual(44);
      expect(pack.tokens.baselines.dialogMinWidthPx).toBeGreaterThanOrEqual(240);
      expect(pack.tokens.baselines.pageSideInsetPx).toBeGreaterThanOrEqual(0);
      expect(pack.tokens.baselines.anchorGapPx).toBeGreaterThanOrEqual(0);
      expect(pack.tokens.baselines.viewportEdgeGapPx).toBeGreaterThanOrEqual(4);
      expect(pack.tokens.baselines.avatarSizePx).toBeGreaterThanOrEqual(24);
      expect(pack.tokens.baselines.chatAvatarSizePx).toBeGreaterThanOrEqual(16);
    }

    const base = resolveStylePack("mio_fluid");
    const badBaselines = [
      { label: "touchTargetMinPx < 44", patch: { touchTargetMinPx: 43 } },
      { label: "dialogMinWidthPx < 240", patch: { dialogMinWidthPx: 200 } },
      { label: "viewportEdgeGapPx < 4", patch: { viewportEdgeGapPx: 2 } },
      { label: "anchorGapPx < 0", patch: { anchorGapPx: -1 } },
      { label: "pageSideInsetPx < 0", patch: { pageSideInsetPx: -1 } },
      { label: "avatarSizePx < 24", patch: { avatarSizePx: 20 } },
      { label: "chatAvatarSizePx < 16", patch: { chatAvatarSizePx: 12 } },
      { label: "NaN touchTargetMinPx", patch: { touchTargetMinPx: Number.NaN } },
      { label: "Infinity anchorGapPx", patch: { anchorGapPx: Number.POSITIVE_INFINITY } },
    ] as const;

    for (const { label, patch } of badBaselines) {
      const badPack = makeProbePack({
        id: `bad_baseline_${label.replace(/[^a-z0-9]/gi, "_").toLowerCase()}`,
        tokens: {
          ...base.tokens,
          baselines: { ...base.tokens.baselines, ...patch },
        },
      });
      expect(() => registerStylePack(badPack), `应拒载违规 baseline: ${label}`).toThrow(
        StylePackValidationError,
      );
    }
  });

  it("T4: 自定义 baselines 试金石包驱动 CSS 变量、防窄屏溢屏公式、Popover/selectUtils 实时定位与 EntityIcon 尺寸，tokens.css 零静态兜底", () => {
    const tokensCss = fs.readFileSync(TOKENS_CSS_PATH, "utf8");
    expect(tokensCss).not.toMatch(/--mio-touch-min\s*:/);
    expect(tokensCss).not.toMatch(/--mio-viewport-edge-gap\s*:/);

    const base = resolveStylePack("mio_fluid");
    const customBaselines = {
      touchTargetMinPx: 48,
      dialogMinWidthPx: 320,
      pageSideInsetPx: 24,
      anchorGapPx: 14,
      viewportEdgeGapPx: 20,
      avatarSizePx: 52,
      chatAvatarSizePx: 34,
    };
    const customPack = makeProbePack({
      id: "custom_baselines_probe_t4",
      tokens: {
        ...base.tokens,
        baselines: customBaselines,
        motion: { ...base.tokens.motion, paradigm: "instant", popoverTransition: "instant" },
      },
    });
    registerTemp(customPack);

    const compiledCss = buildStyleKitCssRule(customPack);
    expect(compiledCss).toContain("--mio-touch-min: 48px;");
    expect(compiledCss).toContain(
      "--mio-dialog-min-w: min(calc(100vw - var(--mio-space-2xl)), 320px);",
    );
    expect(compiledCss).toContain("--mio-page-side-inset: 24px;");
    expect(compiledCss).toContain("--mio-anchor-gap: 14px;");
    expect(compiledCss).toContain("--mio-viewport-edge-gap: 20px;");
    expect(compiledCss).toContain("--mio-avatar-size: 52px;");
    expect(compiledCss).toContain("--mio-chat-avatar-size: 34px;");

    act(() => {
      useThemeStore.getState().setStyleKitId(customPack.id);
    });

    // selectUtils 实时读取激活包 anchorGapPx=14 与 viewportEdgeGapPx=20
    const triggerRect = {
      left: 5,
      top: 100,
      right: 120,
      bottom: 136,
      width: 115,
      height: 36,
      x: 5,
      y: 100,
      toJSON: () => ({}),
    } as DOMRect;
    const coords = computeSelectMenuCoords(triggerRect, "left", 200, 120, false);
    expect(coords.left).toBe(20);
    expect(coords.top).toBe(136 + 14);

    // Popover 实时读取激活包 anchorGapPx=14
    const owDesc = Object.getOwnPropertyDescriptor(HTMLElement.prototype, "offsetWidth");
    const ohDesc = Object.getOwnPropertyDescriptor(HTMLElement.prototype, "offsetHeight");
    Object.defineProperty(HTMLElement.prototype, "offsetWidth", { configurable: true, get: () => 200 });
    Object.defineProperty(HTMLElement.prototype, "offsetHeight", { configurable: true, get: () => 100 });
    try {
      function PopoverBaselineProbe() {
        const anchorRef = useRef<HTMLButtonElement>(null);
        return (
          <div>
            <button
              type="button"
              ref={(el) => {
                anchorRef.current = el;
                if (!el) return;
                el.getBoundingClientRect = () => ({
                  left: 300,
                  top: 80,
                  right: 336,
                  bottom: 116,
                  width: 36,
                  height: 36,
                  x: 300,
                  y: 80,
                  toJSON: () => ({}),
                });
              }}
            >
              锚点
            </button>
            <Popover open={true} onClose={() => {}} anchorRef={anchorRef} align="right" side="bottom">
              <div>内容</div>
            </Popover>
          </div>
        );
      }
      const popView = render(<PopoverBaselineProbe />);
      const popShell = document.body.querySelector(".mio-slot-dialog-surface") as HTMLElement;
      expect(popShell).not.toBeNull();
      expect(popShell.style.top).toBe(`${116 + 14}px`);
      popView.unmount();
    } finally {
      if (owDesc) Object.defineProperty(HTMLElement.prototype, "offsetWidth", owDesc);
      if (ohDesc) Object.defineProperty(HTMLElement.prototype, "offsetHeight", ohDesc);
    }

    // EntityIcon 默认未传 size 时消费 --mio-avatar-size
    const iconView = render(
      <StylePackProvider pack={customPack}>
        <EntityIcon name="Mio" />
      </StylePackProvider>,
    );
    const iconEl = iconView.container.firstElementChild as HTMLElement;
    expect(iconEl.style.width).toBe("var(--mio-avatar-size)");
    expect(iconEl.style.height).toBe("var(--mio-avatar-size)");
    iconView.unmount();
  });

  it("T6: colorPolicy='locked' 与 capabilities 含 'ink_pack' 互斥，Fail-Closed 拒载", () => {
    const contradictoryPack = makeProbePack({
      id: "bad_locked_with_ink_t6",
      colorPolicy: "locked",
      capabilities: ["ink_pack"],
    });
    expect(() => registerStylePack(contradictoryPack)).toThrow(StylePackValidationError);
  });

  it("T7: 切至无 wallpaper 能力 OS（mio_neumorphism）屏蔽壁纸渲染与入口且零暂挂横幅、保留用户壁纸存储，切回 mio_fluid 立即恢复", () => {
    const prefs = usePreferencesStore.getState();
    prefs.update("bgSourcePolicy", "local");
    prefs.update("bgMode", "image");
    prefs.update("bgImageSource", "url");
    prefs.update("bgImageUrl", "https://example.com/wave2-wall.webp");

    function BgAndLockProbe() {
      const bg = useEffectiveBackground();
      const lockState = useLockscreenBackdropState(null);
      return (
        <div>
          <div data-testid="bg-probe" data-mode={bg.bgMode} data-url={bg.activeImageUrl} />
          <LockScreenBackdropView state={lockState} />
        </div>
      );
    }

    const view = render(
      <>
        <BgAndLockProbe />
        <PreferenceVisualPanel />
      </>,
    );

    expect(screen.getByTestId("bg-probe").getAttribute("data-mode")).toBe("image");
    expect(screen.getByTestId("bg-probe").getAttribute("data-url")).toBe("https://example.com/wave2-wall.webp");
    expect(document.documentElement.dataset.richBg).toBe("true");
    expect(screen.getByText("聊天背景")).toBeTruthy();

    act(() => {
      useThemeStore.getState().setStyleKitId("mio_neumorphism");
    });

    expect(packSupportsCapability(resolveStylePack("mio_neumorphism"), "wallpaper")).toBe(false);
    expect(screen.getByTestId("bg-probe").getAttribute("data-mode")).toBe("default");
    expect(screen.getByTestId("bg-probe").getAttribute("data-url")).toBe("");
    expect(document.documentElement.dataset.richBg).toBe("false");
    expect(screen.queryByText("聊天背景")).toBeNull();
    expect(screen.queryByText(/已暂挂/)).toBeNull();
    expect(view.container.querySelector(".mio-lock-ambient-orbs")).toBeNull();

    // 用户壁纸原样保留
    expect(usePreferencesStore.getState().bgMode).toBe("image");
    expect(usePreferencesStore.getState().bgImageUrl).toBe("https://example.com/wave2-wall.webp");

    act(() => {
      useThemeStore.getState().setStyleKitId("mio_fluid");
    });

    expect(screen.getByTestId("bg-probe").getAttribute("data-mode")).toBe("image");
    expect(screen.getByTestId("bg-probe").getAttribute("data-url")).toBe("https://example.com/wave2-wall.webp");
    expect(document.documentElement.dataset.richBg).toBe("true");
    expect(screen.getByText("聊天背景")).toBeTruthy();
  });

  it("T8: 0.0.2 Clean Break 静默忽略旧全局开关、OS 间完全隔离，且对 dev_eink/dev_brutalist 注入脏键与 __proto__ 恒返 false 且零污染", async () => {
    await setDevStylePacksEnabled(true);

    // 1. 旧 localStorage 残留 showMessageBubble/avatarSurge 静默忽略且不影响 mio_fluid 默认值
    localStorage.setItem(
      PREFERENCES_STORAGE_KEY,
      JSON.stringify({ showMessageBubble: false, avatarSurge: false, fontSize: 16 }),
    );
    const fluid = resolveStylePack("mio_fluid");
    const m3e = resolveStylePack("mio_m3e");
    expect(resolveStyleBoolSetting(fluid, useThemeStore.getState().activeTuning, "show_message_bubble")).toBe(true);
    expect(resolveStyleBoolSetting(fluid, useThemeStore.getState().activeTuning, "avatar_surge")).toBe(true);

    // 2. OS 间独立隔离：在 mio_fluid 关闭 show_message_bubble 不串写 mio_m3e
    act(() => {
      useThemeStore.getState().setStyleTuningValue("show_message_bubble", false);
    });
    expect(resolveStyleBoolSetting(fluid, useThemeStore.getState().activeTuning, "show_message_bubble")).toBe(false);
    act(() => {
      useThemeStore.getState().setStyleKitId("mio_m3e");
    });
    expect(resolveStyleBoolSetting(m3e, useThemeStore.getState().activeTuning, "show_message_bubble")).toBe(true);

    // 3. 敌对脏存储注入 dev_eink & dev_brutalist + __proto__
    localStorage.setItem(
      KEY_TUNING_V4,
      '{"dev_eink":{"show_message_bubble":true,"avatar_surge":true,"__proto__":{"polluted":true}},"dev_brutalist":{"show_message_bubble":true,"avatar_surge":true}}',
    );
    useThemeStore.getState().reloadFromStorage();

    for (const lockedId of ["dev_eink", "dev_brutalist"] as const) {
      act(() => {
        useThemeStore.getState().setStyleKitId(lockedId);
      });
      const pack = resolveStylePack(lockedId);
      const tuning = useThemeStore.getState().activeTuning;
      expect(resolveStyleBoolSetting(pack, tuning, "show_message_bubble")).toBe(false);
      expect(resolveStyleBoolSetting(pack, tuning, "avatar_surge")).toBe(false);
      expect(
        resolveStyleBoolSetting(pack, { show_message_bubble: true, avatar_surge: true }, "show_message_bubble"),
      ).toBe(false);
      expect(resolveStyleBoolSetting(pack, tuning, "__proto__")).toBe(false);
    }
    expect(({} as Record<string, unknown>).polluted).toBeUndefined();
  });

  it("T9: dev_eink 文档流无气泡无涌动，PreferenceChatPanel 彻底清零旧全局开关与暂挂横幅，mio_fluid 自治切换即时反映至聊天舞台", async () => {
    await setDevStylePacksEnabled(true);

    const assistantMsg: ChatMessage = {
      id: "msg-t9-assistant",
      role: "Assistant",
      parts: [{ type: "text", content: "自治开关测试正文" }],
      slotOrder: 0,
      versionIndex: 0,
      isSelected: true,
      source: "assistant",
    };

    const chatPanelView = render(<PreferenceChatPanel />);
    expect(screen.queryByText("消息气泡卡片")).toBeNull();
    expect(screen.queryByText("消息生成时的头像涌动")).toBeNull();
    expect(screen.queryByText(/已暂挂/)).toBeNull();
    chatPanelView.unmount();

    const view = render(
      <>
        <PreferenceVisualPanel />
        <div data-testid="t9-chat-stage">
          <MessageBubble message={assistantMsg} streaming={true} />
        </div>
      </>,
    );
    const chatStage = view.getByTestId("t9-chat-stage");

    // mio_fluid 默认开启气泡与涌动
    expect(chatStage.querySelector(".mio-slot-assistant-bubble")).not.toBeNull();
    expect(chatStage.querySelector(".mio-avatar-surge")).not.toBeNull();

    // 在 StyleTuningPanel 内关闭 show_message_bubble 与 avatar_surge，即时反映到聊天舞台
    fireEvent.click(screen.getByRole("button", { name: /风格参数微调/ }));
    fireEvent.click(screen.getByRole("switch", { name: "消息气泡卡片" }));
    fireEvent.click(screen.getByRole("switch", { name: "消息生成时的头像涌动" }));
    expect(chatStage.querySelector(".mio-slot-assistant-bubble")).toBeNull();
    expect(chatStage.querySelector(".mio-avatar-surge")).toBeNull();

    // 切回开启，再切至 dev_eink 恒为无气泡无涌动文档流
    fireEvent.click(screen.getByRole("switch", { name: "消息气泡卡片" }));
    fireEvent.click(screen.getByRole("switch", { name: "消息生成时的头像涌动" }));
    expect(chatStage.querySelector(".mio-slot-assistant-bubble")).not.toBeNull();
    expect(chatStage.querySelector(".mio-avatar-surge")).not.toBeNull();

    act(() => {
      useThemeStore.getState().setStyleKitId("dev_eink");
    });
    expect(chatStage.querySelector(".mio-slot-assistant-bubble")).toBeNull();
    expect(chatStage.querySelector(".mio-avatar-surge")).toBeNull();
  });

  it("T14: EntityCard active 态挂载 cardSelected 无内联 borderColor，ToastHost 挂载 snackbarSuccess/Error，ModalDialog 挂载 dialogSurface 与 --mio-dialog-min-w", () => {
    // 1. EntityCard active=true 切槽 mio-slot-card-selected 且无内联 borderColor
    const cardView = render(
      <>
        <EntityCard data-testid="card-idle">普通卡片</EntityCard>
        <EntityCard data-testid="card-active" active>
          选中卡片
        </EntityCard>
      </>,
    );
    const idleCard = screen.getByTestId("card-idle");
    const activeCard = screen.getByTestId("card-active");
    expect(idleCard.className).toContain("mio-slot-card");
    expect(idleCard.className).not.toContain("mio-slot-card-selected");
    expect(activeCard.className).toContain("mio-slot-card-selected");
    expect(activeCard.style.borderColor).toBe("");
    cardView.unmount();

    // 2. ToastHost success & error 分别挂载 mio-slot-snackbar-success / mio-slot-snackbar-error
    const toastView = render(<ToastHost />);
    act(() => {
      showToast("保存成功", "success", 60_000);
      showToast("操作失败", "error", 60_000);
    });
    const successToast = document.body.querySelector('[data-mio-toast="success"]') as HTMLElement;
    const errorToast = document.body.querySelector('[data-mio-toast="error"]') as HTMLElement;
    expect(successToast).not.toBeNull();
    expect(errorToast).not.toBeNull();
    expect(successToast.className).toContain("mio-slot-snackbar-success");
    expect(errorToast.className).toContain("mio-slot-snackbar-error");
    toastView.unmount();

    // 3. ModalDialog 挂载 mio-slot-dialog-surface 与 min-w-[var(--mio-dialog-min-w)]，清除 .mio-modal-surface
    const modalView = render(
      <ModalDialog open={true} onClose={() => {}} dialogTestId="wave2-modal">
        <div>弹窗内容</div>
      </ModalDialog>,
    );
    const modalEl = screen.getByTestId("wave2-modal");
    expect(modalEl.className).toContain("mio-slot-dialog-surface");
    expect(modalEl.className).toContain("min-w-[var(--mio-dialog-min-w)]");
    expect(modalEl.className).not.toContain("mio-slot-float");
    expect(modalEl.className).not.toContain("mio-modal-surface");
    modalView.unmount();

    // 4. Badge neutral 仅挂载 mio-slot-badge（零 .mio-badge-neutral 级联覆写），且 einkPalette 零跨包导入
    const badgeView = render(<Badge tone="neutral">中性标签</Badge>);
    const badgeEl = badgeView.getByText("中性标签");
    expect(badgeEl.className).toContain("mio-slot-badge");
    expect(badgeEl.className).not.toContain("mio-badge-neutral");
    badgeView.unmount();

    const controlSocketsCss = fs.readFileSync(
      path.join(SRC_ROOT, "designsystem/core/styles/controlSockets.css"),
      "utf8",
    );
    expect(controlSocketsCss).not.toContain(".mio-badge-neutral");
    const compilerTs = fs.readFileSync(
      path.join(SRC_ROOT, "designsystem/core/styleKitCssCompiler.ts"),
      "utf8",
    );
    expect(compilerTs).not.toContain("--mio-badge-neutral-");
    const einkPaletteTs = fs.readFileSync(
      path.join(SRC_ROOT, "designsystem/packs/dev/einkPalette.ts"),
      "utf8",
    );
    expect(einkPaletteTs).not.toContain("brutalistPalette");
  });

  it("P2-2: StyleTuningPanel 分组渲染与 visibleWhen 实时显隐，validateStylePackDefinition 拒收非法 section / 悬空或自引用 visibleWhen.key", () => {
    const schema: StyleTuningSchema = [
      {
        kind: "boolean",
        key: "enable_glow",
        label: "启用外光晕",
        section: "surface",
        defaultValue: false,
      },
      {
        kind: "float_range",
        key: "glow_radius",
        label: "光晕半径",
        section: "surface",
        min: 0,
        max: 24,
        step: 2,
        defaultValue: 8,
        visibleWhen: { key: "enable_glow", equals: true },
      },
      {
        kind: "boolean",
        key: "show_message_bubble",
        label: "消息气泡卡片",
        section: "chat",
        defaultValue: true,
      },
    ];

    function TuningHarness() {
      const [vals, setVals] = useState<StyleTuningValues>({
        enable_glow: false,
        glow_radius: 8,
        show_message_bubble: true,
      });
      return (
        <StyleTuningPanel
          schema={schema}
          values={vals}
          isCustomized={false}
          defaultExpanded
          onChange={(k, v) => setVals((prev) => ({ ...prev, [k]: v }))}
          onReset={() => {}}
        />
      );
    }

    const panelView = render(<TuningHarness />);
    expect(panelView.getByText("材质与表面")).toBeTruthy();
    expect(panelView.getByText("聊天与消息")).toBeTruthy();
    expect(panelView.queryByText("光晕半径")).toBeNull();

    fireEvent.click(panelView.getByRole("switch", { name: "启用外光晕" }));
    expect(panelView.getByText("光晕半径")).toBeTruthy();

    fireEvent.click(panelView.getByRole("switch", { name: "启用外光晕" }));
    expect(panelView.queryByText("光晕半径")).toBeNull();
    panelView.unmount();

    const base = resolveStylePack("mio_fluid");
    const badSectionIssues = validateStylePackDefinition(
      makeProbePack({
        id: "bad_section_p2",
        tuningSchema: [
          {
            kind: "boolean",
            key: "k1",
            label: "Bad Section",
            section: "invalid_sec" as unknown as "surface",
            defaultValue: false,
          },
        ],
      }),
    );
    expect(badSectionIssues.some((i) => i.path === "tuningSchema[0].section")).toBe(true);

    const danglingVwIssues = validateStylePackDefinition(
      makeProbePack({
        id: "bad_dangling_vw_p2",
        tuningSchema: [
          {
            kind: "boolean",
            key: "child_opt",
            label: "Child",
            defaultValue: true,
            visibleWhen: { key: "missing_parent", equals: true },
          },
        ],
      }),
    );
    expect(
      danglingVwIssues.some(
        (i) => i.path === "tuningSchema[0].visibleWhen.key" && i.code === "UNKNOWN_KEY",
      ),
    ).toBe(true);

    const selfVwPack = makeProbePack({
      id: "bad_self_vw_p2",
      tuningSchema: [
        {
          kind: "boolean",
          key: "self_opt",
          label: "Self",
          defaultValue: true,
          visibleWhen: { key: "self_opt", equals: true },
        },
      ],
    });
    expect(
      validateStylePackDefinition(selfVwPack).some(
        (i) => i.path === "tuningSchema[0].visibleWhen.key" && i.code === "INVALID_KEY",
      ),
    ).toBe(true);
    expect(() => registerStylePack(selfVwPack)).toThrow(StylePackValidationError);
    expect(base.id).toBe("mio_fluid");
  });
});
