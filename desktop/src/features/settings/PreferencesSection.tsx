import { useEffect, useState } from "react";
import { AppIcons, SettingsSubTabs, type SegmentedOption } from "@/designsystem";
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

/**
 * 通用设置 · 第二项：偏好设置（严格对齐安卓 5 大分层：外观 / 聊天 / 布局 / 通用 / 调试）。
 * 顶部分段栏仅承载分层切换，自定义主题与自定义材质包的新建入口就近归位于各自卡片小节旁。
 */
export function PreferencesSection() {
  const initialSubTab = useNavStore((s) => s.settingsSubTab);
  const [tab, setTab] = useState<PreferenceTabId>(() =>
    PREF_TABS.some((t) => t.value === initialSubTab)
      ? (initialSubTab as PreferenceTabId)
      : "visual",
  );

  useEffect(() => {
    if (initialSubTab && PREF_TABS.some((t) => t.value === initialSubTab)) {
      setTab(initialSubTab as PreferenceTabId);
    }
  }, [initialSubTab]);

  return (
    <div className="flex flex-col gap-4">
      <SettingsSubTabs value={tab} options={PREF_TABS} onChange={setTab} />

      {tab === "visual" && <PreferenceVisualPanel />}
      {tab === "chat" && <PreferenceChatPanel />}
      {tab === "layout" && <PreferenceLayoutPanel />}
      {tab === "general" && <PreferenceGeneralPanel />}
      {tab === "debug" && <PreferenceDebugPanel />}
    </div>
  );
}
