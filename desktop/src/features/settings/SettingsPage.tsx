import { useEffect, useRef, useState } from "react";
import { IconButton } from "@/designsystem/components/IconButton";
import { PageHeader } from "@/designsystem/components/PageHeader";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useNavStore, type SettingsSectionId } from "@/store/navStore";
import { findSectionLabel, SettingsTreeNav } from "./SettingsTreeNav";
import { AppearanceSection } from "./sections/AppearanceSection";
import { AssistantsSection } from "./sections/AssistantsSection";
import { AutomationSection } from "./sections/AutomationSection";
import { ChatPreferencesSection } from "./sections/ChatPreferencesSection";
import { DataBackupSection } from "./sections/DataBackupSection";
import { LogsSection, NetcaptureSection } from "./sections/DebugSection";
import { GlobalConfigSection } from "./sections/GlobalConfigSection";
import { ImageProvidersSection } from "./sections/ImageProvidersSection";
import { KnowledgeSection } from "./sections/KnowledgeSection";
import { MediaSection } from "./sections/MediaSection";
import { MemorySection } from "./sections/MemorySection";
import { NodesSection } from "./sections/NodesSection";
import { PromptsSection } from "./sections/PromptsSection";
import { ProvidersSection } from "./sections/ProvidersSection";
import { SkillsSection } from "./sections/SkillsSection";
import { ToolsMcpSection } from "./sections/ToolsMcpSection";
import { VideoProvidersSection } from "./sections/VideoProvidersSection";
import { VoiceProvidersSection } from "./sections/VoiceProvidersSection";
import { WorkEnvSection } from "./sections/WorkEnvSection";

const CREATABLE_SECTIONS: Readonly<Partial<Record<SettingsSectionId, string>>> = {
  appearance_theme: "新建自定义主题",
  nodes: "新建服务器节点",
  providers_general: "新建通用模型提供商",
  providers_image: "新建图像生成渠道",
  providers_asr: "新建语音识别渠道",
  providers_tts: "新建语音合成渠道",
  providers_video: "新建视频生成渠道",
  assistants: "新建角色卡",
  prompts_presets: "新建提示预设",
  prompts_regex: "新建显示正则",
  tools_mcp: "新建 MCP 服务",
  skills: "新建技能",
  knowledge: "新建知识库",
  memory: "新建记忆",
  workenv: "新建脚本容器",
  automation: "新建自动化任务",
};

interface SettingsPageProps {
  onBack: () => void;
  onConnect: () => void;
}

/**
 * 全屏覆盖页：设置（主题色嵌套树形左栏 + 独立滚动右栏 + 全站统一右上角 `+` 新建入口）。
 */
export function SettingsPage({ onBack, onConnect }: SettingsPageProps) {
  const section = useNavStore((s) => s.settingsSection);
  const setSection = useNavStore((s) => s.setSettingsSection);
  const detailScrollRef = useRef<HTMLDivElement>(null);
  const [createSignal, setCreateSignal] = useState(0);

  useEffect(() => {
    detailScrollRef.current?.scrollTo({ top: 0 });
  }, [section]);

  const activeLabel = findSectionLabel(section);
  const createLabel = CREATABLE_SECTIONS[section];

  return (
    <div className="flex min-w-0 flex-1 flex-col overflow-hidden">
      <PageHeader
        title="设置"
        subtitle={activeLabel}
        onBack={onBack}
        actions={
          createLabel ? (
            <IconButton
              label={createLabel}
              size="md"
              onClick={() => setCreateSignal((n) => n + 1)}
              className="rounded-full bg-[var(--mio-accent-soft)]/80 text-[var(--mio-accent-soft-fg)]"
            >
              <AppIcons.Add className="h-5 w-5" />
            </IconButton>
          ) : undefined
        }
      />

      <div className="flex min-h-0 flex-1 overflow-hidden">
        {/* 左列独立滚动区：主题色树形可展开导航 */}
        <div className="w-[252px] shrink-0 overflow-y-auto border-r border-[var(--mio-border)]/65 bg-[var(--mio-surface-low)]/50 px-3.5 py-5">
          <SettingsTreeNav activeSection={section} onSelectSection={setSection} />
        </div>

        {/* 右列独立滚动区：当前子页内容（切换分类自动回顶） */}
        <div ref={detailScrollRef} className="min-w-0 flex-1 overflow-y-auto px-6 py-6">
          <div className="mx-auto w-full max-w-[var(--mio-page-column)]">
            {section === "appearance_theme" && (
              <AppearanceSection subPage="theme" createSignal={createSignal} />
            )}
            {section === "appearance_surface" && (
              <AppearanceSection subPage="surface" createSignal={0} />
            )}
            {section === "appearance_bg" && (
              <AppearanceSection subPage="background" createSignal={0} />
            )}
            {section === "appearance_font" && (
              <AppearanceSection subPage="font" createSignal={0} />
            )}

            {section === "chat_render" && <ChatPreferencesSection subPage="render" />}
            {section === "chat_display" && <ChatPreferencesSection subPage="display" />}
            {section === "chat_behavior" && <ChatPreferencesSection subPage="behavior" />}

            {section === "global_config" && <GlobalConfigSection />}
            {section === "nodes" && (
              <NodesSection onConnect={onConnect} createSignal={createSignal} />
            )}
            {section === "providers_general" && (
              <ProvidersSection createSignal={createSignal} />
            )}
            {section === "providers_image" && (
              <ImageProvidersSection createSignal={createSignal} />
            )}
            {section === "providers_asr" && (
              <VoiceProvidersSection kind="asr" createSignal={createSignal} />
            )}
            {section === "providers_tts" && (
              <VoiceProvidersSection kind="tts" createSignal={createSignal} />
            )}
            {section === "providers_video" && (
              <VideoProvidersSection createSignal={createSignal} />
            )}
            {section === "assistants" && <AssistantsSection createSignal={createSignal} />}
            {section === "prompts_presets" && (
              <PromptsSection mode="presets" createSignal={createSignal} />
            )}
            {section === "prompts_regex" && (
              <PromptsSection mode="regex" createSignal={createSignal} />
            )}
            {section === "tools_mcp" && (
              <ToolsMcpSection mode="mcp" createSignal={createSignal} />
            )}
            {section === "tools_catalog" && <ToolsMcpSection mode="catalog" createSignal={0} />}
            {section === "tools_search" && <ToolsMcpSection mode="search" createSignal={0} />}
            {section === "tools_plugins" && <ToolsMcpSection mode="plugins" createSignal={0} />}
            {section === "skills" && <SkillsSection createSignal={createSignal} />}
            {section === "knowledge" && <KnowledgeSection createSignal={createSignal} />}
            {section === "memory" && <MemorySection createSignal={createSignal} />}
            {section === "workenv" && <WorkEnvSection createSignal={createSignal} />}
            {section === "automation" && <AutomationSection createSignal={createSignal} />}
            {section === "data_backup" && <DataBackupSection />}
            {section === "media" && <MediaSection />}
            {section === "netcapture" && <NetcaptureSection />}
            {section === "logs" && <LogsSection />}
          </div>
        </div>
      </div>
    </div>
  );
}
