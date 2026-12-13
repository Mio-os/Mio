import { useEffect, useRef, useState } from "react";
import { SettingsSubTabs, type SegmentedOption } from "@/designsystem";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useNavStore } from "@/store/navStore";
import {
  PreferenceChatPanel,
  PreferenceDebugPanel,
  PreferenceGeneralPanel,
  PreferenceLayoutPanel,
} from "./PreferenceOtherPanels";
import { PreferenceVisualPanel } from "./PreferenceVisualPanel";

export type PreferenceTabId = "visual" | "chat" | "layout" | "general" | "debug";

const PREF_TABS: readonly SegmentedOption<PreferenceTabId>[] = [
  { value: "visual", label: "外观", icon: <AppIcons.Theme className="h-3.5 w-3.5" /> },
  { value: "chat", label: "聊天", icon: <AppIcons.Chat className="h-3.5 w-3.5" /> },
  { value: "layout", label: "布局", icon: <AppIcons.Layers className="h-3.5 w-3.5" /> },
  { value: "general", label: "通用", icon: <AppIcons.ConfigBox className="h-3.5 w-3.5" /> },
  { value: "debug", label: "调试", icon: <AppIcons.Debug className="h-3.5 w-3.5" /> },
];

interface PreferencesSectionProps {
  createSignal: number;
  onCreateLabelChange?: (label: string | null) => void;
}

/**
 * 通用设置 · 第二项：偏好设置（严格对齐安卓 5 大分层：外观 / 聊天 / 布局 / 通用 / 调试）。
 * 左侧导航树停在二级，5 大分层在右侧顶部以统一分段栏原地切换，零弹窗。
 */
export function PreferencesSection({
  createSignal,
  onCreateLabelChange,
}: PreferencesSectionProps) {
  const initialSubTab = useNavStore((s) => s.settingsSubTab);
  const [tab, setTab] = useState<PreferenceTabId>(() =>
    PREF_TABS.some((t) => t.value === initialSubTab)
      ? (initialSubTab as PreferenceTabId)
      : "visual",
  );
  const [creatingTheme, setCreatingTheme] = useState(false);
  const lastSignalRef = useRef(createSignal);

  useEffect(() => {
    if (initialSubTab && PREF_TABS.some((t) => t.value === initialSubTab)) {
      setTab(initialSubTab as PreferenceTabId);
      setCreatingTheme(false);
    }
  }, [initialSubTab]);

  useEffect(() => {
    if (createSignal > lastSignalRef.current && tab === "visual") {
      setCreatingTheme(true);
    }
    lastSignalRef.current = createSignal;
  }, [createSignal, tab]);

  useEffect(() => {
    onCreateLabelChange?.(tab === "visual" && !creatingTheme ? "新建自定义主题" : null);
    return () => onCreateLabelChange?.(null);
  }, [tab, creatingTheme, onCreateLabelChange]);

  return (
    <div className="flex flex-col gap-4">
      <SettingsSubTabs
        value={tab}
        options={PREF_TABS}
        onChange={(next) => {
          setTab(next);
          setCreatingTheme(false);
        }}
      />

      {tab === "visual" && (
        <PreferenceVisualPanel
          creatingTheme={creatingTheme}
          onCreatingThemeChange={setCreatingTheme}
        />
      )}
      {tab === "chat" && <PreferenceChatPanel />}
      {tab === "layout" && <PreferenceLayoutPanel />}
      {tab === "general" && <PreferenceGeneralPanel />}
      {tab === "debug" && <PreferenceDebugPanel />}
    </div>
  );
}
