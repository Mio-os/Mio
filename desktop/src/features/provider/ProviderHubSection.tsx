import { useCallback, useEffect, useLayoutEffect, useMemo, useState } from "react";
import { hasNodeCapability } from "@/api/capabilities";
import { AppIcons, SettingsSubTabs, type SegmentedOption } from "@/designsystem";
import { useNavStore } from "@/store/navStore";
import { useNodeStore } from "@/store/nodeStore";
import { ImageProvidersSection } from "./ImageProvidersSection";
import { ProvidersSection } from "./ProvidersSection";
import { VideoProvidersSection } from "./VideoProvidersSection";
import { VoiceProvidersSection } from "./VoiceProvidersSection";

export type ProviderHubTab = "general" | "image" | "asr" | "tts" | "video";

const CREATE_LABEL_BY_TAB: Record<ProviderHubTab, string> = {
  general: "新建通用模型提供商",
  image: "新建图像生成渠道",
  asr: "新建语音识别渠道",
  tts: "新建语音合成渠道",
  video: "新建视频生成渠道",
};

interface ProviderHubSectionProps {
  createSignal: number;
  onCreateLabelChange?: (label: string | null) => void;
}

/**
 * 服务配置 · 提供商统一入口（独立模块 `features/provider`，1:1 对齐安卓 `ProviderHubScreen`）：
 * 右侧顶部分段切换「通用模型 / 图像生成 / 语音识别 / 语音合成 / 视频生成」，5 渠道全部走主从双栏零弹窗。
 */
export function ProviderHubSection({
  createSignal,
  onCreateLabelChange,
}: ProviderHubSectionProps) {
  const serverInfo = useNodeStore((s) => s.serverInfo);
  const initialSubTab = useNavStore((s) => s.settingsSubTab);
  const setSettingsSection = useNavStore((s) => s.setSettingsSection);
  const [modelEditing, setModelEditing] = useState(false);

  const visibleTabs = useMemo(() => {
    const out: SegmentedOption<ProviderHubTab>[] = [
      { value: "general", label: "通用模型", icon: <AppIcons.Model className="h-3.5 w-3.5" /> },
    ];
    if (hasNodeCapability(serverInfo, "creation")) {
      out.push({ value: "image", label: "图像生成", icon: <AppIcons.Image className="h-3.5 w-3.5" /> });
    }
    if (hasNodeCapability(serverInfo, "voice")) {
      out.push(
        { value: "asr", label: "语音识别", icon: <AppIcons.Heartbeat className="h-3.5 w-3.5" /> },
        { value: "tts", label: "语音合成", icon: <AppIcons.Chat className="h-3.5 w-3.5" /> },
      );
    }
    if (hasNodeCapability(serverInfo, "creation")) {
      out.push({ value: "video", label: "视频生成", icon: <AppIcons.Video className="h-3.5 w-3.5" /> });
    }
    return out;
  }, [serverInfo]);

  const [tab, setTab] = useState<ProviderHubTab>(() =>
    visibleTabs.some((t) => t.value === initialSubTab)
      ? (initialSubTab as ProviderHubTab)
      : "general",
  );

  useEffect(() => {
    if (initialSubTab && visibleTabs.some((t) => t.value === initialSubTab)) {
      setTab(initialSubTab as ProviderHubTab);
      setModelEditing(false);
    }
  }, [initialSubTab, visibleTabs]);

  useEffect(() => {
    if (!visibleTabs.some((t) => t.value === tab)) {
      setTab("general");
    }
  }, [visibleTabs, tab]);

  useLayoutEffect(() => {
    const label = tab === "general" && modelEditing ? null : CREATE_LABEL_BY_TAB[tab];
    onCreateLabelChange?.(label);
  }, [tab, modelEditing, onCreateLabelChange]);

  const handleModelEditingChange = useCallback((hidden: boolean) => {
    setModelEditing(hidden);
  }, []);

  return (
    <div className="flex flex-col gap-4">
      <SettingsSubTabs
        value={tab}
        options={visibleTabs}
        onChange={(next) => {
          setTab(next);
          setModelEditing(false);
          setSettingsSection("providers", next);
        }}
      />

      {tab === "general" && (
        <ProvidersSection
          createSignal={createSignal}
          onHideCreateButtonChange={handleModelEditingChange}
        />
      )}
      {tab === "image" && <ImageProvidersSection createSignal={createSignal} />}
      {tab === "asr" && <VoiceProvidersSection kind="asr" createSignal={createSignal} />}
      {tab === "tts" && <VoiceProvidersSection kind="tts" createSignal={createSignal} />}
      {tab === "video" && <VideoProvidersSection createSignal={createSignal} />}
    </div>
  );
}
