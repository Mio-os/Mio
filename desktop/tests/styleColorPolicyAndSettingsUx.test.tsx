import { act, cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it } from "vitest";
import {
  applyResolvedStylePackToDocument,
  getAllStylePacks,
  getColorCatalogFacade,
  getPrimaryStylePackId,
  INK_SLOTS,
  parseHexRgb,
  registerStylePack,
  resolveStylePack,
  setDevStylePacksEnabled,
  srgbPerceptualLuma,
  unregisterStylePack,
  type InkPackId,
  type StylePack,
} from "@/designsystem";
import {
  PreferenceColorCard,
  PreferenceColorEditor,
} from "@/features/settings/PreferenceColorCard";
import { PreferenceUiStyleCard } from "@/features/settings/PreferenceUiStyleCard";
import { usePreferencesStore } from "@/store/preferencesStore";
import { useThemeStore } from "@/store/themeStore";

const KEY_STYLE_KIT = "mio.desktop.theme.styleKit.v3";
const KEY_COLOR_PRESET = "mio.desktop.theme.colorPreset.v3";
const KEY_INK_PACK = "mio.desktop.theme.inkPack.v3";
const KEY_CUSTOM_THEMES = "mio.desktop.theme.savedColors.v3";

const REQUIRED_SEMANTIC_CSS_VARS = [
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
  "--mio-accent-soft-fg",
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
] as const;

const REQUIRED_FLOW_CSS_VARS = [
  "--mio-flow-active",
  "--mio-flow-wait",
  "--mio-flow-thinking",
  "--mio-flow-subagent",
  "--mio-flow-pin-active-shadow",
] as const;

const REQUIRED_INK_CSS_VARS = INK_SLOTS.flatMap((slot) => [
  `--mio-ink-${slot}-color`,
  `--mio-ink-${slot}-bg`,
]);

const ALL_33_PLUS_INK_CSS_VARS = [
  ...REQUIRED_SEMANTIC_CSS_VARS,
  ...REQUIRED_FLOW_CSS_VARS,
  ...REQUIRED_INK_CSS_VARS,
];

function snapshotCssVars(root: HTMLElement, names: readonly string[]): Record<string, string> {
  const out: Record<string, string> = {};
  for (const name of names) {
    out[name] = root.style.getPropertyValue(name);
  }
  return out;
}

function collectPackInlineVars(root: HTMLElement): string[] {
  const found: string[] = [];
  for (let i = 0; i < root.style.length; i++) {
    const prop = root.style.item(i);
    if (prop.startsWith("--mio-pack-")) {
      found.push(prop);
    }
  }
  return found;
}

