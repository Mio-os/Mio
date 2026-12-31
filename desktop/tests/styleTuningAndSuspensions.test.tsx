import { act, cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it } from "vitest";
import {
  getPrimaryStylePackId,
  isSyntacticallySafeStyleKitId,
  registerStylePack,
  resolveStylePack,
  StyleTuningPanel,
  unregisterStylePack,
  type StylePack,
  type StylePackPreviewProps,
  type StyleTuningSchema,
} from "@/designsystem";
import { PetOverlayWindowApp } from "@/features/pets/PetOverlayWindowApp";
import { PreferenceVisualPanel } from "@/features/settings/PreferenceVisualPanel";
import { usePreferencesStore } from "@/store/preferencesStore";
import { useThemeStore } from "@/store/themeStore";

const KEY_STYLE_KIT = "mio.desktop.theme.styleKit.v3";
const KEY_TUNING_V4 = "mio.desktop.theme.tuningByStyle.v4";
const KEY_SURFACE_V3 = "mio.desktop.theme.surfaceByStyle.v3";

function makeCustomPack(overrides: Partial<StylePack> & { id: string }): StylePack {
  const base = resolveStylePack("mio_fluid");
  return {
    ...base,
    label: overrides.label ?? overrides.id,
    description: overrides.description ?? "自定义测试风格包",
    ...overrides,
  };
}

