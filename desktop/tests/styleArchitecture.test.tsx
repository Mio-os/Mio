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

  it("统一 UI 风格包支持一键切换四层（形态/材质/配色/墨水）与子项微调还原，且不覆写独立明暗模式", () => {
    useThemeStore.getState().setColorMode("dark");
    render(<PreferenceVisualPanel />);

    // 一键点击「松烟绿」整套切换：细颗粒材质 + 松烟绿配色 + 松烟青岚墨水，同时保留深色模式
    const pineBtn = screen.getByRole("button", { name: "Pine Ink（松烟绿）" });
    fireEvent.click(pineBtn);

    let state = useThemeStore.getState();
    expect(state.activeStylePackId).toBe("pine_ink");
    expect(state.effectiveStylePack.surface.baseKind).toBe("grain");
    expect(state.effectiveStylePack.color).toEqual({ kind: "preset", presetId: "pine_ink" });
    expect(state.effectiveStylePack.inkPackId).toBe("jade_ink");
    expect(state.colorMode).toBe("dark");
    expect(state.isStyleModified).toBe(false);

    // 展开「子项微调」单改材质为「纯色」：不切基础包，标记已微调；点「还原」回归基础包
    fireEvent.click(screen.getByRole("button", { name: "子项微调" }));
    const surfaceLabel = screen.getByText("表面材质");
    const surfaceRow = surfaceLabel.parentElement;
    expect(surfaceRow).toBeTruthy();
    fireEvent.click(within(surfaceRow!).getByRole("tab", { name: "纯色" }));

    state = useThemeStore.getState();
    expect(state.activeStylePackId).toBe("pine_ink");
    expect(state.isStyleModified).toBe(true);
    expect(state.effectiveStylePack.surface.baseKind).toBe("solid");
    expect(state.effectiveStylePack.inkPackId).toBe("jade_ink");

    fireEvent.click(screen.getByRole("button", { name: "还原" }));
    state = useThemeStore.getState();
    expect(state.isStyleModified).toBe(false);
    expect(state.effectiveStylePack.surface.baseKind).toBe("grain");
  });

  it("ShellFrameHost 按当前骨相 shellVariant 真实派发外壳并渲染子舞台", () => {
    render(
      <ShellFrameHost activePage="chat" onSelectPage={() => {}}>
        <div data-testid="shell-stage-child">主舞台内容</div>
      </ShellFrameHost>,
    );
    expect(screen.getByTestId("shell-stage-child").textContent).toBe("主舞台内容");
  });

  it("统一风格工坊单轨新建/应用/持久化/删除自定义 UI 风格包，且内嵌槽强制零模糊", () => {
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

    // 通过原位统一「风格工坊」新建并应用（零弹窗）
    render(<PreferenceVisualPanel />);
    fireEvent.click(screen.getByRole("button", { name: "新建 UI 风格" }));
    expect(screen.getByText("新建 UI 风格")).toBeTruthy();
    expect(screen.getByTestId("style-pack-live-preview")).toBeTruthy();
    expect(document.querySelector(".mio-modal-backdrop")).toBeNull();

    const nameInput = screen.getByPlaceholderText("如：海盐琉璃 / 宣纸青岚");
    fireEvent.change(nameInput, { target: { value: "宣纸青岚" } });
    fireEvent.click(screen.getByRole("tab", { name: "M3 种子色" }));
    fireEvent.click(screen.getByRole("button", { name: "保存并应用" }));

    const state = useThemeStore.getState();
    expect(state.savedStylePacks).toHaveLength(1);
    expect(state.savedStylePacks[0].name).toBe("宣纸青岚");
    expect(state.savedStylePacks[0].color.kind).toBe("m3");
    expect(state.activeStylePackId).toBe(state.savedStylePacks[0].id);

    // 刷新存储重载后仍选中同一自定义风格包
    useThemeStore.getState().reloadFromStorage();
    expect(useThemeStore.getState().activeStylePackId).toBe(state.savedStylePacks[0].id);

    // 删除当前激活的自定义风格包后自动回退至默认 Claude
    useThemeStore.getState().deleteStylePack(state.savedStylePacks[0].id);
    expect(useThemeStore.getState().savedStylePacks).toHaveLength(0);
    expect(useThemeStore.getState().activeStylePackId).toBe("claude");
  });

  it("主题配色 7 层实体层叠色卡具备反向渐变底、自动反色色号与底部主色高亮选中态", () => {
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

    // 交互验证：点击色卡后一键切换整套 UI 风格并仅通过底部艺术字高亮标记选中态
    render(<PreferenceVisualPanel />);
    const claudeBtn = screen.getByRole("button", { name: "Claude" });
    const macaronBtn = screen.getByRole("button", { name: "Macaron（马卡龙）" });

    expect(claudeBtn.getAttribute("data-active")).toBe("true");
    expect(macaronBtn.getAttribute("data-active")).toBe("false");
    expect(within(macaronBtn).getAllByText(/^#[0-9A-F]{6}$/)).toHaveLength(7);

    fireEvent.click(macaronBtn);
    expect(useThemeStore.getState().activeStylePackId).toBe("macaron");
    expect(useThemeStore.getState().effectiveStylePack.inkPackId).toBe("sunset_silk");
    expect(macaronBtn.getAttribute("data-active")).toBe("true");
    expect(claudeBtn.getAttribute("data-active")).toBe("false");
  });
});
