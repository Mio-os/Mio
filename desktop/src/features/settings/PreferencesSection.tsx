import { useEffect, useState } from "react";
import { AppIcons, SettingsSubTabs, type SegmentedOption } from "@/designsystem";
import { useNavStore } from "@/store/navStore";
import { PreferenceChatPanel, PreferenceGeneralLayoutPanel } from "./PreferenceOtherPanels";
import { PreferenceVisualPanel } from "./PreferenceVisualPanel";

export type PreferenceTabId = "visual" | "chat" | "general";

const PREF_TABS: readonly SegmentedOption<PreferenceTabId>[] = [
  { value: "visual", label: "外观", icon: <AppIcons.Theme className="h-3.5 w-3.5" /> },
  { value: "chat", label: "聊天", icon: <AppIcons.Chat className="h-3.5 w-3.5" /> },
  { value: "general", label: "通用与布局", icon: <AppIcons.Layers className="h-3.5 w-3.5" /> },
];

function resolveInitialTab(raw: string | null): PreferenceTabId {
  if (raw === "chat") return "chat";
  if (raw === "general" || raw === "layout") return "general";
  return "visual";
}

/**
 * 通用设置 · 偏好设置（精炼收口为 3 栏：外观 / 聊天 / 通用与布局）。
 * 顶部分段栏仅承载分层切换，所有外观自定义操作收口于「UI 风格」卡片内部。
 */
export function PreferencesSection() {
  const initialSubTab = useNavStore((s) => s.settingsSubTab);
  const [tab, setTab] = useState<PreferenceTabId>(() => resolveInitialTab(initialSubTab));

  useEffect(() => {
    if (initialSubTab) {
      setTab(resolveInitialTab(initialSubTab));
    }
  }, [initialSubTab]);

  return (
    <div className="flex flex-col gap-4">
      <SettingsSubTabs value={tab} options={PREF_TABS} onChange={setTab} />

      {tab === "visual" && <PreferenceVisualPanel />}
      {tab === "chat" && <PreferenceChatPanel />}
      {tab === "general" && <PreferenceGeneralLayoutPanel />}
    </div>
  );
}