describe("Task D2 (Part 1): 持久化迁移 (v4)、白名单清洗与声明式微调 UI (T05-T07)", () => {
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

  describe("T05: 白名单清洗、越界钳位、原型污染防护与控制符 ID 拦截", () => {
    it("通过真 useThemeStore 拦截未声明 key (baseKind/evil_key)、钳位越界值并回落 NaN", () => {
      const store = useThemeStore.getState();
      expect(store.styleKitId).toBe("mio_fluid");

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

    it("在 v4/v3 存储与 setStyleTuningValue 注入 __proto__/constructor/prototype 均零污染", () => {
      localStorage.setItem(
        KEY_TUNING_V4,
        '{"__proto__":{"polluted":true},"constructor":{"surface_blur":32},"prototype":{"surface_blur":30},"mio_fluid":{"__proto__":{"polluted":true},"constructor":123,"prototype":"bad","surface_blur":24}}',
      );
      localStorage.setItem(
        KEY_SURFACE_V3,
        '{"__proto__":{"baseKind":"glass","blurPx":30},"constructor":{"baseKind":"glass","blurPx":30},"prototype":{"baseKind":"glass","blurPx":30}}',
      );

      useThemeStore.getState().reloadFromStorage();
      useThemeStore.getState().setStyleTuningValue("__proto__", "polluted");
      useThemeStore.getState().setStyleTuningValue("constructor", "polluted");
      useThemeStore.getState().setStyleTuningValue("prototype", "polluted");

      const st = useThemeStore.getState();
      expect(({} as Record<string, unknown>).polluted).toBeUndefined();
      expect(Object.prototype.hasOwnProperty.call(st.tuningByStyleKit, "__proto__")).toBe(false);
      expect(Object.prototype.hasOwnProperty.call(st.tuningByStyleKit, "constructor")).toBe(false);
      expect(Object.prototype.hasOwnProperty.call(st.tuningByStyleKit, "prototype")).toBe(false);
      expect(Object.prototype.hasOwnProperty.call(st.activeTuning, "__proto__")).toBe(false);
      expect(Object.prototype.hasOwnProperty.call(st.activeTuning, "constructor")).toBe(false);
      expect(Object.prototype.hasOwnProperty.call(st.activeTuning, "prototype")).toBe(false);
      expect(st.activeTuning.surface_blur).toBe(24);
    });
  });

  describe("T06: 声明式微调 UI 闭环、PreviewCard 委托、无 ModalDialog 与空 schema 零渲染", () => {
    it("PreferenceVisualPanel 在 mio_fluid 下原位折叠渲染 3 项微调，实时写 DOM/v4 且空 schema 完全隐藏", () => {
      const CustomPreview = ({ baseInput }: StylePackPreviewProps) => (
        <div data-testid="custom-empty-preview" data-dark={String(baseInput.isDark)}>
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

      expect(document.querySelector('[data-style-pack-preview="mio_fluid"]')).not.toBeNull();
      expect(screen.getByTestId("custom-empty-preview")).toBeTruthy();
      expect(screen.queryByText("表面材质")).toBeNull();
      expect(screen.queryByText("细颗粒")).toBeNull();
      expect(document.querySelector(".mio-modal-backdrop")).toBeNull();

      const toggleBtn = screen.getByRole("button", { name: /风格参数微调/ });
      expect(toggleBtn.getAttribute("aria-expanded")).toBe("false");
      fireEvent.click(toggleBtn);
      expect(toggleBtn.getAttribute("aria-expanded")).toBe("true");
      expect(document.querySelector(".mio-modal-backdrop")).toBeNull();

      expect(screen.getByLabelText("表面不透明度")).toBeTruthy();
      expect(screen.getByLabelText("背景模糊强度")).toBeTruthy();
      expect(screen.getByLabelText("描边对比强度")).toBeTruthy();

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

      fireEvent.click(screen.getByRole("button", { name: /无微调自定义包/ }));
      expect(document.querySelector('[data-style-tuning-panel="true"]')).toBeNull();
      expect(screen.queryByRole("button", { name: /风格参数微调/ })).toBeNull();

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

  describe("T07 / Wave 1 T6: 清零旧 v3 表面迁移债务（静默忽略残留键）+ 老 savedColors 无损升格 48 槽 + 跨窗重载", () => {
    it("盘上残留旧 surfaceByStyle.v3 一律静默忽略且永不回写；老 savedColors {id,name,seedHex,variant} 幂等无损升格为完整 48 槽冻结结构", () => {
      // 1. 截断损坏或合法的旧 surfaceByStyle.v3 均被静默忽略，零崩溃且不影响默认值
      localStorage.setItem(KEY_SURFACE_V3, '{"mio_fluid":{"baseKind":"glass","blurPx":28');
      useThemeStore.getState().reloadFromStorage();
      expect(useThemeStore.getState().activeTuning.surface_blur).toBe(20);

      localStorage.clear();
      localStorage.setItem(
        KEY_SURFACE_V3,
        JSON.stringify({
          mio_fluid: { baseKind: "glass", opacity: 0.7, blurPx: 28, borderOpacity: 0 },
          mio_liquid_glass: { baseKind: "liquid_glass", opacity: 0.75, blurPx: 30, borderOpacity: 0.4 },
          mio_neumorphism: { baseKind: "monolith", borderOpacity: 0.35 },
        }),
      );
      useThemeStore.getState().reloadFromStorage();
      expect(useThemeStore.getState().activeTuning).toEqual({
        surface_opacity: 0.7,
        surface_blur: 20,
        border_strength: 1,
        show_message_bubble: true,
        avatar_surge: true,
      });
      useThemeStore.getState().setStyleKitId("mio_neumorphism");
      expect(useThemeStore.getState().activeTuning).toEqual({
        bevel_strength: 1,
        show_message_bubble: true,
        avatar_surge: true,
      });
      useThemeStore.getState().setStyleKitId("mio_liquid_glass");
      expect(useThemeStore.getState().activeTuning).toEqual({
        glass_opacity: 0.68,
        glass_blur: 22,
        rim_strength: 1,
        show_message_bubble: true,
        avatar_surge: true,
      });

      // 写入新微调后不再写出旧 v3 键
      localStorage.removeItem(KEY_SURFACE_V3);
      useThemeStore.getState().setStyleTuningValue("glass_blur", 26);
      expect(localStorage.getItem(KEY_SURFACE_V3)).toBeNull();

      // 2. 老格式 savedColors.v3 ({ id, name, seedHex, variant }) 读盘幂等无损升格为完整 48+48 槽冻结结构
      localStorage.setItem(
        "mio.desktop.theme.savedColors.v3",
        JSON.stringify([
          { id: "legacy-1", name: "老暖陶", seedHex: "#b85434", variant: "expressive" },
        ]),
      );
      localStorage.setItem("mio.desktop.theme.activeCustomColor.v3", "legacy-1");
      useThemeStore.getState().reloadFromStorage();
      const firstPass = useThemeStore.getState().savedColorThemes;
      expect(firstPass).toHaveLength(1);
      expect(firstPass[0].id).toBe("legacy-1");
      expect(firstPass[0].seedHex).toBe("#B85434");
      expect(firstPass[0].colorMode).toBe("one");
      expect(firstPass[0].spec).toBe("spec2021");
      expect(firstPass[0].variant).toBe("expressive");
      expect(firstPass[0].seeds).toEqual(["#B85434"]);
      expect(firstPass[0].contrastLevel).toBe(0);
      expect(Object.keys(firstPass[0].lightScheme)).toHaveLength(48);
      expect(Object.keys(firstPass[0].darkScheme)).toHaveLength(48);

      // 二次冷重载结果 100% 幂等一致
      useThemeStore.getState().reloadFromStorage();
      expect(useThemeStore.getState().savedColorThemes).toEqual(firstPass);
    });

    it("新键保持 mio.desktop.theme. 前缀触发 PetOverlayWindowApp storage 重载并维持透明底，且热卸载不覆写 KEY_STYLE_KIT", async () => {
      expect(KEY_TUNING_V4.startsWith("mio.desktop.theme.")).toBe(true);

      const overlay = render(<PetOverlayWindowApp />);
      document.documentElement.style.backgroundColor = "rgb(17, 34, 51)";
      localStorage.setItem(
        KEY_TUNING_V4,
        JSON.stringify({
          mio_fluid: { surface_opacity: 0.88, surface_blur: 30, border_strength: 0.5 },
        }),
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
      expect(document.documentElement.style.backgroundColor).toBe("transparent");
      expect(document.documentElement.style.backgroundImage).toBe("none");
      overlay.unmount();

      const hotPack = makeCustomPack({ id: "custom_hot_keep_storage_t07", label: "热插拔包" });
      registerTempPack(hotPack);
      useThemeStore.getState().setStyleKitId(hotPack.id);
      expect(localStorage.getItem(KEY_STYLE_KIT)).toBe(hotPack.id);
      expect(useThemeStore.getState().styleKitId).toBe(hotPack.id);

      unregisterStylePack(hotPack.id);
      expect(useThemeStore.getState().styleKitId).toBe(getPrimaryStylePackId());
      expect(document.documentElement.dataset.styleKit).toBe(getPrimaryStylePackId());
      expect(localStorage.getItem(KEY_STYLE_KIT)).toBe(hotPack.id);

      registerTempPack(hotPack);
      expect(useThemeStore.getState().styleKitId).toBe(hotPack.id);
    });
  });
});