function assertHexGrayscale(hex: string, label: string): void {
  const trimmed = hex.trim();
  if (!/^#[0-9a-fA-F]{6}$/.test(trimmed)) return;
  const { r, g, b } = parseHexRgb(trimmed);
  expect(r === g && g === b, `${label} 必须为纯灰阶 R===G===B，实得 ${trimmed}`).toBe(true);
}

describe("Track B2 前置验收题（T-D05 / T-D06 / T-D08 / T-D09）：全槽 ColorPolicy、Locked 强不变量、设置页门面与热卸载恢复", () => {
  const registeredCustomIds: string[] = [];

  beforeEach(async () => {
    await setDevStylePacksEnabled(false);
    localStorage.clear();
    document.documentElement.removeAttribute("style");
    for (const key of Object.keys(document.documentElement.dataset)) {
      delete document.documentElement.dataset[key];
    }
    usePreferencesStore.getState().resetDefaults();
    useThemeStore.getState().reloadFromStorage();
    useThemeStore.getState().setStyleKitId(getPrimaryStylePackId());
  });

  afterEach(async () => {
    cleanup();
    while (registeredCustomIds.length > 0) {
      const id = registeredCustomIds.pop()!;
      unregisterStylePack(id);
    }
    await setDevStylePacksEnabled(false);
    localStorage.clear();
    usePreferencesStore.getState().resetDefaults();
    useThemeStore.getState().reloadFromStorage();
  });

  it("T-D05: 3 套正式内置包 × 极端种子色 × 4 套 InkPack（亮/暗）：全 33 槽+流色+墨水显式写入，零 Claude 兜底，新拟态明度钳位，液态玻璃 OLED 零穿透", () => {
    const catalog = getColorCatalogFacade();
    const root = document.documentElement;
    const seeds = ["#000000", "#FFFFFF", "#FF00FF"] as const;
    const inks: readonly InkPackId[] = ["standard", "sunset_silk", "aurora_mist", "jade_ink"];
    const packs = [
      resolveStylePack("mio_fluid"),
      resolveStylePack("mio_neumorphism"),
      resolveStylePack("mio_liquid_glass"),
    ];

    expect(packs[0].colorPolicy).toBe("full");
    expect(packs[1].colorPolicy).toBe("accent_and_tint");
    expect(packs[2].colorPolicy).toBe("accent_and_tint");

    for (const pack of packs) {
      for (const isDark of [false, true]) {
        for (const seed of seeds) {
          for (const inkId of inks) {
            const baseInput = catalog.resolveBaseColorInput(
              "claude",
              isDark,
              seed,
              "tonal_spot",
              inkId,
            );
            const { resolvedColors } = applyResolvedStylePackToDocument(pack, baseInput, null);

            expect(root.dataset.inkHeadingMode).toBe(inkId === "standard" ? "solid" : "gradient");

            // 全部 33 语义/流色与 4 组墨水 CSS 变量必须全部显式非空写入
            for (const cssVar of ALL_33_PLUS_INK_CSS_VARS) {
              expect(
                root.style.getPropertyValue(cssVar).trim(),
                `${pack.id} (${isDark ? "dark" : "light"}, ${seed}, ${inkId}) 缺失 ${cssVar}`,
              ).not.toBe("");
            }

            // 绝不静默回退到 Claude 硬编码 hex（#C96442 / #FAF9F5）
            expect(resolvedColors.accent.toUpperCase()).not.toBe("#C96442");
            expect(resolvedColors.bg.toUpperCase()).not.toBe("#FAF9F5");

            // 墨水槽与当前风格包 text / textMuted 闭环一致
            if (inkId === "standard") {
              expect(resolvedColors.ink.heading.kind).toBe("solid");
              if (resolvedColors.ink.heading.kind === "solid") {
                expect(resolvedColors.ink.heading.color).toBe(resolvedColors.text);
              }
              expect(root.style.getPropertyValue("--mio-ink-heading-bg")).toBe("none");
              expect(root.style.getPropertyValue("--mio-ink-thinking-color")).toBe(
                resolvedColors.textMuted,
              );
            } else {
              expect(resolvedColors.ink.heading.kind).toBe("gradient");
              if (resolvedColors.ink.heading.kind === "gradient") {
                expect(resolvedColors.ink.heading.fallback).toBe(resolvedColors.text);
                expect(root.style.getPropertyValue("--mio-ink-heading-bg")).toContain(
                  "linear-gradient(",
                );
              }
              if (resolvedColors.ink.thinking.kind === "gradient") {
                expect(resolvedColors.ink.thinking.fallback).toBe(resolvedColors.textMuted);
              }
            }

            // 新拟态：母板明度严格钳位且全表面槽（bg/surface/surfaceLow/surfaceContainer/surfaceElevated/assistantBubble/userBubble/switchThumb）零穿透
            if (pack.id === "mio_neumorphism") {
              const luma = srgbPerceptualLuma(parseHexRgb(resolvedColors.bg));
              if (isDark) {
                expect(luma).toBeGreaterThanOrEqual(0.155);
                expect(luma).toBeLessThanOrEqual(0.22);
              } else {
                expect(luma).toBeGreaterThanOrEqual(0.875);
                expect(luma).toBeLessThanOrEqual(0.93);
              }
              expect(resolvedColors.surface).toBe(resolvedColors.bg);
              expect(resolvedColors.surfaceLow).toBe(resolvedColors.bg);
              expect(resolvedColors.surfaceContainer).toBe(resolvedColors.bg);
              expect(resolvedColors.surfaceElevated).toBe(resolvedColors.bg);
              expect(resolvedColors.assistantBubble).toBe(resolvedColors.bg);
              expect(resolvedColors.userBubble).toBe(resolvedColors.bg);
              expect(resolvedColors.switchThumb).toBe(resolvedColors.bg);
              expect(resolvedColors.accent).toBe(baseInput.palette.primary);
            }

            // 液态玻璃：暗色真 OLED #000000，亮色纯白内容卡 #FFFFFF，强调色来自输入色源
            if (pack.id === "mio_liquid_glass") {
              if (isDark) {
                expect(resolvedColors.bg).toBe("#000000");
                expect(resolvedColors.surface).not.toBe("#000000");
              } else {
                expect(resolvedColors.surface).toBe("#FFFFFF");
              }
              expect(resolvedColors.accent).toBe(baseInput.palette.primary);
              expect(resolvedColors.userBubble).toBe(baseInput.palette.primary);
              expect(resolvedColors.userBubbleFg).toBe(baseInput.palette.onPrimary);
            }
          }
        }
      }
    }
  });

  it("T-D06: dev_brutalist & dev_eink 严格 ColorPolicy='locked'：极端对立种子色+墨水输出逐键完全恒等，E-Ink 全色槽纯灰阶 R===G===B，BrutalistPreviewCard 零种子色泄漏，存档无损恢复", async () => {
    await setDevStylePacksEnabled(true);
    const catalog = getColorCatalogFacade();
    const root = document.documentElement;

    const inputA = (isDark: boolean) =>
      catalog.resolveBaseColorInput("claude", isDark, "#FF0000", "tonal_spot", "sunset_silk");
    const inputB = (isDark: boolean) =>
      catalog.resolveBaseColorInput("indigo", isDark, "#0000FF", "expressive", "aurora_mist");

    const brutalist = resolveStylePack("dev_brutalist");
    const eink = resolveStylePack("dev_eink");
    expect(brutalist.colorPolicy).toBe("locked");
    expect(eink.colorPolicy).toBe("locked");

    for (const isDark of [false, true]) {
      const a = inputA(isDark);
      const b = inputB(isDark);

      // 1) dev_brutalist：两组对立输入产出的 ResolvedStyleColors 与 :root 内联变量逐键完全恒等
      const bruA = applyResolvedStylePackToDocument(brutalist, a, null);
      const bruDomA = snapshotCssVars(root, ALL_33_PLUS_INK_CSS_VARS);
      expect(root.dataset.inkHeadingMode).toBe("solid");
      expect(root.style.getPropertyValue("--mio-ink-heading-bg")).toBe("none");

      const bruB = applyResolvedStylePackToDocument(brutalist, b, null);
      const bruDomB = snapshotCssVars(root, ALL_33_PLUS_INK_CSS_VARS);

      expect(bruA.resolvedColors).toEqual(bruB.resolvedColors);
      expect(bruDomA).toEqual(bruDomB);

      // BrutalistPreviewCard 绝不泄露种子色 primary
      const PreviewBru = brutalist.PreviewCard;
      const viewA = render(<PreviewBru baseInput={a} />);
      const htmlA = viewA.container.innerHTML;
      viewA.unmount();
      const viewB = render(<PreviewBru baseInput={b} />);
      const htmlB = viewB.container.innerHTML;
      viewB.unmount();
      expect(htmlA).toBe(htmlB);
      expect(htmlA.toUpperCase()).not.toContain(a.palette.primary.toUpperCase());
      expect(htmlB.toUpperCase()).not.toContain(b.palette.primary.toUpperCase());

      // 2) dev_eink：contrast_boost = false & true 两种档位均对对立输入逐键恒等，且所有 hex 色槽严格 R===G===B
      for (const contrastBoost of [false, true]) {
        const tuning = { contrast_boost: contrastBoost };
        const einkA = applyResolvedStylePackToDocument(eink, a, tuning);
        const einkDomA = snapshotCssVars(root, ALL_33_PLUS_INK_CSS_VARS);
        expect(root.dataset.inkHeadingMode).toBe("solid");
        expect(root.style.getPropertyValue("--mio-ink-heading-bg")).toBe("none");

        const einkB = applyResolvedStylePackToDocument(eink, b, tuning);
        const einkDomB = snapshotCssVars(root, ALL_33_PLUS_INK_CSS_VARS);

        expect(einkA.resolvedColors).toEqual(einkB.resolvedColors);
        expect(einkDomA).toEqual(einkDomB);

        // 全语义槽 + 流色槽 + 墨水槽 + packVars 的 hex 严格满足纯灰阶 R===G===B
        for (const [k, v] of Object.entries(einkA.resolvedColors)) {
          if (typeof v === "string") {
            assertHexGrayscale(v, `dev_eink(${isDark ? "dark" : "light"}, boost=${contrastBoost}).${k}`);
          }
        }
        for (const [k, v] of Object.entries(einkA.resolvedColors.flow)) {
          assertHexGrayscale(v, `dev_eink.flow.${k}`);
        }
        for (const slot of INK_SLOTS) {
          const fill = einkA.resolvedColors.ink[slot];
          expect(fill.kind).toBe("solid");
          if (fill.kind === "solid") {
            assertHexGrayscale(fill.color, `dev_eink.ink.${slot}`);
          }
        }
        for (const [k, v] of Object.entries(einkA.resolvedColors.packVars)) {
          assertHexGrayscale(v, `dev_eink.packVars.${k}`);
        }
      }
    }

    // 3) 切换 Locked 包后用户原配色与 inkPackId 存档 100% 无损保留，切回 mio_fluid 自动恢复
    act(() => {
      useThemeStore.getState().selectPresetColor("indigo");
      useThemeStore.getState().setInkPackId("jade_ink");
      useThemeStore.getState().setStyleKitId("dev_eink");
    });
    expect(useThemeStore.getState().presetId).toBe("indigo");
    expect(useThemeStore.getState().inkPackId).toBe("jade_ink");
    expect(localStorage.getItem(KEY_COLOR_PRESET)).toBe("indigo");
    expect(localStorage.getItem(KEY_INK_PACK)).toBe("jade_ink");
    expect(root.dataset.inkHeadingMode).toBe("solid");
    expect(root.style.getPropertyValue("--mio-ink-heading-bg")).toBe("none");

    // M1 回归：colorPolicy === "locked" 即使包声明 suspendInkPack: false，themeStore.suspensions.suspendInkPack 仍必须归一化为 true
    const fluid = resolveStylePack("mio_fluid");
    const lockedWithoutFlag: StylePack = {
      ...fluid,
      id: "custom_locked_no_flag_m1",
      label: "锁定无显式暂挂标志包",
      colorPolicy: "locked",
      suspensions: {
        ...fluid.suspensions,
        suspendInkPack: false,
      },
    };
    registeredCustomIds.push(lockedWithoutFlag.id);
    registerStylePack(lockedWithoutFlag);
    act(() => {
      useThemeStore.getState().setStyleKitId(lockedWithoutFlag.id);
    });
    expect(useThemeStore.getState().suspensions.suspendInkPack).toBe(true);
    expect(root.dataset.inkHeadingMode).toBe("solid");
    expect(root.style.getPropertyValue("--mio-ink-heading-bg")).toBe("none");

    act(() => {
      useThemeStore.getState().setStyleKitId("mio_fluid");
    });
    expect(root.dataset.inkHeadingMode).toBe("gradient");
    expect(root.style.getPropertyValue("--mio-ink-heading-bg")).toContain("linear-gradient(");
  });

  it("T-D08: PreferenceColorCard & PreferenceUiStyleCard 按 ColorPolicy 呈现非破坏性 StatusBanner，Locked 下配色/自定义色/墨水仍可编辑保存，PreviewCard 收到真实 BaseColorInput", async () => {
    await setDevStylePacksEnabled(true);

    // 1) mio_fluid (full)：无 ColorPolicy 横幅、无墨水暂挂横幅
    act(() => {
      useThemeStore.getState().setStyleKitId("mio_fluid");
      useThemeStore.getState().selectPresetColor("claude");
      useThemeStore.getState().setInkPackId("standard");
    });
    const fullView = render(
      <>
        <PreferenceUiStyleCard />
        <PreferenceColorCard onCreateColor={() => {}} onEditColor={() => {}} />
      </>,
    );
    expect(screen.queryByText(/当前风格锁定基础表面材质/)).toBeNull();
    expect(screen.queryByText(/当前风格使用专属固定色板/)).toBeNull();
    expect(screen.queryByText(/当前 UI 风格已暂挂渐变文字墨水/)).toBeNull();
    fullView.unmount();

    // 2) mio_neumorphism (accent_and_tint)：顶部展示强调色与点缀横幅
    act(() => {
      useThemeStore.getState().setStyleKitId("mio_neumorphism");
    });
    const accentView = render(
      <PreferenceColorCard onCreateColor={() => {}} onEditColor={() => {}} />,
    );
    expect(screen.getByText(/当前风格锁定基础表面材质，配色主要作用于强调色与局部点缀/)).toBeTruthy();
    expect(screen.queryByText(/当前风格使用专属固定色板/)).toBeNull();
    accentView.unmount();

    // 3) dev_eink (locked)：顶部展示固定色板横幅 + 墨水暂挂横幅，但所有色卡、新建自定义配色与墨水依然可点击编辑并持久化
    act(() => {
      useThemeStore.getState().setStyleKitId("dev_eink");
    });
    let editorOpened = false;
    const lockedView = render(
      <>
        <PreferenceUiStyleCard />
        <PreferenceColorCard
          onCreateColor={() => {
            editorOpened = true;
          }}
          onEditColor={() => {}}
        />
      </>,
    );
    expect(screen.getByText(/当前风格使用专属固定色板/)).toBeTruthy();
    expect(screen.getByText(/当前 UI 风格已暂挂渐变文字墨水/)).toBeTruthy();

    // 在 Locked 下点击切换内置配色预设「靛蓝」与渐变墨水「朝霞」，必须真实更新 store 与 localStorage
    fireEvent.click(screen.getByRole("button", { name: /靛蓝/ }));
    expect(useThemeStore.getState().presetId).toBe("indigo");
    expect(localStorage.getItem(KEY_COLOR_PRESET)).toBe("indigo");

    fireEvent.click(screen.getByRole("button", { name: /Sunset Silk/ }));
    expect(useThemeStore.getState().inkPackId).toBe("sunset_silk");
    expect(localStorage.getItem(KEY_INK_PACK)).toBe("sunset_silk");

    // 校验其他非 Locked 风格包（如 mio_fluid）的 PreviewCard 仍拿到最新彩色 BaseColorInput（非黑白）
    const fluidPreview = document.querySelector<HTMLElement>('[data-style-pack-preview="mio_fluid"]');
    expect(fluidPreview).not.toBeNull();
    const indigoLight = getColorCatalogFacade().resolveBaseColorInput(
      "indigo",
      false,
      null,
      "tonal_spot",
      "sunset_silk",
    );
    expect(fluidPreview!.style.getPropertyValue("--mio-accent").toLowerCase()).toBe(
      indigoLight.palette.primary.toLowerCase(),
    );

    // 点击新建配色按钮可用
    fireEvent.click(screen.getByRole("button", { name: "新建配色" }));
    expect(editorOpened).toBe(true);
    lockedView.unmount();

    // 在 Locked 下经 PreferenceColorEditor 创建自定义配色，真实写入 store 与 localStorage
    let editorDone = false;
    const editorView = render(
      <PreferenceColorEditor
        initialTheme={null}
        onDone={() => {
          editorDone = true;
        }}
      />,
    );
    const nameInput = screen.getByPlaceholderText(/Holst/);
    fireEvent.change(nameInput, { target: { value: "极夜紫" } });
    const hexInput = screen.getByLabelText("选择主题种子色");
    fireEvent.change(hexInput, { target: { value: "#7C3AED" } });
    fireEvent.click(screen.getByRole("button", { name: "创建并应用" }));

    expect(editorDone).toBe(true);
    expect(useThemeStore.getState().savedColorThemes.some((c) => c.name === "极夜紫")).toBe(true);
    expect(localStorage.getItem(KEY_CUSTOM_THEMES)).toContain("#7C3AED");
    editorView.unmount();
  });

  it("T-D09: unregisterStylePack 热卸载当前激活自定义包：立刻回退主包、清零 --mio-pack-* 与动态样式块、保留 localStorage 持久化 ID，重装后平滑恢复", () => {
    const fluid = resolveStylePack("mio_fluid");
    const customPack: StylePack = {
      ...fluid,
      id: "custom_hot_swap_td09",
      label: "热插拔验证包",
      colorPolicy: "accent_and_tint",
      tuningSchema: [
        {
          kind: "float_range",
          key: "glow_intensity",
          label: "辉光强度",
          min: 0,
          max: 1,
          step: 0.25,
          defaultValue: 0.5,
        },
      ],
      resolveColors: (baseInput, tuning) => {
        const base = fluid.resolveColors(baseInput, tuning);
        return {
          ...base,
          packVars: {
            "--mio-pack-td09-glow": `rgba(56, 189, 248, ${tuning.glow_intensity ?? 0.5})`,
          },
        };
      },
    };

    registeredCustomIds.push(customPack.id);
    registerStylePack(customPack);

    act(() => {
      useThemeStore.getState().setStyleKitId(customPack.id);
      useThemeStore.getState().setStyleTuningValue("glow_intensity", 0.75);
    });
    const root = document.documentElement;
    expect(useThemeStore.getState().styleKitId).toBe(customPack.id);
    expect(localStorage.getItem(KEY_STYLE_KIT)).toBe(customPack.id);
    expect(root.dataset.styleKit).toBe(customPack.id);
    expect(root.style.getPropertyValue("--mio-pack-td09-glow")).toBe("rgba(56, 189, 248, 0.75)");
    expect(document.getElementById("mio-dynamic-style-kits")?.textContent).toContain(
      `data-style-kit="${customPack.id}"`,
    );

    // 热卸载：立即回退 primaryPackId、清零 --mio-pack-*、移除动态 CSS 规则、保留盘上 KEY_STYLE_KIT
    act(() => {
      unregisterStylePack(customPack.id);
    });
    expect(getAllStylePacks().some((p) => p.id === customPack.id)).toBe(false);
    expect(useThemeStore.getState().styleKitId).toBe(getPrimaryStylePackId());
    expect(root.dataset.styleKit).toBe(getPrimaryStylePackId());
    expect(collectPackInlineVars(root)).toEqual([]);
    expect(document.getElementById("mio-dynamic-style-kits")?.textContent).not.toContain(
      `data-style-kit="${customPack.id}"`,
    );
    expect(localStorage.getItem(KEY_STYLE_KIT)).toBe(customPack.id);

    // 重新注册同名包：经 pendingPersistedStyleKitId 自动恢复激活与微调参数
    act(() => {
      registerStylePack(customPack);
    });
    expect(useThemeStore.getState().styleKitId).toBe(customPack.id);
    expect(useThemeStore.getState().activeTuning.glow_intensity).toBe(0.75);
    expect(root.dataset.styleKit).toBe(customPack.id);
    expect(root.style.getPropertyValue("--mio-pack-td09-glow")).toBe("rgba(56, 189, 248, 0.75)");
  });
});
