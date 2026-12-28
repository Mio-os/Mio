import { act, cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it } from "vitest";
import type { InstalledPlugin } from "@/api/configTypes";
import type { MioBackendClient } from "@/api/mioClient";
import type { ChatMessage } from "@/api/types";
import {
  applyResolvedStylePackToDocument,
  createPreferenceSuspensions,
  DEFAULT_STYLE_PACK_ID,
  isSyntacticallySafeStyleKitId,
  registerStylePack,
  resolveStylePack,
  runGpuCompositorWarmup,
  StyleTuningPanel,
  THEME_PRESETS,
  unregisterStylePack,
  type StylePack,
  type StyleTuningSchema,
} from "@/designsystem";
import { MessageBubble } from "@/features/chat/timeline/MessageBubble";
import { PetOverlayWindowApp } from "@/features/pets/PetOverlayWindowApp";
import { PreferenceFontPanel } from "@/features/settings/PreferenceFontPanel";
import { PreferenceVisualPanel } from "@/features/settings/PreferenceVisualPanel";
import { PluginUiPanel } from "@/features/tools/PluginUiPanel";
import { useNodeStore } from "@/store/nodeStore";
import {
  PREFERENCES_STORAGE_KEY,
  resolveEffectiveVisualPrefs,
  useEffectiveVisualPrefs,
  usePreferencesStore,
} from "@/store/preferencesStore";
import { useThemeStore } from "@/store/themeStore";

const KEY_STYLE_KIT = "mio.desktop.theme.styleKit.v3";
const KEY_TUNING_V4 = "mio.desktop.theme.tuningByStyle.v4";
const KEY_SURFACE_V3 = "mio.desktop.theme.surfaceByStyle.v3";
const KEY_INK_PACK = "mio.desktop.theme.inkPack.v3";

function makeCustomPack(overrides: Partial<StylePack> & { id: string }): StylePack {
  const base = resolveStylePack("mio_fluid");
  return {
    ...base,
    label: overrides.label ?? overrides.id,
    description: overrides.description ?? "自定义测试风格包",
    ...overrides,
  };
}

