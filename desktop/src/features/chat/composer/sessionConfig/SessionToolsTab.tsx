import { useEffect, useMemo, useState } from "react";
import type { McpServer, ToolCatalogItem } from "@/api/configTypes";
import { CardGroup } from "@/designsystem/components/CardGroup";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { ListRow } from "@/designsystem/components/ListRow";
import { TactileSwitch } from "@/designsystem/components/TactileSwitch";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { groupLocalToolCatalog, isCanonicalLocalToolGroup } from "@/shared/tools/localToolMeta";
import { resolveEffectiveSessionConfig, useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";

interface SessionToolsTabProps {
  onStatus: (notice: string | null, error?: string | null) => void;
}

/**
 * 会话配置盒 → 本地工具开关页（1:1 对齐安卓 `ToolsDetailPage` + `ToolToggleSections`）：
 * 勾选 = 常驻进入本会话上下文；未勾选 = 仍可通过 `search_tools` 按需揭示。
 */
export function SessionToolsTab({ onStatus }: SessionToolsTabProps) {
  const client = useNodeStore((s) => s.client);
  const chat = useChatStore();
  const [catalog, setCatalog] = useState<ToolCatalogItem[]>([]);
  const [mcpServers, setMcpServers] = useState<McpServer[]>([]);
  const [loading, setLoading] = useState(true);

  const effectiveCfg = resolveEffectiveSessionConfig(chat);
  const enabledGroups = effectiveCfg.localTools ?? [];
  const enabledLocalCount = enabledGroups.filter(isCanonicalLocalToolGroup).length;
  const isNewChatScope = !chat.activeSessionId;

  useEffect(() => {
    if (!client) return;
    let cancelled = false;
    setLoading(true);
    Promise.all([client.listToolCatalog(), client.listMcpServers()])
      .then(([items, servers]) => {
        if (!cancelled) {
          setCatalog(items);
          setMcpServers(servers.filter((s) => s.enabled));
        }
      })
      .catch((e) => !cancelled && onStatus(null, e instanceof Error ? e.message : String(e)))
      .finally(() => !cancelled && setLoading(false));
    return () => {
      cancelled = true;
    };
  }, [client]);

  const sections = useMemo(
    () => groupLocalToolCatalog(catalog, { includeAllCanonical: true }),
    [catalog],
  );

  async function handleToggle(groupId: string, enabled: boolean) {
    const next = enabled
      ? Array.from(new Set([...enabledGroups, groupId]))
      : enabledGroups.filter((id) => id !== groupId);
    onStatus(null, null);
    await chat.updateSessionConfig(client, { localTools: next });
  }

  if (loading) {
    return (
      <div className="flex items-center justify-center py-10 text-[12.5px] text-[var(--mio-text-muted)]">
        <AppIcons.Loading className="mr-2 h-4 w-4 animate-spin" />
        正在加载本地工具目录…
      </div>
    );
  }

  if (sections.length === 0) {
    return <EmptyState className="py-10" />;
  }

  return (
    <div className="flex flex-col gap-4">
      <div className="flex items-center justify-between px-1.5 text-[12px] text-[var(--mio-text-muted)]">
        <span>
          {isNewChatScope
            ? "新对话：勾选将作为全局默认常驻工具组"
            : "勾选的工具组常驻进入本会话上下文；未勾选可按需发现"}
        </span>
        <span className="shrink-0 font-medium text-[var(--mio-accent)]">
          已启用 {enabledLocalCount} 组
        </span>
      </div>

      {sections.map((sec) => (
        <CardGroup key={sec.id} title={sec.title} variant="inset" padding="list" divided>
          {sec.groups.map(({ meta, tools }) => {
            const Icon = AppIcons[meta.icon];
            const checked = enabledGroups.includes(meta.id);
            const unavailable = tools.length === 0 && !checked;
            return (
              <ListRow
                key={meta.id}
                appearance="grouped"
                leading={
                  <span className="flex h-8 w-8 items-center justify-center rounded-full bg-[var(--mio-accent-soft)]/70 text-[var(--mio-accent)]">
                    <Icon className="h-[17px] w-[17px]" />
                  </span>
                }
                title={meta.name}
                badge={
                  <span className="rounded-full bg-[var(--mio-surface-container)] px-1.5 py-0.5 text-[10px] text-[var(--mio-text-muted)]">
                    {tools.length > 0 ? `${tools.length} 项` : "未就绪"}
                  </span>
                }
                subtitle={meta.subtitle}
                trailing={
                  <TactileSwitch
                    checked={checked}
                    disabled={unavailable}
                    onChange={(v) => void handleToggle(meta.id, v)}
                    label={meta.name}
                  />
                }
              />
            );
          })}
        </CardGroup>
      ))}

      {mcpServers.length > 0 && (
        <CardGroup title="MCP 服务挂载" variant="inset" padding="list" divided>
          {mcpServers.map((srv) => {
            const checked = enabledGroups.includes(srv.id);
            return (
              <ListRow
                key={srv.id}
                appearance="grouped"
                leading={
                  <span className="flex h-8 w-8 items-center justify-center rounded-full bg-[var(--mio-accent-soft)]/70 text-[var(--mio-accent)]">
                    <AppIcons.Plugin className="h-[17px] w-[17px]" />
                  </span>
                }
                title={srv.name}
                subtitle={<span className="font-mono">{srv.transport} · {srv.url || srv.command}</span>}
                trailing={
                  <TactileSwitch
                    checked={checked}
                    onChange={(v) => void handleToggle(srv.id, v)}
                    label={srv.name}
                  />
                }
              />
            );
          })}
        </CardGroup>
      )}
    </div>
  );
}
