import fs from "node:fs";
import path from "node:path";
import type { ComponentPropsWithRef } from "react";
import { fireEvent, render, screen } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it } from "vitest";
import {
  AppIcons,
  applyResolvedStylePackToDocument,
  Button,
  Checkbox,
  defaultTuningValues,
  getAllStylePacks,
  getColorCatalogFacade,
  parseHexRgb,
  registerStylePack,
  resolveStylePack,
  Select,
  Slider,
  StylePackProvider,
  TextArea,
  TextInput,
  unregisterStylePack,
  type CheckboxProps,
  type SelectProps,
  type ShellFrameModel,
  type SliderProps,
  type StylePack,
  type TextAreaProps,
  type ThemePresetId,
} from "@/designsystem";
import { M3eDesktopShell } from "@/designsystem/packs/m3e";
import { ComposerBar } from "@/features/chat/composer/ComposerBar";
import { PreferenceUiStyleCard } from "@/features/settings/PreferenceUiStyleCard";
import { useThemeStore } from "@/store/themeStore";

const SRC_ROOT = path.resolve(__dirname, "../src");
const CORE_STYLES_DIR = path.join(SRC_ROOT, "designsystem/core/styles");
const COMPOSER_BAR_PATH = path.join(SRC_ROOT, "features/chat/composer/ComposerBar.tsx");

const PRESET_IDS: readonly ThemePresetId[] = [
  "claude",
  "holst",
  "pine_ink",
  "inkstone",
  "indigo",
];

const CUSTOM_CONTROLS_PACK_ID = "test_m3e_custom_controls_pack";

function linearizeSrgbChannel(channel8: number): number {
  const c = channel8 / 255;
  return c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
}

function wcagRelativeLuminance(hex: string): number {
  const { r, g, b } = parseHexRgb(hex);
  return (
    0.2126 * linearizeSrgbChannel(r) +
    0.7152 * linearizeSrgbChannel(g) +
    0.0722 * linearizeSrgbChannel(b)
  );
}

function wcagContrastRatio(hexA: string, hexB: string): number {
  const l1 = wcagRelativeLuminance(hexA);
  const l2 = wcagRelativeLuminance(hexB);
  const lighter = Math.max(l1, l2);
  const darker = Math.min(l1, l2);
  return (lighter + 0.05) / (darker + 0.05);
}

function resolveCssVarHex(value: string, rootStyle: CSSStyleDeclaration): string {
  let cur = value.trim();
  for (let depth = 0; depth < 8; depth++) {
    const match = /^var\(\s*(--mio-[a-z0-9-]+)\s*\)$/i.exec(cur);
    if (!match) break;
    cur = rootStyle.getPropertyValue(match[1]).trim();
  }
  return cur.toUpperCase();
}

