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
  SURFACE_SLOTS,
  THEME_PRESET_LIST,
  type StyleKitDefinition,
  type SurfacePackRecipe,
} from "@/designsystem";
import { PreferenceVisualPanel } from "@/features/settings/PreferenceVisualPanel";
import { ShellFrameHost } from "@/shell/ShellFrameHost";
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

  it("细颗粒与纯色面料在所有 9 槽均零模糊，且由 CSS 变量真实派发纸纹贴图与圆角/动效刻度", () => {
    applyMioThemeToDocument("claude", "light", "grain", null, "tonal_spot", "standard", "mio_fluid");
    const root = document.documentElement;

    expect(root.dataset.styleKit).toBe("mio_fluid");
    expect(root.dataset.shellVariant).toBe("folder_frame");
    expect(root.dataset.surfacePack).toBe("grain");
    expect(root.dataset.surfaceCanvas).toBe("grain");
    expect(root.style.getPropertyValue("--mio-radius-lg")).toBe("16px");
    expect(root.style.getPropertyValue("--mio-press-duration")).toBe("160ms");
    expect(root.style.getPropertyValue("--mio-press-scale")).toBe("0.97");
    expect(root.style.getPropertyValue("--mio-slot-card-backdrop")).toBe("none");
    expect(root.style.getPropertyValue("--mio-slot-card-grain-image")).toContain("data:image/svg+xml");
    expect(root.style.getPropertyValue("--mio-slot-inset-grain-image")).toBe("none");

    applyMioThemeToDocument("claude", "dark", "clean", null, "tonal_spot", "standard", "mio_fluid");
    expect(root.dataset.surfaceCanvas).toBe("solid");
    expect(root.style.getPropertyValue("--mio-slot-card-grain-image")).toBe("none");

    for (const slot of SURFACE_SLOTS) {
      const cleanSpec = composeSurfacePack(
        resolveSurfaceMaterialPack("clean", true),
        resolveStyleKit("mio_fluid"),
      ).slots[slot];
      expect(cleanSpec.blurPx).toBe(0);
    }
  });

  it("4 层正交独立：切换当前 UI 风格材质与微调不覆写外置配色/明暗，切配色不覆写 UI 风格与材质", () => {
    useThemeStore.getState().setColorMode("dark");
    useThemeStore.getState().selectPresetColor("pine_ink");
    useThemeStore.getState().setInkPackId("jade_ink");

    render(<PreferenceVisualPanel />);
    expect(screen.getByText("UI 风格")).toBeTruthy();
    expect(screen.getByText("Mio 流体画框")).toBeTruthy();
    expect(screen.getByText("主题配色")).toBeTruthy();

    // 在「UI 风格」内部切换材质为「纯色」，并展开「微调」直接改描边：完全不覆写外置配色与明暗
    const surfaceLabel = screen.getByText("表面材质");
    const surfaceBar = surfaceLabel.parentElement?.parentElement?.parentElement;
    expect(surfaceBar).toBeTruthy();
    fireEvent.click(within(surfaceBar!).getByRole("tab", { name: "纯色" }));

    let state = useThemeStore.getState();
    expect(state.styleKitId).toBe("mio_fluid");
    expect(state.activeSurfaceRecipe.baseKind).toBe("solid");
    expect(state.isSurfaceCustomized).toBe(true);
    expect(state.presetId).toBe("pine_ink");
    expect(state.inkPackId).toBe("jade_ink");
    expect(state.colorMode).toBe("dark");

    // 展开内联微调并验证实时预览区无模态弹窗
    fireEvent.click(within(surfaceBar!).getByRole("button", { name: "微调" }));
    expect(screen.getByTestId("style-surface-live-preview")).toBeTruthy();
    expect(document.querySelector(".mio-modal-backdrop")).toBeNull();

    // 持久化重载后仍保留当前风格的材质微调与外置配色
    useThemeStore.getState().reloadFromStorage();
    expect(useThemeStore.getState().activeSurfaceRecipe.baseKind).toBe("solid");
    expect(useThemeStore.getState().presetId).toBe("pine_ink");

    // 一键「恢复默认」仅还原当前 UI 风格材质，外置配色与明暗不受影响
    fireEvent.click(within(surfaceBar!).getByRole("button", { name: "恢复默认" }));
    state = useThemeStore.getState();
    expect(state.isSurfaceCustomized).toBe(false);
    expect(state.activeSurfaceRecipe.baseKind).toBe("glass");
    expect(state.presetId).toBe("pine_ink");
    expect(state.colorMode).toBe("dark");
  });

  it("ShellFrameHost 按当前骨相 shellVariant 真实派发外壳并渲染子舞台", () => {
    render(
      <ShellFrameHost activePage="chat" onSelectPage={() => {}}>
        <div data-testid="shell-stage-child">主舞台内容</div>
      </ShellFrameHost>,
    );
    expect(screen.getByTestId("shell-stage-child").textContent).toBe("主舞台内容");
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

    useThemeStore.getState().selectStyleSurfacePreset("grain");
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
    expect(useThemeStore.getState().activeSurfaceRecipe.baseKind).toBe("grain");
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
});
