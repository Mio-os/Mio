import { useEffect, useState } from "react";
import { EntityCard } from "@/designsystem/components/EntityCard";
import { PageHeader } from "@/designsystem/components/PageHeader";
import { AppIcons, type AppIconName } from "@/designsystem/icons/AppIcons";
import { useNavStore, type SettingsSectionId } from "@/store/navStore";
import { useNodeStore } from "@/store/nodeStore";
import { AppearanceSection } from "./sections/AppearanceSection";
import { AssistantsSection } from "./sections/AssistantsSection";
import { AutomationSection } from "./sections/AutomationSection";
import { DataBackupSection } from "./sections/DataBackupSection";
import { LogsSection, NetcaptureSection } from "./sections/DebugSection";
import { GlobalConfigSection } from "./sections/GlobalConfigSection";
import { KnowledgeSection } from "./sections/KnowledgeSection";
import { MediaSection } from "./sections/MediaSection";
import { MemorySection } from "./sections/MemorySection";
import { NodesSection } from "./sections/NodesSection";
import { PermissionsSection } from "./sections/PermissionsSection";
import { PromptsSection } from "./sections/PromptsSection";
import { ProvidersSection } from "./sections/ProvidersSection";
import { SkillsSection } from "./sections/SkillsSection";
import { ToolsMcpSection } from "./sections/ToolsMcpSection";
import { UserProfileSection } from "./sections/UserProfileSection";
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
    title: "通用",
    items: [
      { id: "appearance", label: "外观与主题", icon: "Theme" },
      { id: "global_config", label: "全局配置", icon: "ConfigBox" },
    ],
  },
  {
    title: "服务与连接",
    items: [
      { id: "nodes", label: "服务器节点", icon: "Server" },
      { id: "providers", label: "提供商与模型", icon: "Key" },
      { id: "assistants", label: "角色卡", icon: "Assistant" },
      { id: "prompts", label: "提示注入", icon: "Layers" },
    ],
  },
  {
    title: "能力与扩展",
    items: [
      { id: "tools", label: "工具与 MCP", icon: "Plugin" },
      { id: "knowledge", label: "知识库", icon: "Knowledge" },
      { id: "skills", label: "技能", icon: "Thinking" },
      { id: "memory", label: "记忆", icon: "Memory" },
      { id: "workenv", label: "工作环境", icon: "Terminal" },
      { id: "automation", label: "自动化", icon: "Automation" },
      { id: "permissions", label: "权限围栏", icon: "ShieldAuto" },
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
    title: "调试与诊断",
    items: [
      { id: "netcapture", label: "网络抓包", icon: "Heartbeat" },
      { id: "logs", label: "运行日志与调试", icon: "Debug" },
    ],
  },
];

interface SettingsPageProps {
  sidebarOpen: boolean;
  onToggleSidebar: () => void;
  onConnect: () => void;
  onEnablePreview: () => void;
}

/**
 * 一级页：设置（桌面双栏全后台工作台，全部页面统一经 `nodeStore.client` 单总插座收发）。
 */
export function SettingsPage({
  sidebarOpen,
  onToggleSidebar,
  onConnect,
  onEnablePreview,
}: SettingsPageProps) {
  const section = useNavStore((s) => s.settingsSection);
  const setSection = useNavStore((s) => s.setSettingsSection);
  const client = useNodeStore((s) => s.client);
  const [profileName, setProfileName] = useState("Mio 用户");

  useEffect(() => {
    if (!client) return;
    client
      .getUserProfile()
      .then((p) => {
        if (p.name) setProfileName(p.name);
      })
      .catch(() => {});
  }, [client, section]);

  return (
    <div className="flex min-w-0 flex-1 flex-col overflow-hidden">
      <PageHeader title="设置" sidebarOpen={sidebarOpen} onToggleSidebar={onToggleSidebar} />

      <div className="min-h-0 flex-1 overflow-y-auto px-6 py-6">
        <div className="mx-auto grid w-full max-w-[1060px] grid-cols-1 gap-5 md:grid-cols-[224px_1fr]">
          {/* 左列：可点用户资料卡 + 5 大设置分组 */}
          <div className="flex flex-col gap-3">
            <EntityCard
              padding="sm"
              interactive
              active={section === "profile"}
              onClick={() => setSection("profile")}
              className="flex items-center gap-3"
            >
              <span
                style={{
                  boxShadow:
                    "inset 0 1px 0 rgba(255,255,255,0.32), 0 3px 10px -2px color-mix(in srgb, var(--mio-accent) 42%, transparent)",
                }}
                className="inline-flex h-9 w-9 shrink-0 items-center justify-center rounded-full bg-[var(--mio-accent)] text-[var(--mio-accent-fg)]"
              >
                <AppIcons.User className="h-4 w-4" />
              </span>
              <div className="min-w-0">
                <div className="truncate text-[13.5px] font-semibold text-[var(--mio-text)]">
                  {profileName}
                </div>
                <div className="truncate text-[11.5px] text-[var(--mio-text-muted)]">用户资料</div>
              </div>
            </EntityCard>

            <nav aria-label="设置分类" className="flex flex-col gap-3">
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
                            : "text-[var(--mio-text-muted)] hover:bg-[var(--mio-surface-hover)]/80 hover:text-[var(--mio-text)]"
                        }`}
                      >
                        <Icon className="h-3.5 w-3.5 shrink-0" />
                        <span className="truncate">{item.label}</span>
                      </button>
                    );
                  })}
                </div>
              ))}
            </nav>
          </div>

          {/* 右列：当前设置分区内容 */}
          <div className="min-w-0">
            {section === "profile" && <UserProfileSection />}
            {section === "appearance" && <AppearanceSection />}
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
            {section === "permissions" && <PermissionsSection />}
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
