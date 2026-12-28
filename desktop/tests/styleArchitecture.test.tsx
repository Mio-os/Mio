import { fireEvent, render, screen, within } from "@testing-library/react";
import { beforeEach, describe, expect, it } from "vitest";
import {
  applyMioThemeToDocument,
  buildM3SwatchDeck,
  buildPresetSwatchDeck,
  buildSurfaceMaterialPack,
  composeSurfacePack,
  DEFAULT_STYLE_KIT_ID,
  getHexLuminance,
  INK_PACK_LIST,
  resolveStyleKit,
  resolveSurfaceMaterialPack,
  Surface,
  SURFACE_SLOTS,
  THEME_PRESET_LIST,
  type StyleKitDefinition,
  type SurfacePackRecipe,
} from "@/designsystem";
import { ModelEditorPanel } from "@/features/provider/ModelEditorPanel";
import { PreferenceGeneralLayoutPanel } from "@/features/settings/PreferenceOtherPanels";
import { PreferenceVisualPanel } from "@/features/settings/PreferenceVisualPanel";
import { ShellFrameHost } from "@/shell/ShellFrameHost";
import { useEffectiveBackground, usePreferencesStore } from "@/store/preferencesStore";
import { useThemeStore } from "@/store/themeStore";

describe("桌面端三层正交 UI 架构（骨相 StyleKit × 面料 SurfacePack × 色彩）", () => {
  beforeEach(() => {
    localStorage.clear();
    useThemeStore.getState().reloadFromStorage();
  });

  it("纯函数合成器 composeSurfacePack 按骨相拓扑合成投影与透光权限，内嵌槽强制零模糊", () => {
    const fluidKit = resolveStyleKit(DEFAULT_STYLE_KIT_ID);
    const glassPack = resolveSurfaceMaterialPack("glass", false);
    const composed = composeSurfacePack(glassPack, fluidKit);

    expect(composed.packId).toBe("glass");
    expect(composed.styleKitId).toBe("mio_fluid");
    expect(composed.canvasMode).toBe("ambient");

    // 透光槽消费毛玻璃模糊 + 骨相对应投影
    expect(composed.slots.panel.blurPx).toBe(24);
    expect(composed.slots.panel.shadow).toBe("var(--mio-highlight-top)");
    expect(composed.slots.card.blurPx).toBe(20);
    expect(composed.slots.card.shadow).toBe("var(--mio-highlight-top), var(--mio-shadow-card)");
    expect(composed.slots.float.blurPx).toBe(26);
    expect(composed.slots.float.shadow).toBe("var(--mio-highlight-top), var(--mio-shadow-float)");
    expect(composed.slots.pill.shadow).toBe("var(--mio-highlight-top), var(--mio-shadow-pill)");

    // 实底/内嵌槽强制零模糊且零投影
    for (const slot of ["inset", "thinking", "codeBlock"] as const) {
      expect(composed.slots[slot].blurPx).toBe(0);
      expect(composed.slots[slot].saturatePct).toBeUndefined();
      expect(composed.slots[slot].shadow).toBe("none");
    }

    // 改变槽位拓扑（例如把 card 声明为平铺实底）时无需任何 kit×pack 特判即可自动生效
    const flatCardKit: StyleKitDefinition = {
      ...fluidKit,
      slotTopology: {
        ...fluidKit.slotTopology,
        card: { elevation: "none", translucency: "opaque" },
      },
    };
    const flatComposed = composeSurfacePack(glassPack, flatCardKit);
    expect(flatComposed.slots.card.blurPx).toBe(0);
    expect(flatComposed.slots.card.shadow).toBe("none");
    expect(flatComposed.slots.card.bg).toBe(glassPack.slots.card.opaqueBg);
  });

  it("原风锁定单基调不接受跨基底切换，且纯函数合成器下细颗粒与纯色面料在所有 9 槽均零模糊", () => {
    applyMioThemeToDocument("claude", "light", null, null, "tonal_spot", "standard", "mio_fluid");
    const root = document.documentElement;

    expect(root.dataset.styleKit).toBe("mio_fluid");
    expect(root.dataset.shellVariant).toBe("folder_frame");
    expect(root.dataset.surfacePack).toBe("mio_fluid");
    expect(root.dataset.surfaceCanvas).toBe("ambient");
    // 风格几何与动效刻度现由 kits/mio-fluid.css 按 [data-style-kit] 原生级联接管，不写内联 style 覆写
    expect(root.style.getPropertyValue("--mio-radius-lg")).toBe("");
    expect(root.style.getPropertyValue("--mio-slot-card-backdrop")).toContain("blur(20px)");
    expect(root.style.getPropertyValue("--mio-slot-inset-backdrop")).toBe("none");

    // 传入旧跨基底 ID（grain/clean）不得绕过 StylePack 单基调边界
    applyMioThemeToDocument("claude", "dark", "clean", null, "tonal_spot", "standard", "mio_fluid");
    expect(root.dataset.surfacePack).toBe("mio_fluid");
    expect(root.dataset.surfaceCanvas).toBe("ambient");

    for (const slot of SURFACE_SLOTS) {
      const cleanSpec = composeSurfacePack(
        resolveSurfaceMaterialPack("clean", true),
        resolveStyleKit("mio_fluid"),
      ).slots[slot];
      expect(cleanSpec.blurPx).toBe(0);
      const grainSpec = composeSurfacePack(
        resolveSurfaceMaterialPack("grain", false),
        resolveStyleKit("mio_fluid"),
      ).slots[slot];
      expect(grainSpec.blurPx).toBe(0);
    }
  });

  it("4 层正交独立：外观页不含重复颜色模式与表面材质，颜色模式收口至通用与布局，模型基本配置三卡精排", () => {
    useThemeStore.getState().setColorMode("dark");
    useThemeStore.getState().selectPresetColor("pine_ink");
    useThemeStore.getState().setInkPackId("jade_ink");

    const { unmount } = render(<PreferenceVisualPanel />);
    expect(screen.getByText("UI 风格")).toBeTruthy();
    expect(screen.getByText("Mio 流体画框")).toBeTruthy();
    expect(screen.getByText("主题配色")).toBeTruthy();
    // 反例守门：外观页严禁回流颜色模式与表面材质/微调面板
    expect(screen.queryByText("颜色模式")).toBeNull();
    expect(screen.queryByText("跟随系统")).toBeNull();
    expect(screen.queryByText("表面材质")).toBeNull();
    expect(screen.queryByText("微调")).toBeNull();
    expect(screen.queryByText("玻璃")).toBeNull();
    unmount();

    // 颜色模式位于「通用与布局」首项，切换明暗不覆写配色与 UI 风格
    const { unmount: unmountGeneral } = render(<PreferenceGeneralLayoutPanel />);
    expect(screen.getByText("颜色模式")).toBeTruthy();
    fireEvent.click(screen.getByRole("tab", { name: "浅色" }));
    let state = useThemeStore.getState();
    expect(state.colorMode).toBe("light");
    expect(state.presetId).toBe("pine_ink");
    expect(state.inkPackId).toBe("jade_ink");
    expect(state.styleKitId).toBe("mio_fluid");
    unmountGeneral();

    // Store 底层四层正交与 v4 声明式微调持久化完整可用
    useThemeStore.getState().setStyleTuningValue("surface_blur", 28);
    state = useThemeStore.getState();
    expect(state.activeTuning.surface_blur).toBe(28);
    expect(state.isTuningCustomized).toBe(true);
    expect(state.presetId).toBe("pine_ink");
    useThemeStore.getState().reloadFromStorage();
    expect(useThemeStore.getState().activeTuning.surface_blur).toBe(28);
    useThemeStore.getState().resetStyleTuning();
    expect(useThemeStore.getState().isTuningCustomized).toBe(false);
    expect(useThemeStore.getState().activeTuning.surface_blur).toBe(20);

    // 模型编辑「基本配置」三卡精排且不回流旧 max_tokens 提示
    render(
      <ModelEditorPanel
        provider={{
          id: "p1",
          name: "OpenAI",
          type: "OpenAI",
          baseUrl: "https://api.openai.com/v1",
          apiKey: "sk-test",
          path: "",
          enabled: true,
          thinkingPassback: true,
          protocolConfig: "",
        }}
        model={{
          id: "m1",
          wireId: "gpt-5",
          name: "GPT-5",
          providerId: "p1",
          type: "CHAT",
          contextTokens: 128000,
          inputModalities: ["TEXT", "IMAGE"],
        }}
        onBack={() => {}}
        onSave={async () => {}}
      />,
    );
    expect(screen.getByText("基本信息")).toBeTruthy();
    expect(screen.getByText("对话参数")).toBeTruthy();
    expect(screen.getByText("多模态与能力")).toBeTruthy();
    expect(screen.queryByText(/max_tokens/)).toBeNull();
  });

  it("ShellFrameHost 按当前骨相 shellVariant 真实派发 3 套外壳并渲染子舞台，纯新拟态暂挂壁纸但不破坏存档", () => {
    const view = render(
      <ShellFrameHost activePage="chat" onSelectPage={() => {}}>
        <div data-testid="shell-stage-child">主舞台内容</div>
      </ShellFrameHost>,
    );
    expect(screen.getByTestId("shell-stage-child").textContent).toBe("主舞台内容");

    // 切换至纯新拟态：派发 DesktopMonolithFrame，已保存壁纸配置完好保留
    usePreferencesStore.getState().update("bgMode", "image");
    usePreferencesStore.getState().update("bgImageUrl", "https://example.com/keep.webp");
    useThemeStore.getState().setStyleKitId("mio_neumorphism");
    view.rerender(
      <ShellFrameHost activePage="chat" onSelectPage={() => {}}>
        <div data-testid="shell-stage-child">新拟态舞台</div>
      </ShellFrameHost>,
    );
    expect(screen.getByTestId("desktop-monolith-frame")).toBeTruthy();
    expect(screen.getByTestId("shell-stage-child").textContent).toBe("新拟态舞台");
    expect(usePreferencesStore.getState().bgMode).toBe("image");
    expect(usePreferencesStore.getState().bgImageUrl).toBe("https://example.com/keep.webp");

    // 切换至液态玻璃：派发 DesktopFloatingIslandsFrame，壁纸无缝恢复
    useThemeStore.getState().setStyleKitId("mio_liquid_glass");
    view.rerender(
      <ShellFrameHost activePage="chat" onSelectPage={() => {}}>
        <div data-testid="shell-stage-child">液态玻璃舞台</div>
      </ShellFrameHost>,
    );
    expect(screen.getByTestId("desktop-floating-islands-frame")).toBeTruthy();
    expect(screen.getByTestId("shell-stage-child").textContent).toBe("液态玻璃舞台");
    expect(usePreferencesStore.getState().bgImageUrl).toBe("https://example.com/keep.webp");
    view.unmount();

    // 外观设置展示全部 3 套 UI 风格，纯新拟态下背景卡片展示非破坏性暂挂提示
    useThemeStore.getState().setStyleKitId("mio_neumorphism");
    const visual = render(<PreferenceVisualPanel />);
    expect(screen.getByText("Mio 流体画框")).toBeTruthy();
    expect(screen.getByText("纯新拟态")).toBeTruthy();
    expect(screen.getByText("液态玻璃")).toBeTruthy();
    expect(screen.getByText(/已暂挂自定义背景展示/)).toBeTruthy();
    visual.unmount();

    useThemeStore.getState().setStyleKitId("mio_fluid");
    usePreferencesStore.getState().resetDefaults();
  });

  it("自定义材质光学边界锁定内嵌零模糊，且外置「我的配色」支持原位新建/持久化/删除（零弹窗）", () => {
    const customRecipe: SurfacePackRecipe = {
      id: "custom-frost",
      name: "轻透冰雾",
      baseKind: "glass",
      opacity: 0.62,
      blurPx: 30,
      grainOpacity: 0.05, // 玻璃基底应自动归零无效颗粒通道
      borderOpacity: 0.5,
    };
    const kit = resolveStyleKit(DEFAULT_STYLE_KIT_ID);
    const composed = composeSurfacePack(buildSurfaceMaterialPack(customRecipe, false), kit);

    expect(composed.slots.card.blurPx).toBe(30);
    expect(composed.slots.card.grainOpacity).toBe(0);
    for (const slot of ["inset", "thinking", "codeBlock"] as const) {
      expect(composed.slots[slot].blurPx).toBe(0);
      expect(composed.slots[slot].shadow).toBe("none");
    }

    // 外置主题配色原位新建 M3 自定义配色（零弹窗）
    render(<PreferenceVisualPanel />);
    fireEvent.click(screen.getByRole("button", { name: "新建配色" }));
    expect(screen.getByText("种子颜色（Google M3 HCT）")).toBeTruthy();
    expect(document.querySelector(".mio-modal-backdrop")).toBeNull();

    const nameInput = screen.getByPlaceholderText("如：Holst / 海盐蓝（可选）");
    fireEvent.change(nameInput, { target: { value: "海盐蓝" } });
    fireEvent.click(screen.getByRole("button", { name: "创建并应用" }));

    const state = useThemeStore.getState();
    expect(state.savedColorThemes).toHaveLength(1);
    expect(state.savedColorThemes[0].name).toBe("海盐蓝");
    expect(state.activeCustomColorId).toBe(state.savedColorThemes[0].id);

    // 刷新存储重载后仍选中同一自定义配色
    useThemeStore.getState().reloadFromStorage();
    expect(useThemeStore.getState().activeCustomColorId).toBe(state.savedColorThemes[0].id);

    // 删除当前激活的自定义配色后自动回退至外置默认预设色板
    useThemeStore.getState().deleteCustomColor(state.savedColorThemes[0].id);
    expect(useThemeStore.getState().savedColorThemes).toHaveLength(0);
    expect(useThemeStore.getState().activeCustomColorId).toBeNull();
  });

  it("外置主题配色 7 层实体层叠色卡具备反向渐变底、自动反色色号与底部主色高亮选中态", () => {
    for (const preset of THEME_PRESET_LIST) {
      const deck = buildPresetSwatchDeck(preset);
      expect(deck.layers).toHaveLength(7);
      expect(deck.scriptName).toBe(preset.scriptName);
      expect(deck.activeWordmarkHex).toBe(preset.dark.primary.toUpperCase());
      // 反向渐变底：顶部浅雾亮度显著高于底部深色基底
      expect(getHexLuminance(deck.backdropTop)).toBeGreaterThan(
        getHexLuminance(deck.backdropBottom),
      );
      // 最深顶片与最浅底片各自匹配高对比墨色
      expect(getHexLuminance(deck.layers[0].inkHex)).toBeGreaterThan(0.8);
      expect(getHexLuminance(deck.layers[6].inkHex)).toBeLessThan(0.45);
    }

    // 自定义 M3 主题同样输出 7 层彩色阶与反向渐变底
    const holstDeck = buildM3SwatchDeck("#6D5284", "tonal_spot", "Holst");
    expect(holstDeck.layers).toHaveLength(7);
    expect(holstDeck.scriptName).toBe("Holst");
    expect(getHexLuminance(holstDeck.backdropTop)).toBeGreaterThan(
      getHexLuminance(holstDeck.backdropBottom),
    );

    // 交互验证：点击外置色卡仅切换配色，不动 UI 风格与表面材质（涵盖 Holst 暮紫与新增第 5 套 Indigo 靛蓝）
    expect(THEME_PRESET_LIST.map((p) => p.id)).toEqual([
      "claude",
      "holst",
      "pine_ink",
      "inkstone",
      "indigo",
    ]);

    // 兼容旧本地存档：历史 macaron 静默迁移至 holst
    localStorage.setItem("mio.desktop.theme.colorPreset.v3", "macaron");
    useThemeStore.getState().reloadFromStorage();
    expect(useThemeStore.getState().presetId).toBe("holst");
    useThemeStore.getState().selectPresetColor("claude");

    useThemeStore.getState().setStyleTuningValue("surface_blur", 26);
    render(<PreferenceVisualPanel />);
    const claudeBtn = screen.getByRole("button", { name: "Claude" });
    const holstBtn = screen.getByRole("button", { name: "Holst（暮紫）" });
    const indigoBtn = screen.getByRole("button", { name: "Indigo（靛蓝）" });

    expect(claudeBtn.getAttribute("data-active")).toBe("true");
    expect(holstBtn.getAttribute("data-active")).toBe("false");
    expect(within(holstBtn).getAllByText(/^#[0-9A-F]{6}$/)).toHaveLength(7);
    expect(within(indigoBtn).getAllByText(/^#[0-9A-F]{6}$/)).toHaveLength(7);

    fireEvent.click(holstBtn);
    expect(useThemeStore.getState().presetId).toBe("holst");
    expect(useThemeStore.getState().activeTuning.surface_blur).toBe(26);
    expect(holstBtn.getAttribute("data-active")).toBe("true");
    expect(claudeBtn.getAttribute("data-active")).toBe("false");

    fireEvent.click(indigoBtn);
    expect(useThemeStore.getState().presetId).toBe("indigo");
    expect(indigoBtn.getAttribute("data-active")).toBe("true");
    expect(holstBtn.getAttribute("data-active")).toBe("false");

    // 文字墨水迷你单渐变色卡：渐变墨水均提供 3 色标与反向底板，点击可切换激活态
    for (const pack of INK_PACK_LIST) {
      if (pack.id === "standard") {
        expect(pack.stops).toHaveLength(0);
      } else {
        expect(pack.stops).toHaveLength(3);
        expect(pack.backdrop).not.toBeNull();
        expect(getHexLuminance(pack.backdrop!.top)).toBeGreaterThan(
          getHexLuminance(pack.backdrop!.bottom),
        );
      }
    }
    const sunsetBtn = screen.getByRole("button", { name: "Sunset Silk（落日绯金）" });
    expect(sunsetBtn.getAttribute("data-active")).toBe("false");
    expect(within(sunsetBtn).getAllByText(/^#[0-9A-F]{6}$/)).toHaveLength(3);

    fireEvent.click(sunsetBtn);
    expect(useThemeStore.getState().inkPackId).toBe("sunset_silk");
    expect(sunsetBtn.getAttribute("data-active")).toBe("true");
  });

  it("冷启动首滚防护：无壁纸时标记 data-rich-bg=false 屏蔽高频卡片实时模糊，Surface.noBackdrop 显式生效", () => {
    const prefs = usePreferencesStore.getState();
    prefs.resetDefaults();
    expect(document.documentElement.dataset.richBg).toBe("false");

    prefs.update("bgMode", "gradient");
    expect(document.documentElement.dataset.richBg).toBe("true");

    prefs.update("bgMode", "image");
    prefs.update("bgImageUrl", "");
    expect(document.documentElement.dataset.richBg).toBe("false");

    prefs.update("bgImageUrl", "https://example.com/bg.webp");
    expect(document.documentElement.dataset.richBg).toBe("true");

    prefs.resetDefaults();
    expect(document.documentElement.dataset.richBg).toBe("false");

    const { container } = render(
      <Surface slot="card" noBackdrop>
        <span>node</span>
      </Surface>,
    );
    const el = container.firstElementChild;
    expect(el?.className).toContain("mio-slot-card");
    expect(el?.className).toContain("mio-no-backdrop");
  });

  it("useEffectiveBackground 在 suspendsWallpaper=true 时统一收口回落 default 画布且保留持久化偏好", () => {
    function Probe() {
      const bg = useEffectiveBackground();
      return (
        <div
          data-testid="effective-bg-probe"
          data-mode={bg.bgMode}
          data-url={bg.activeImageUrl}
        />
      );
    }

    usePreferencesStore.getState().update("bgMode", "image");
    usePreferencesStore.getState().update("bgImageUrl", "https://example.com/wall.webp");
    useThemeStore.getState().setStyleKitId("mio_liquid_glass");

    const view = render(<Probe />);
    expect(screen.getByTestId("effective-bg-probe").getAttribute("data-mode")).toBe("image");
    expect(screen.getByTestId("effective-bg-probe").getAttribute("data-url")).toBe(
      "https://example.com/wall.webp",
    );

    useThemeStore.getState().setStyleKitId("mio_neumorphism");
    view.rerender(<Probe />);
    expect(screen.getByTestId("effective-bg-probe").getAttribute("data-mode")).toBe("default");
    expect(screen.getByTestId("effective-bg-probe").getAttribute("data-url")).toBe("");
    expect(usePreferencesStore.getState().bgMode).toBe("image");
    expect(usePreferencesStore.getState().bgImageUrl).toBe("https://example.com/wall.webp");

    useThemeStore.getState().setStyleKitId("mio_fluid");
    usePreferencesStore.getState().resetDefaults();
    view.unmount();
  });
});