describe("Wave 2 Track 2C: M3 Expressive StylePack & 表单控件插槽收口 (T10 / T11)", () => {
  beforeEach(() => {
    localStorage.clear();
    document.documentElement.removeAttribute("style");
    for (const key of Object.keys(document.documentElement.dataset)) {
      delete document.documentElement.dataset[key];
    }
    useThemeStore.getState().reloadFromStorage();
  });

  afterEach(() => {
    unregisterStylePack(CUSTOM_CONTROLS_PACK_ID);
    localStorage.clear();
    useThemeStore.getState().reloadFromStorage();
  });

  describe("T10-A: 内置正式 mio_m3e 风格包注册与正交表面阶梯", () => {
    it("getAllStylePacks 包含 4 套正式风格包且含 mio_m3e，满足 full 色彩策略与 expressive 动效", () => {
      const packs = getAllStylePacks();
      const packIds = packs.map((p) => p.id);

      expect(packIds).toContain("mio_m3e");
      expect(packIds).toHaveLength(4);
      expect(packIds).toEqual(
        expect.arrayContaining([
          "mio_fluid",
          "mio_neumorphism",
          "mio_liquid_glass",
          "mio_m3e",
        ]),
      );

      const m3e = resolveStylePack("mio_m3e");
      expect(m3e.id).toBe("mio_m3e");
      expect(m3e.colorPolicy).toBe("full");
      expect(m3e.tokens.motion.paradigm).toBe("expressive");
    });

    it("全 5 套预设 × 明暗双态下表面亮度正交抬升、用户气泡为 primaryContainer 且 WCAG >= 4.5、PreviewCard 正常渲染", () => {
      const packs = getAllStylePacks();
      const m3e = packs.find((p) => p.id === "mio_m3e");
      expect(m3e, "内置风格包必须注册 mio_m3e").toBeDefined();
      const pack = m3e!;

      const catalog = getColorCatalogFacade();
      const defaultTuning = defaultTuningValues(pack.tuningSchema);
      const PreviewCard = pack.PreviewCard;

      for (const presetId of PRESET_IDS) {
        for (const isDark of [false, true] as const) {
          const modeLabel = isDark ? "dark" : "light";
          const baseInput = catalog.resolveBaseColorInput(
            presetId,
            isDark,
            null,
            "tonal_spot",
            "standard",
          );
          const colors = pack.resolveColors(baseInput, defaultTuning);
          const compiled = pack.compileSurfaces(colors, isDark, defaultTuning);

          expect(
            wcagRelativeLuminance(colors.surface),
            `${presetId} (${modeLabel}) surface 相对亮度必须严格大于 bg，杜绝反色坍塌`,
          ).toBeGreaterThan(wcagRelativeLuminance(colors.bg));

          expect(
            compiled.slots.card.bg.trim(),
            `${presetId} (${modeLabel}) slots.card 背景不得与画布 bg 相同`,
          ).not.toBe(colors.bg.trim());

          expect(
            colors.userBubble.trim().toUpperCase(),
            `${presetId} (${modeLabel}) userBubble 必须采用 primaryContainer`,
          ).toBe(baseInput.palette.primaryContainer.trim().toUpperCase());

          expect(
            wcagContrastRatio(colors.userBubble, colors.userBubbleFg),
            `${presetId} (${modeLabel}) userBubble 与 userBubbleFg WCAG 对比度必须 >= 4.5`,
          ).toBeGreaterThanOrEqual(4.5);

          const view = render(<PreviewCard baseInput={baseInput} />);
          const rootEl = view.container.firstElementChild as HTMLElement | null;
          expect(rootEl, `${presetId} (${modeLabel}) PreviewCard 必须成功挂载`).not.toBeNull();
          expect(rootEl?.innerHTML.trim().length ?? 0).toBeGreaterThan(0);
          view.unmount();
        }
      }
    });

    it("全 5 预设 × 明暗双态实际注入 DOM 后，card.bg / inset.bg / bg 解析色值三者互异且 card 严格亮于 bg", () => {
      const m3e = resolveStylePack("mio_m3e");
      const catalog = getColorCatalogFacade();
      const defaultTuning = defaultTuningValues(m3e.tuningSchema);
      const rootStyle = document.documentElement.style;

      for (const presetId of PRESET_IDS) {
        for (const isDark of [false, true] as const) {
          const modeLabel = isDark ? "dark" : "light";
          const baseInput = catalog.resolveBaseColorInput(
            presetId,
            isDark,
            null,
            "tonal_spot",
            "standard",
          );
          const { compiledSurface } = applyResolvedStylePackToDocument(m3e, baseInput, defaultTuning);
          const bgHex = resolveCssVarHex("var(--mio-bg)", rootStyle);
          const cardHex = resolveCssVarHex(compiledSurface.slots.card.bg, rootStyle);
          const insetHex = resolveCssVarHex(compiledSurface.slots.controlInset.bg, rootStyle);

          expect(cardHex, `${presetId} (${modeLabel}) card !== bg`).not.toBe(bgHex);
          expect(cardHex, `${presetId} (${modeLabel}) card !== inset`).not.toBe(insetHex);
          expect(insetHex, `${presetId} (${modeLabel}) inset !== bg`).not.toBe(bgHex);
          expect(
            wcagRelativeLuminance(cardHex),
            `${presetId} (${modeLabel}) luminance(card=${cardHex}) > luminance(bg=${bgHex})`,
          ).toBeGreaterThan(wcagRelativeLuminance(bgHex));
        }
      }
    });

    it("M3eDesktopShell 主舞台容器使用画布底色而非 mio-slot-card，防止内嵌卡片隐身", () => {
      const m3e = resolveStylePack("mio_m3e");
      const model: ShellFrameModel = {
        activeNavId: "chat",
        title: "Mio",
        navItems: [
          {
            id: "chat",
            navLabel: "对话",
            title: "对话",
            iconKey: "Chat",
            icon: AppIcons.Chat,
            labelWidthPx: 40,
          },
        ],
        onSelectNav: () => {},
        chromeMeta: m3e.chromeMeta,
        fluid: {
          width: 1280,
          viewportWidth: 1280,
          isMobile: false,
          fluidT: 1,
          labelT: 1,
          labelOpacity: 1,
          titleT: 1,
          titleOpacity: 1,
          curveWidth: 28,
          leftEarWidth: 220,
          rightEarWidth: 220,
          framePadX: 12,
          framePadTop: 8,
          navHeight: 36,
          navGap: 8,
          buttonSize: 28,
          iconSize: 18,
          sidebarAllowed: true,
        },
        isMobile: false,
        isTauri: false,
        hideBottomNav: false,
        bleedsLiveContent: false,
        background: {
          bgMode: "default",
          bgSolidColor: "#FFFFFF",
          bgGradientId: "warm",
          bgOpacity: 1,
          activeImageUrl: "",
          isDark: false,
          suspendsWallpaper: false,
        },
        windowControls: {
          isTauri: false,
          showWindowControls: false,
          windowControlsSide: "right",
          maximized: false,
          icons: {
            lock: AppIcons.Lock,
            minimize: AppIcons.Minimize,
            maximize: AppIcons.Maximize,
            restore: AppIcons.Restore,
            close: AppIcons.Close,
          },
          onMinimize: () => {},
          onToggleMaximize: () => {},
          onClose: () => {},
          onHeaderMouseDown: () => {},
        },
      };

      render(
        <M3eDesktopShell {...model}>
          <div data-testid="m3e-stage-content">Stage</div>
        </M3eDesktopShell>,
      );

      const stage = screen.getByTestId("m3e-main-stage");
      expect(stage).toBeInTheDocument();
      expect(stage.className).not.toContain("mio-slot-card");
      expect(stage.className).toContain("bg-[var(--mio-bg)]");
    });
  });

  describe("T10-B: PreferenceUiStyleCard 渲染 4 套风格卡与语义卡片容器", () => {
    it("渲染 Material 3 Expressive 卡片选项（非 Button variant='ghost'），点击后切换 store 与 data-mio-motion", () => {
      render(<PreferenceUiStyleCard />);

      const styleCards = screen.getAllByRole("button", { pressed: undefined }).filter((el) =>
        el.hasAttribute("aria-pressed"),
      );
      expect(styleCards).toHaveLength(4);

      const m3eCard = screen.getByRole("button", {
        name: /Material 3 Expressive/i,
      });
      expect(m3eCard).toBeInTheDocument();
      expect(m3eCard.className).not.toContain("mio-btn-ghost");

      fireEvent.click(m3eCard);

      expect(useThemeStore.getState().styleKitId).toBe("mio_m3e");
      expect(document.documentElement.dataset.motionMode).toBe("expressive");
    });
  });

  describe("T10-C: swatchDeck.css 零硬编码色值 & 4 种 motion.paradigm 真实 CSS 分支", () => {
    it("swatchDeck.css 不得存在任何硬编码 rgba( 或 # 颜色字面量", () => {
      const swatchDeckCss = fs.readFileSync(
        path.join(CORE_STYLES_DIR, "swatchDeck.css"),
        "utf8",
      );
      const cssNoComments = swatchDeckCss.replace(/\/\*[\s\S]*?\*\//g, "");

      expect(cssNoComments).not.toMatch(/rgba\s*\(/i);
      expect(cssNoComments).not.toMatch(/#[0-9a-fA-F]{3,8}\b/);
    });

    it("base.css 与 controls.css 同时包含 [data-mio-motion='expressive'] 与 [data-mio-motion='stepped'] 的真实 CSS 规则", () => {
      const baseCss = fs.readFileSync(path.join(CORE_STYLES_DIR, "base.css"), "utf8");
      const controlsCss = fs.readFileSync(path.join(CORE_STYLES_DIR, "controls.css"), "utf8");
      const surfacesCss = fs.readFileSync(path.join(CORE_STYLES_DIR, "surfaces.css"), "utf8");
      const combinedNoComments = `${baseCss}\n${controlsCss}`.replace(/\/\*[\s\S]*?\*\//g, "");

      expect(combinedNoComments).toMatch(/\[data-motion-mode=["']expressive["']\][^{]*\{/);
      expect(combinedNoComments).toMatch(/\[data-motion-mode=["']stepped["']\][^{]*\{/);
      expect(surfacesCss).toMatch(/\[data-corner-curve=["']squircle["']\][^{]*\{/);
    });

    it("NeumorphismButton 主按钮渲染 5px LED，iconOnly 图标按钮隐藏 LED", () => {
      render(
        <StylePackProvider packId="mio_neumorphism">
          <Button variant="primary">确认</Button>
          <Button variant="primary" iconOnly aria-label="发送">
            S
          </Button>
        </StylePackProvider>,
      );
      const primaryBtn = screen.getByRole("button", { name: "确认" });
      const iconOnlyBtn = screen.getByRole("button", { name: "发送" });
      expect(primaryBtn.querySelector('[data-neu-led="button"]')).not.toBeNull();
      expect(iconOnlyBtn.querySelectorAll('[data-neu-led="button"]')).toHaveLength(0);
    });
  });

  describe("T11: StylePackControls 表单控件插槽委托 & ComposerBar 零裸 <textarea>", () => {
    it("TextInput / TextArea / Select / Checkbox / Slider 全部真实委托给 StylePack.controls 插槽", () => {
      const fluid = resolveStylePack("mio_fluid");
      const customControls = {
        TextInput: (
          props: ComponentPropsWithRef<"input"> & { mono?: boolean; invalid?: boolean },
        ) => <input data-testid="custom-pack-text-input" readOnly value={props.value ?? ""} />,
        TextArea: (props: ComponentPropsWithRef<"textarea"> & { mono?: boolean }) => (
          <textarea data-testid="custom-pack-textarea" readOnly value={props.value ?? ""} />
        ),
        Select: (props: SelectProps) => (
          <div data-testid="custom-pack-select" data-value={String(props.value ?? "")} />
        ),
        Checkbox: (props: CheckboxProps) => (
          <input
            type="checkbox"
            data-testid="custom-pack-checkbox"
            checked={props.checked}
            onChange={(e) => props.onChange(e.target.checked)}
          />
        ),
        Slider: (props: SliderProps) => (
          <input
            type="range"
            data-testid="custom-pack-slider"
            min={props.min}
            max={props.max}
            value={props.value}
            onChange={(e) => props.onChange(Number(e.target.value))}
          />
        ),
      };

      const customPack: StylePack = {
        ...fluid,
        id: CUSTOM_CONTROLS_PACK_ID,
        label: "Custom Controls Socket Test Pack",
        description: "Verifies StylePack.controls socket delegation for 5 form controls",
        controls: {
          ...fluid.controls,
          ...customControls,
        },
      };

      registerStylePack(customPack);

      render(
        <StylePackProvider packId={CUSTOM_CONTROLS_PACK_ID}>
          <TextInput value="hello" onChange={() => {}} />
          <TextArea value="world" onChange={() => {}} />
          <Select
            value="opt-a"
            options={[{ value: "opt-a", label: "Option A" }]}
            onValueChange={() => {}}
          />
          <Checkbox checked onChange={() => {}} label="Accept" />
          <Slider value={40} min={0} max={100} onChange={() => {}} label="Level" />
        </StylePackProvider>,
      );

      expect(screen.getByTestId("custom-pack-text-input")).toBeInTheDocument();
      expect(screen.getByTestId("custom-pack-textarea")).toBeInTheDocument();
      expect(screen.getByTestId("custom-pack-select")).toBeInTheDocument();
      expect(screen.getByTestId("custom-pack-checkbox")).toBeInTheDocument();
      expect(screen.getByTestId("custom-pack-slider")).toBeInTheDocument();
    });

    it("ComposerBar.tsx 不得存在裸 <textarea 标签，必须收口至设计系统 TextArea 插槽组件", () => {
      const composerSrc = fs.readFileSync(COMPOSER_BAR_PATH, "utf8");
      expect(composerSrc).not.toMatch(/<textarea\b/);
    });

    it("真入口渲染 ComposerBar 时委托 StylePack.controls.TextArea 并完整转发 ref", () => {
      const fluid = resolveStylePack("mio_fluid");
      let forwardedNode: HTMLTextAreaElement | null = null;

      const customPack: StylePack = {
        ...fluid,
        id: CUSTOM_CONTROLS_PACK_ID,
        label: "Composer TextArea Socket Test Pack",
        description: "Verifies ComposerBar delegates TextArea and forwards ref",
        controls: {
          ...fluid.controls,
          TextArea: ({ ref, unstyled: _unstyled, mono: _mono, ...rest }: TextAreaProps) => (
            <textarea
              data-testid="composer-custom-textarea"
              ref={(node) => {
                forwardedNode = node;
                if (typeof ref === "function") ref(node);
                else if (ref && "current" in ref) ref.current = node;
              }}
              {...rest}
            />
          ),
        },
      };

      registerStylePack(customPack);

      render(
        <StylePackProvider packId={CUSTOM_CONTROLS_PACK_ID}>
          <ComposerBar
            models={[]}
            selectedModelId=""
            generating={false}
            disabled={false}
            onSelectModel={() => {}}
            onSend={async () => true}
            onStop={async () => {}}
          />
        </StylePackProvider>,
      );

      const customTextarea = screen.getByTestId("composer-custom-textarea");
      expect(customTextarea).toBeInTheDocument();
      expect(forwardedNode).toBe(customTextarea);
    });
  });
});
