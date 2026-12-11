import { useEffect, useRef, useState } from "react";
import { ErrorBoundary } from "@/designsystem/components/ErrorBoundary";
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
import { PluginsSection } from "./sections/PluginsSection";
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
  tools_plugins: "安装插件",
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
export function SettingsPage({ onConnect }: SettingsPageProps) {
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
    <div className="flex min-h-0 min-w-0 flex-1 overflow-hidden">
      {/* 左列独立滚动区：主题色树形可展开导航 */}
      <div className="w-[252px] shrink-0 overflow-y-auto border-r border-[var(--mio-border)]/65 bg-[var(--mio-surface)]/45 px-3.5 py-5">
        <SettingsTreeNav activeSection={section} onSelectSection={setSection} />
      </div>

      {/* 右列独立滚动区：子页标题 + 右上新建胶囊 + 当前子页内容（切换分类自动回顶） */}
      <div ref={detailScrollRef} className="min-w-0 flex-1 overflow-y-auto px-6 py-6">
        <div className="mx-auto flex w-full max-w-[var(--mio-page-column)] flex-col gap-4">
          <div className="flex items-center justify-between gap-3">
            <h2 className="m-0 text-[16px] font-semibold tracking-tight text-[var(--mio-text)]">
              {activeLabel}
            </h2>
            {createLabel && (
              <button
                type="button"
                onClick={() => setCreateSignal((n) => n + 1)}
                style={{
                  boxShadow:
                    "0 6px 18px -8px color-mix(in srgb, var(--mio-accent) 60%, transparent)",
                }}
                className="mio-tactile inline-flex h-8 cursor-pointer items-center gap-1.5 rounded-full bg-[var(--mio-accent)] px-3.5 text-[12.5px] font-medium text-[var(--mio-accent-fg)]"
              >
                <AppIcons.Add className="h-4 w-4" />
                <span>{createLabel}</span>
              </button>
            )}
          </div>
          <ErrorBoundary resetKey={section} compact>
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
            {section === "tools_plugins" && <PluginsSection createSignal={createSignal} />}
            {section === "skills" && <SkillsSection createSignal={createSignal} />}
            {section === "knowledge" && <KnowledgeSection createSignal={createSignal} />}
            {section === "memory" && <MemorySection createSignal={createSignal} />}
            {section === "workenv" && <WorkEnvSection createSignal={createSignal} />}
            {section === "automation" && <AutomationSection createSignal={createSignal} />}
            {section === "data_backup" && <DataBackupSection />}
            {section === "media" && <MediaSection />}
            {section === "netcapture" && <NetcaptureSection />}
            {section === "logs" && <LogsSection />}
          </ErrorBoundary>
        </div>
      </div>
    </div>
  );
}
