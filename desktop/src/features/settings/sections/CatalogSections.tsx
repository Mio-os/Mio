import { EntityCard } from "@/designsystem/components/EntityCard";
import { AppIcons, type AppIconName } from "@/designsystem/icons/AppIcons";
import { useChatStore } from "@/store/chatStore";

interface CatalogEntry {
  id: string;
  title: string;
  icon: AppIconName;
  badge?: string;
}

function EntryList({ title, entries }: { title: string; entries: CatalogEntry[] }) {
  return (
    <EntityCard padding="none" className="overflow-hidden">
      <div className="border-b border-[var(--mio-border)]/70 px-4 py-2.5 text-[12px] font-semibold text-[var(--mio-text-muted)]">
        {title}
      </div>
      <div className="divide-y divide-[var(--mio-border)]/60">
        {entries.map((entry) => {
          const Icon = AppIcons[entry.icon];
          return (
            <div
              key={entry.id}
              className="flex items-center justify-between gap-3 px-4 py-3 transition-colors hover:bg-[var(--mio-surface-hover)]/55"
            >
              <div className="flex min-w-0 items-center gap-3">
                <span className="inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-[10px] bg-[var(--mio-surface-container)] text-[var(--mio-accent)]">
                  <Icon className="h-4 w-4" />
                </span>
                <span className="truncate text-[13.5px] font-medium text-[var(--mio-text)]">
                  {entry.title}
                </span>
              </div>
              <div className="flex shrink-0 items-center gap-2 text-[12px] text-[var(--mio-text-muted)]">
                {entry.badge && <span>{entry.badge}</span>}
                <AppIcons.ChevronRight className="h-4 w-4 opacity-60" />
              </div>
            </div>
          );
        })}
      </div>
    </EntityCard>
  );
}

/**
 * 服务与挂载分区（对齐安卓 SettingsScreen Service 组：模型供应商、角色卡挂载、提示词注入）。
 */
export function ServicesSection() {
  const providers = useChatStore((s) => s.providers);
  const models = useChatStore((s) => s.models);
  const assistants = useChatStore((s) => s.assistants);

  return (
    <EntryList
      title="模型与角色挂载"
      entries={[
        { id: "providers", title: "供应商", icon: "Key", badge: `${providers.length}` },
        { id: "models", title: "默认模型", icon: "Model", badge: `${models.length}` },
        { id: "character-cards", title: "角色卡", icon: "Assistant", badge: `${assistants.length}` },
        { id: "prompt-injection", title: "提示词注入", icon: "Layers" },
      ]}
    />
  );
}

/**
 * 能力与环境分区（对齐安卓 SettingsScreen Feature 组：工具/MCP、知识库、技能、记忆、工作环境、自动化、权限围栏）。
 */
export function CapabilitiesSection() {
  return (
    <EntryList
      title="Agent 能力与扩展"
      entries={[
        { id: "tools-mcp", title: "工具与 MCP", icon: "Plugin" },
        { id: "knowledge", title: "知识库", icon: "Knowledge" },
        { id: "skills", title: "技能", icon: "Thinking" },
        { id: "memory", title: "记忆", icon: "Memory" },
        { id: "workenv", title: "工作环境", icon: "Terminal" },
        { id: "automation", title: "自动化", icon: "Automation" },
        { id: "permissions", title: "权限围栏", icon: "ShieldAuto" },
      ]}
    />
  );
}

/**
 * 数据与调试分区（对齐安卓 SettingsScreen Data + Debug 组）。
 */
export function DataDebugSection() {
  return (
    <div className="flex flex-col gap-4">
      <EntryList
        title="数据管理"
        entries={[
          { id: "usage", title: "用量统计", icon: "Usage" },
          { id: "backup", title: "备份与恢复", icon: "Database" },
          { id: "media", title: "媒体与缓存", icon: "Storage" },
        ]}
      />
      <EntryList
        title="调试与诊断"
        entries={[
          { id: "netcapture", title: "网络抓包", icon: "Heartbeat" },
          { id: "logs", title: "运行日志", icon: "Debug" },
        ]}
      />
    </div>
  );
}