describe("Task D2: 持久化迁移 (v4)、1 包 1 字体、非破坏性暂挂与声明式微调 UI", () => {
  const registeredCustomIds: string[] = [];

  function registerTempPack(pack: StylePack) {
    registeredCustomIds.push(pack.id);
    registerStylePack(pack);
  }

  beforeEach(() => {
    localStorage.clear();
    document.documentElement.removeAttribute("style");
    for (const key of Object.keys(document.documentElement.dataset)) {
      delete document.documentElement.dataset[key];
    }
    usePreferencesStore.getState().resetDefaults();
    useThemeStore.getState().reloadFromStorage();
  });

  afterEach(() => {
    cleanup();
    while (registeredCustomIds.length > 0) {
      const id = registeredCustomIds.pop()!;
      unregisterStylePack(id);
    }
    localStorage.clear();
    usePreferencesStore.getState().resetDefaults();
    useThemeStore.getState().reloadFromStorage();
  });

  describe("T05: 白名单清洗、越界钳位、禁止跨基底回流与控制符 ID 拦截", () => {
    it("通过真 useThemeStore 拦截未声明 key (baseKind/evil_key)、钳位越界值并回落 NaN", () => {
      const store = useThemeStore.getState();
      expect(store.styleKitId).toBe("mio_fluid");

      // 注入未声明 key（含历史 baseKind）与越界/NaN 值
      store.setStyleTuningValue("baseKind", "solid");
      store.setStyleTuningValue("evil_key", 123);
      store.setStyleTuningValue("surface_opacity", 999);
      store.setStyleTuningValue("surface_blur", Number.NaN);

      const next = useThemeStore.getState();
      expect("baseKind" in next.activeTuning).toBe(false);
      expect("evil_key" in next.activeTuning).toBe(false);
      expect(next.activeTuning.surface_opacity).toBe(1);
      expect(next.activeTuning.surface_blur).toBe(20);
      expect(next.activeTuning.border_strength).toBe(1);
      expect(next.isTuningCustomized).toBe(true);

      const persistedRaw = localStorage.getItem(KEY_TUNING_V4);
      expect(persistedRaw).not.toBeNull();
      const persisted = JSON.parse(persistedRaw!) as Record<string, Record<string, unknown>>;
      expect("baseKind" in (persisted.mio_fluid ?? {})).toBe(false);
      expect("evil_key" in (persisted.mio_fluid ?? {})).toBe(false);
      expect(persisted.mio_fluid?.surface_opacity).toBe(1);

      // 原风绝不可被切换为 solid 或 grain 大类
      expect(document.documentElement.dataset.surfaceCanvas).toBe("ambient");
      expect(document.documentElement.style.getPropertyValue("--mio-slot-card-backdrop")).toContain(
        "blur(",
      );

      // 空 schema 自定义包注入任意 key 必须全部丢弃
      const emptyPack = makeCustomPack({
        id: "custom_empty_schema_t05",
        label: "极简空参数包",
        tuningSchema: [],
      });
      registerTempPack(emptyPack);
      useThemeStore.getState().setStyleKitId(emptyPack.id);
      useThemeStore.getState().setStyleTuningValue("anything", 42);
      useThemeStore.getState().setStyleTuningValue("baseKind", "grain");

      const emptyState = useThemeStore.getState();
      expect(emptyState.activeTuning).toEqual({});
      expect(emptyState.isTuningCustomized).toBe(false);

      // 直接污染 localStorage v4 后冷重载同样白名单清洗
      localStorage.setItem(
        KEY_TUNING_V4,
        JSON.stringify({
          mio_fluid: { baseKind: "solid", evil_key: 123, surface_opacity: -5, surface_blur: 28 },
          [emptyPack.id]: { injected: true },
        }),
      );
      useThemeStore.getState().setStyleKitId("mio_fluid");
      useThemeStore.getState().reloadFromStorage();
      const reloaded = useThemeStore.getState();
      expect("baseKind" in reloaded.activeTuning).toBe(false);
      expect("evil_key" in reloaded.activeTuning).toBe(false);
      expect(reloaded.activeTuning.surface_opacity).toBe(0.45);
      expect(reloaded.activeTuning.surface_blur).toBe(28);
      expect(reloaded.tuningByStyleKit[emptyPack.id] ?? {}).toEqual({});

      // D1 二审 Minor 1 回归：前后控制符必须在 .trim() 之前被拦截
      expect(isSyntacticallySafeStyleKitId("\nvalid_pack")).toBe(false);
      expect(isSyntacticallySafeStyleKitId("valid_pack\r")).toBe(false);
      expect(isSyntacticallySafeStyleKitId("\tvalid_pack")).toBe(false);
      expect(isSyntacticallySafeStyleKitId("\x0bvalid_pack")).toBe(false);
      expect(isSyntacticallySafeStyleKitId("valid_pack_ok")).toBe(true);
    });
  });

  describe("T06: 声明式微调 UI 闭环、PreviewCard 委托、无 ModalDialog 与空 schema 零渲染", () => {
    it("PreferenceVisualPanel 在 mio_fluid 下原位折叠渲染 3 项微调，实时写 DOM/v4 且空 schema 完全隐藏", () => {
      const CustomPreview = ({ isDark }: { palette: typeof THEME_PRESETS.claude.light; isDark: boolean }) => (
        <div data-testid="custom-empty-preview" data-dark={String(isDark)}>
          preview
        </div>
      );
      const emptyPack = makeCustomPack({
        id: "custom_empty_ui_t06",
        label: "无微调自定义包",
        tuningSchema: [],
        PreviewCard: CustomPreview,
      });
      registerTempPack(emptyPack);

      const mixedSchema: StyleTuningSchema = [
        {
          kind: "float_range",
          key: "contrast_boost",
          label: "对比增益",
          min: 0.5,
          max: 1.5,
          step: 0.1,
          defaultValue: 1.0,
        },
        {
          kind: "boolean",
          key: "scanline",
          label: "CRT 扫描线",
          defaultValue: false,
        },
        {
          kind: "enum",
          key: "frame_edge",
          label: "边角工艺",
          options: [
            { value: "sharp", label: "直角" },
            { value: "bevel", label: "倒角" },
          ],
          defaultValue: "sharp",
        },
      ];
      const mixedPack = makeCustomPack({
        id: "custom_mixed_ui_t06",
        label: "多控件微调包",
        tuningSchema: mixedSchema,
      });
      registerTempPack(mixedPack);

      render(<PreferenceVisualPanel />);

      // 渲染 pack.PreviewCard 且不存在旧表面材质大类切换与 ModalDialog
      expect(document.querySelector('[data-style-pack-preview="mio_fluid"]')).not.toBeNull();
      expect(screen.getByTestId("custom-empty-preview")).toBeTruthy();
      expect(screen.queryByText("表面材质")).toBeNull();
      expect(screen.queryByText("细颗粒")).toBeNull();
      expect(document.querySelector(".mio-modal-backdrop")).toBeNull();

      // 展开原位折叠微调面板：mio_fluid 仅展示声明的 3 项参数
      const toggleBtn = screen.getByRole("button", { name: /风格参数微调/ });
      expect(toggleBtn.getAttribute("aria-expanded")).toBe("false");
      fireEvent.click(toggleBtn);
      expect(toggleBtn.getAttribute("aria-expanded")).toBe("true");
      expect(document.querySelector(".mio-modal-backdrop")).toBeNull();

      expect(screen.getByLabelText("表面不透明度")).toBeTruthy();
      expect(screen.getByLabelText("背景模糊强度")).toBeTruthy();
      expect(screen.getByLabelText("描边对比强度")).toBeTruthy();

      // 交互拖动滑杆：即时更新 :root 与 localStorage v4
      const blurSlider = screen.getByLabelText("背景模糊强度") as HTMLInputElement;
      fireEvent.change(blurSlider, { target: { value: "28" } });
      expect(useThemeStore.getState().activeTuning.surface_blur).toBe(28);
      expect(useThemeStore.getState().isTuningCustomized).toBe(true);
      expect(document.documentElement.style.getPropertyValue("--mio-slot-card-backdrop")).toContain(
        "blur(28px)",
      );
      const savedV4 = JSON.parse(localStorage.getItem(KEY_TUNING_V4)!) as Record<
        string,
        Record<string, unknown>
      >;
      expect(savedV4.mio_fluid?.surface_blur).toBe(28);

      // 点击“恢复默认”复位（在 StyleTuningPanel 容器内查找避免撞其他面板按钮）
      const tuningPanel = document.querySelector('[data-style-tuning-panel="true"]') as HTMLElement;
      expect(tuningPanel).not.toBeNull();
      const resetBtn = Array.from(tuningPanel.querySelectorAll("button")).find((b) =>
        b.textContent?.includes("恢复默认"),
      );
      expect(resetBtn).toBeDefined();
      fireEvent.click(resetBtn!);
      expect(useThemeStore.getState().activeTuning.surface_blur).toBe(20);
      expect(useThemeStore.getState().isTuningCustomized).toBe(false);
      expect(document.documentElement.style.getPropertyValue("--mio-slot-card-backdrop")).toContain(
        "blur(20px)",
      );

      // 切入多控件自定义包：验证 float_range / boolean / enum 全部声明式渲染与交互
      fireEvent.click(screen.getByRole("button", { name: /多控件微调包/ }));
      expect(screen.getByLabelText("对比增益")).toBeTruthy();
      expect(screen.getByRole("switch", { name: "CRT 扫描线" })).toBeTruthy();
      fireEvent.click(screen.getByRole("switch", { name: "CRT 扫描线" }));
      fireEvent.click(screen.getByRole("button", { name: "倒角" }));
      expect(useThemeStore.getState().activeTuning).toEqual({
        contrast_boost: 1,
        scanline: true,
        frame_edge: "bevel",
      });

      // 切入空 tuningSchema 自定义包：微调面板完全隐藏（零渲染）
      fireEvent.click(screen.getByRole("button", { name: /无微调自定义包/ }));
      expect(document.querySelector('[data-style-tuning-panel="true"]')).toBeNull();
      expect(screen.queryByRole("button", { name: /风格参数微调/ })).toBeNull();

      // 单独验证 StyleTuningPanel 在 schema=[] 时返回 null（零 DOM 子节点）
      const { container } = render(
        <StyleTuningPanel
          schema={[]}
          values={{}}
          isCustomized={false}
          onChange={() => {}}
          onReset={() => {}}
        />,
      );
      expect(container.firstChild).toBeNull();
    });
  });

  describe("T07: 老存档 v3 迁移、损坏 JSON 容错、跨窗键前缀重载与热卸载不污盘", () => {
    it("单条容错迁移同基底 v3 浮点值、静默忽略跨基底与损坏条目、重置后冷启绝不从 v3 复活", () => {
      // 1. 截断损坏 JSON 不崩且回落默认
      localStorage.setItem(KEY_SURFACE_V3, '{"mio_fluid":{"baseKind":"glass","blurPx":28');
      useThemeStore.getState().reloadFromStorage();
      expect(useThemeStore.getState().activeTuning.surface_blur).toBe(20);

      // 2. 跨基底与同基底混合：mio_fluid solid 跨基底忽略，mio_liquid_glass solid 跨基底忽略，mio_neumorphism monolith 合法迁入
      localStorage.clear();
      localStorage.setItem(
        KEY_SURFACE_V3,
        JSON.stringify({
          mio_fluid: { baseKind: "solid", opacity: 0.9, blurPx: 0, borderOpacity: 0.2 },
          mio_liquid_glass: { baseKind: "solid", opacity: 0.9, blurPx: 0, borderOpacity: 0.2 },
          mio_neumorphism: { baseKind: "monolith", opacity: 1, blurPx: 0, borderOpacity: 0.35 },
          corrupted_entry: "not-an-object",
        }),
      );
      useThemeStore.getState().reloadFromStorage();
      expect(useThemeStore.getState().activeTuning).toEqual({
        surface_opacity: 0.7,
        surface_blur: 20,
        border_strength: 1,
      });

      useThemeStore.getState().setStyleKitId("mio_liquid_glass");
      expect(useThemeStore.getState().activeTuning).toEqual({
        glass_opacity: 0.68,
        glass_blur: 22,
        rim_strength: 1,
      });

      useThemeStore.getState().setStyleKitId("mio_neumorphism");
      expect(useThemeStore.getState().activeTuning).toEqual({ bevel_strength: 0.35 });

      // 3. 同基底合法数值迁入（mio_fluid glass + mio_liquid_glass liquid_glass），重置后冷启绝不从 v3 复活
      localStorage.clear();
      localStorage.setItem(
        KEY_SURFACE_V3,
        JSON.stringify({
          mio_fluid: { baseKind: "glass", opacity: 0.82, blurPx: 28, borderOpacity: 0.55 },
          mio_liquid_glass: {
            baseKind: "liquid_glass",
            opacity: 0.75,
            blurPx: 30,
            borderOpacity: 0.4,
          },
        }),
      );
      useThemeStore.getState().reloadFromStorage();
      expect(useThemeStore.getState().activeTuning).toEqual({
        surface_opacity: 0.82,
        surface_blur: 28,
        border_strength: 0.55,
      });

      useThemeStore.getState().resetStyleTuning();
      expect(useThemeStore.getState().activeTuning.surface_blur).toBe(20);
      expect(useThemeStore.getState().isTuningCustomized).toBe(false);

      // 模拟冷重启：v3 仍在盘上，但 mio_fluid 绝不得复活，同时 mio_liquid_glass 的迁移值保持完整
      useThemeStore.getState().reloadFromStorage();
      expect(useThemeStore.getState().activeTuning).toEqual({
        surface_opacity: 0.7,
        surface_blur: 20,
        border_strength: 1,
      });
      useThemeStore.getState().setStyleKitId("mio_liquid_glass");
      expect(useThemeStore.getState().activeTuning).toEqual({
        glass_opacity: 0.75,
        glass_blur: 30,
        rim_strength: 0.4,
      });
    });

    it("新键保持 mio.desktop.theme. 前缀触发 PetOverlayWindowApp storage 重载，且热卸载不覆写 KEY_STYLE_KIT", async () => {
      expect(KEY_TUNING_V4.startsWith("mio.desktop.theme.")).toBe(true);

      // 挂载真实 PetOverlayWindowApp，验证跨窗 storage 事件触发 reloadFromStorage 与 DOM 同步
      const overlay = render(<PetOverlayWindowApp />);
      localStorage.setItem(
        KEY_TUNING_V4,
        JSON.stringify({ mio_fluid: { surface_opacity: 0.88, surface_blur: 30, border_strength: 0.5 } }),
      );
      act(() => {
        window.dispatchEvent(
          new StorageEvent("storage", {
            key: KEY_TUNING_V4,
            newValue: localStorage.getItem(KEY_TUNING_V4),
          }),
        );
      });
      await waitFor(() => {
        expect(useThemeStore.getState().activeTuning.surface_blur).toBe(30);
      });
      expect(document.documentElement.style.getPropertyValue("--mio-slot-card-backdrop")).toContain(
        "blur(30px)",
      );
      overlay.unmount();

      // 热卸载动态注册包：仅运行时回退至默认包，严禁覆写 localStorage 中的 KEY_STYLE_KIT
      const hotPack = makeCustomPack({ id: "custom_hot_keep_storage_t07", label: "热插拔包" });
      registerTempPack(hotPack);
      useThemeStore.getState().setStyleKitId(hotPack.id);
      expect(localStorage.getItem(KEY_STYLE_KIT)).toBe(hotPack.id);
      expect(useThemeStore.getState().styleKitId).toBe(hotPack.id);

      unregisterStylePack(hotPack.id);
      expect(useThemeStore.getState().styleKitId).toBe(DEFAULT_STYLE_PACK_ID);
      expect(document.documentElement.dataset.styleKit).toBe(DEFAULT_STYLE_PACK_ID);
      expect(localStorage.getItem(KEY_STYLE_KIT)).toBe(hotPack.id);

      // 插件重新注册后自动无损恢复
      registerTempPack(hotPack);
      expect(useThemeStore.getState().styleKitId).toBe(hotPack.id);
    });
  });

  describe("T08: 1 风格包 = 1 字体家族 + 保留阅读字号/字重", () => {
    it("applyResolvedStylePackToDocument 派发 --mio-font-ui/mono 与 --mio-chat-font-family，PreferenceFontPanel 仅保留字号与字重", () => {
      const monoPack = makeCustomPack({
        id: "custom_mono_font_t08",
        label: "终端等宽包",
        tokens: {
          ...resolveStylePack("mio_fluid").tokens,
          typography: {
            ...resolveStylePack("mio_fluid").tokens.typography,
            fontFamily: '"JetBrains Mono", "Cascadia Code", monospace',
            monoFontFamily: '"JetBrains Mono", monospace',
          },
        },
      });
      registerTempPack(monoPack);

      applyResolvedStylePackToDocument(monoPack, THEME_PRESETS.claude.dark, true, {}, "standard");
      const root = document.documentElement;
      expect(root.style.getPropertyValue("--mio-font-ui")).toBe(
        '"JetBrains Mono", "Cascadia Code", monospace',
      );
      expect(root.style.getPropertyValue("--mio-font-mono")).toBe('"JetBrains Mono", monospace');
      expect(root.style.getPropertyValue("--mio-chat-font-family")).toBe(
        '"JetBrains Mono", "Cascadia Code", monospace',
      );

      // 渲染真实 PreferenceFontPanel：不再出现字体家族选择或导入外部字体入口
      render(<PreferenceFontPanel />);
      expect(screen.queryByText("字体家族")).toBeNull();
      expect(screen.queryByText("微软雅黑")).toBeNull();
      expect(screen.queryByText("明朝 / 宋体")).toBeNull();
      expect(screen.queryByText(/导入.*字体/)).toBeNull();
      expect(screen.getByText(/字体家族由当前 UI 风格包统一决定/)).toBeTruthy();

      // 保留字号与字重调节且真实写入 CSS 变量，同时不覆写 --mio-chat-font-family
      const sizeSlider = screen.getByLabelText("字号大小") as HTMLInputElement;
      fireEvent.change(sizeSlider, { target: { value: "18" } });
      fireEvent.click(screen.getByRole("button", { name: "半粗 (600)" }));

      expect(root.style.getPropertyValue("--mio-chat-font-size")).toBe("18px");
      expect(root.style.getPropertyValue("--mio-chat-font-weight")).toBe("600");
      expect(root.style.getPropertyValue("--mio-chat-font-family")).toBe(
        '"JetBrains Mono", "Cascadia Code", monospace',
      );

      // GPU 预热器消费已注册 StylePack 的主字体栈
      const warmupPromise = runGpuCompositorWarmup({ timeoutMs: 0 });
      expect(warmupPromise).toBeInstanceOf(Promise);
    });
  });

  describe("T09: PreferenceSuspensions 非破坏性暂挂与切回无损恢复", () => {
    it("全暂挂测试包下有效视觉态与真实聊天气泡/DOM 同步暂挂，底层 store 与 localStorage 原值 100% 不变且切回即恢复", () => {
      // 1. 先开启壁纸、渐变墨水、头像涌动与消息气泡
      const prefs = usePreferencesStore.getState();
      prefs.update("bgSourcePolicy", "local");
      prefs.update("bgMode", "image");
      prefs.update("bgImageSource", "url");
      prefs.update("bgImageUrl", "https://example.com/preserved-wall.webp");
      prefs.update("avatarSurge", true);
      prefs.update("showMessageBubble", true);
      useThemeStore.getState().setInkPackId("jade_ink");

      const fullSuspendPack = makeCustomPack({
        id: "custom_full_suspend_t09",
        label: "全暂挂极简包",
        suspensions: createPreferenceSuspensions({
          suspendWallpaper: true,
          suspendInkPack: true,
          suspendAvatarSurge: true,
          suspendMessageBubble: true,
          suspendColorTransition: true,
        }),
      });
      registerTempPack(fullSuspendPack);

      function VisualPrefsProbe() {
        const eff = useEffectiveVisualPrefs();
        return (
          <div
            data-testid="effective-visual-probe"
            data-bg-mode={eff.background.bgMode}
            data-bg-url={eff.background.activeImageUrl}
            data-ink={eff.inkPackId}
            data-surge={String(eff.avatarSurge)}
            data-bubble={String(eff.showMessageBubble)}
            data-transition={String(eff.colorTransitionMs)}
          />
        );
      }

      const sampleMsg: ChatMessage = {
        id: "msg-t09",
        role: "Assistant",
        parts: [{ type: "text", content: "测试暂挂消息正文" }],
        slotOrder: 0,
        versionIndex: 0,
        isSelected: true,
        source: "assistant",
      };

      const view = render(
        <>
          <VisualPrefsProbe />
          <MessageBubble message={sampleMsg} streaming={true} />
        </>,
      );

      // 常规风格下全部特效开启
      const probe = screen.getByTestId("effective-visual-probe");
      expect(probe.getAttribute("data-bg-mode")).toBe("image");
      expect(probe.getAttribute("data-bg-url")).toBe("https://example.com/preserved-wall.webp");
      expect(probe.getAttribute("data-ink")).toBe("jade_ink");
      expect(probe.getAttribute("data-surge")).toBe("true");
      expect(probe.getAttribute("data-bubble")).toBe("true");
      expect(Number(probe.getAttribute("data-transition"))).toBeGreaterThan(0);
      expect(view.container.querySelector(".mio-avatar-surge")).not.toBeNull();
      expect(view.container.querySelector(".mio-slot-assistant-bubble")).not.toBeNull();

      // 切入全暂挂包
      act(() => {
        useThemeStore.getState().setStyleKitId(fullSuspendPack.id);
      });

      // 有效态、DOM 与真实聊天组件均呈暂挂/标准态
      expect(probe.getAttribute("data-bg-mode")).toBe("default");
      expect(probe.getAttribute("data-bg-url")).toBe("");
      expect(probe.getAttribute("data-ink")).toBe("standard");
      expect(probe.getAttribute("data-surge")).toBe("false");
      expect(probe.getAttribute("data-bubble")).toBe("false");
      expect(probe.getAttribute("data-transition")).toBe("0");

      const root = document.documentElement;
      expect(root.dataset.inkPack).toBe("standard");
      expect(root.dataset.suspendsWallpaper).toBe("true");
      expect(root.dataset.suspendsInkPack).toBe("true");
      expect(root.dataset.suspendsAvatarSurge).toBe("true");
      expect(root.dataset.suspendsMessageBubble).toBe("true");
      expect(root.style.getPropertyValue("--mio-color-transition-duration")).toBe("0ms");
      expect(view.container.querySelector(".mio-avatar-surge")).toBeNull();
      expect(view.container.querySelector(".mio-slot-assistant-bubble")).toBeNull();

      // 底层持久化 store 与 localStorage 原值 100% 不变
      const rawPrefs = usePreferencesStore.getState();
      expect(rawPrefs.bgMode).toBe("image");
      expect(rawPrefs.bgImageUrl).toBe("https://example.com/preserved-wall.webp");
      expect(rawPrefs.avatarSurge).toBe(true);
      expect(rawPrefs.showMessageBubble).toBe(true);
      expect(useThemeStore.getState().inkPackId).toBe("jade_ink");

      const persistedPrefs = JSON.parse(localStorage.getItem(PREFERENCES_STORAGE_KEY)!) as Record<
        string,
        unknown
      >;
      expect(persistedPrefs.bgMode).toBe("image");
      expect(persistedPrefs.bgImageUrl).toBe("https://example.com/preserved-wall.webp");
      expect(persistedPrefs.avatarSurge).toBe(true);
      expect(persistedPrefs.showMessageBubble).toBe(true);
      expect(localStorage.getItem(KEY_INK_PACK)).toBe("jade_ink");

      // 纯函数校验
      const pureSuspended = resolveEffectiveVisualPrefs(
        {
          background: {
            bgMode: "image",
            bgSolidColor: "#FFFFFF",
            bgGradientId: "aurora",
            bgOpacity: 0.5,
            activeImageUrl: "https://example.com/a.webp",
            isNodeManaged: false,
          },
          inkPackId: "jade_ink",
          avatarSurge: true,
          showMessageBubble: true,
          colorTransitionMs: 220,
        },
        fullSuspendPack.suspensions,
      );
      expect(pureSuspended.background.bgMode).toBe("default");
      expect(pureSuspended.inkPackId).toBe("standard");
      expect(pureSuspended.avatarSurge).toBe(false);
      expect(pureSuspended.showMessageBubble).toBe(false);
      expect(pureSuspended.colorTransitionMs).toBe(0);

      // 切回 mio_fluid 后全部原特效自动无损恢复
      act(() => {
        useThemeStore.getState().setStyleKitId("mio_fluid");
      });

      expect(probe.getAttribute("data-bg-mode")).toBe("image");
      expect(probe.getAttribute("data-bg-url")).toBe("https://example.com/preserved-wall.webp");
      expect(probe.getAttribute("data-ink")).toBe("jade_ink");
      expect(probe.getAttribute("data-surge")).toBe("true");
      expect(probe.getAttribute("data-bubble")).toBe("true");
      expect(probe.getAttribute("data-transition")).toBe("220");
      expect(root.dataset.inkPack).toBe("jade_ink");
      expect(root.style.getPropertyValue("--mio-color-transition-duration")).toBe("220ms");
      expect(view.container.querySelector(".mio-avatar-surge")).not.toBeNull();
      expect(view.container.querySelector(".mio-slot-assistant-bubble")).not.toBeNull();
    });
  });

  describe("PluginUiPanel: 订阅 tuningByStyleKit 与字体变量同步重注入", () => {
    it("调节风格包微调参数后 PluginUiPanel 重新注入最新 CSS 变量至 iframe srcDoc", async () => {
      const tuningReactivePack = makeCustomPack({
        id: "custom_plugin_iframe_pack",
        label: "插件联动测试包",
        tuningSchema: [
          {
            kind: "float_range",
            key: "panel_tint",
            label: "面板染色",
            min: 0,
            max: 1,
            step: 0.5,
            defaultValue: 0,
          },
        ],
        paletteTransform: (base, _isDark, tuning) => ({
          bg: tuning.panel_tint === 1 ? "#112233" : base.bg,
          surface: base.surface,
          surfaceLow: base.surfaceLow,
          surfaceContainer: base.surfaceContainer,
          surfaceElevated: base.surfaceHigh,
          border: base.border,
          packVars: {},
        }),
      });
      registerTempPack(tuningReactivePack);
      useThemeStore.getState().setStyleKitId(tuningReactivePack.id);

      const prevClient = useNodeStore.getState().client;
      const fakeClient = {
        fetchPluginUiAsset: async () => new Blob(["<html><head></head><body>ok</body></html>"]),
        invokePluginUiAction: async () => ({}),
      } as unknown as MioBackendClient;
      useNodeStore.setState({ client: fakeClient });

      const fakePlugin: InstalledPlugin = {
        manifest: {
          id: "demo-ui-plugin",
          name: "Demo UI",
          version: "1.0.0",
          description: "test",
          author: "mio",
          tools: [],
        },
        enabled: true,
        parsedUi: { entry: "index.html" },
      } as unknown as InstalledPlugin;

      try {
        render(<PluginUiPanel plugin={fakePlugin} />);
        const iframe = (await screen.findByTitle("Demo UI")) as HTMLIFrameElement;
        expect(iframe.getAttribute("srcdoc")).toContain("--mio-font-ui:");
        expect(iframe.getAttribute("srcdoc")).not.toContain("#112233");

        act(() => {
          useThemeStore.getState().setStyleTuningValue("panel_tint", 1);
        });

        await waitFor(() => {
          expect(iframe.getAttribute("srcdoc")).toContain("#112233");
        });
      } finally {
        useNodeStore.setState({ client: prevClient });
      }
    });
  });
});
