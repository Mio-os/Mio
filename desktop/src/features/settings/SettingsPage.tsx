import { useEffect, useRef } from "react";
import { PageHeader } from "@/designsystem/components/PageHeader";
import { AppIcons, type AppIconName } from "@/designsystem/icons/AppIcons";
import { useNavStore, type SettingsSectionId } from "@/store/navStore";
import { AppearanceSection } from "./sections/AppearanceSection";
import { AssistantsSection } from "./sections/AssistantsSection";
import { AutomationSection } from "./sections/AutomationSection";
import { ChatPreferencesSection } from "./sections/ChatPreferencesSection";
import { DataBackupSection } from "./sections/DataBackupSection";
import { LogsSection, NetcaptureSection } from "./sections/DebugSection";
import { GlobalConfigSection } from "./sections/GlobalConfigSection";
import { KnowledgeSection } from "./sections/KnowledgeSection";
import { MediaSection } from "./sections/MediaSection";
import { MemorySection } from "./sections/MemorySection";
import { NodesSection } from "./sections/NodesSection";
import { PromptsSection } from "./sections/PromptsSection";
import { ProvidersSection } from "./sections/ProvidersSection";
import { SkillsSection } from "./sections/SkillsSection";
import { ToolsMcpSection } from "./sections/ToolsMcpSection";
import { WorkEnvSection } from "./sections/WorkEnvSection";

interface SettingsNavItem {
  id: SettingsSectionId;
  label: string;
  icon: AppIconName;
}

interface SettingsNavGroup {
  title: string;
  items: readonly SettingsNavItem[];
}

const SETTINGS_GROUPS: readonly SettingsNavGroup[] = [
  {
    title: "偏好",
    items: [
      { id: "appearance", label: "外观与字体", icon: "Preference" },
      { id: "chat_prefs", label: "聊天与展示", icon: "Chat" },
      { id: "global_config", label: "通用与启动", icon: "ConfigBox" },
    ],
  },
  {
    title: "服务",
    items: [
      { id: "nodes", label: "服务器节点", icon: "Server" },
      { id: "providers", label: "提供商与模型", icon: "Model" },
      { id: "assistants", label: "角色卡", icon: "Assistant" },
      { id: "prompts", label: "提示注入", icon: "Preset" },
    ],
  },
  {
    title: "能力",
    items: [
      { id: "tools", label: "工具与 MCP", icon: "Plugin" },
      { id: "knowledge", label: "知识库", icon: "Knowledge" },
      { id: "skills", label: "技能", icon: "Skill" },
      { id: "memory", label: "记忆", icon: "Memory" },
      { id: "workenv", label: "工作环境", icon: "WorkEnv" },
      { id: "automation", label: "自动化", icon: "Automation" },
    ],
  },
  {
    title: "数据与媒体",
    items: [
      { id: "data_backup", label: "数据与备份", icon: "Database" },
      { id: "media", label: "媒体管理", icon: "Storage" },
    ],
  },
  {
    title: "调试",
    items: [
      { id: "netcapture", label: "网络抓包", icon: "Heartbeat" },
      { id: "logs", label: "运行日志与调试", icon: "Debug" },
    ],
  },
];

interface SettingsPageProps {
  onBack: () => void;
  onConnect: () => void;
  onEnablePreview: () => void;
}

/**
 * 全屏覆盖页：设置（桌面双栏工作台，左右独立滚动；已裁除安卓系统权限与重复资料卡）。
 */
export function SettingsPage({
  onBack,
  onConnect,
  onEnablePreview,
}: SettingsPageProps) {
  const section = useNavStore((s) => s.settingsSection);
  const setSection = useNavStore((s) => s.setSettingsSection);
  const detailScrollRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    detailScrollRef.current?.scrollTo({ top: 0 });
  }, [section]);

  return (
    <div className="flex min-w-0 flex-1 flex-col overflow-hidden">
      <PageHeader title="设置" onBack={onBack} />

      <div className="flex min-h-0 flex-1 overflow-hidden">
        {/* 左列独立滚动区：5 大桌面设置分组 */}
        <div className="flex w-[228px] shrink-0 flex-col gap-3 overflow-y-auto border-r border-[var(--mio-border)]/65 px-3.5 py-5">
          <nav aria-label="设置分类" className="flex flex-col gap-3.5 pb-4">
            {SETTINGS_GROUPS.map((group) => (
              <div key={group.title} className="flex flex-col gap-0.5">
                <div className="px-2.5 pb-1 text-[11px] font-semibold text-[var(--mio-text-muted)]/85">
                  {group.title}
                </div>
                {group.items.map((item) => {
                  const Icon = AppIcons[item.icon];
                  const active = section === item.id;
                  return (
                    <button
                      key={item.id}
                      type="button"
                      onClick={() => setSection(item.id)}
                      style={active ? { boxShadow: "var(--mio-highlight-top)" } : undefined}
                      className={`mio-tactile flex cursor-pointer items-center gap-2.5 rounded-[11px] px-2.5 py-1.5 text-left text-[12.5px] transition-colors ${
                        active
                          ? "bg-[var(--mio-accent-soft)]/75 font-medium text-[var(--mio-accent-soft-fg)]"
                          : "text-[var(--mio-text-muted)]"
                      }`}
                    >
                      <Icon className="h-[18px] w-[18px] shrink-0" />
                      <span className="truncate">{item.label}</span>
                    </button>
                  );
                })}
              </div>
            ))}
          </nav>
        </div>

        {/* 右列独立滚动区：当前设置分区内容（切换分类自动回顶） */}
        <div ref={detailScrollRef} className="min-w-0 flex-1 overflow-y-auto px-6 py-6">
          <div className="mx-auto w-full max-w-[var(--mio-page-column)]">
            {section === "appearance" && <AppearanceSection />}
            {section === "chat_prefs" && <ChatPreferencesSection />}
            {section === "global_config" && <GlobalConfigSection />}
            {section === "nodes" && (
              <NodesSection onConnect={onConnect} onEnablePreview={onEnablePreview} />
            )}
            {section === "providers" && <ProvidersSection />}
            {section === "assistants" && <AssistantsSection />}
            {section === "prompts" && <PromptsSection />}
            {section === "tools" && <ToolsMcpSection />}
            {section === "knowledge" && <KnowledgeSection />}
            {section === "skills" && <SkillsSection />}
            {section === "memory" && <MemorySection />}
            {section === "workenv" && <WorkEnvSection />}
            {section === "automation" && <AutomationSection />}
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
