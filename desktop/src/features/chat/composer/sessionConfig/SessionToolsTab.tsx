import { useEffect, useMemo, useState } from "react";
import type { McpServer, ToolCatalogItem } from "@/api/configTypes";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { EntityCard } from "@/designsystem/components/EntityCard";
import { TactileSwitch } from "@/designsystem/components/TactileSwitch";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { groupLocalToolCatalog } from "@/features/tools/localToolMeta";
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

  const sections = useMemo(() => groupLocalToolCatalog(catalog), [catalog]);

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
    <div className="flex flex-col gap-3.5">
      <div className="flex items-center justify-between px-1 text-[12px] text-[var(--mio-text-muted)]">
        <span>勾选的工具组常驻进入本会话上下文；未勾选可按需发现</span>
        <span className="shrink-0 font-medium text-[var(--mio-text)]">
          已启用 {enabledGroups.length} 组
        </span>
      </div>

      {sections.map((sec) => (
        <EntityCard key={sec.id} className="flex flex-col gap-2">
          <div className="text-[12.5px] font-semibold text-[var(--mio-accent)]">{sec.title}</div>
          <div className="divide-y divide-[var(--mio-border)]/60">
            {sec.groups.map(({ meta, tools }) => {
              const Icon = AppIcons[meta.icon];
              const checked = enabledGroups.includes(meta.id);
              return (
                <div
                  key={meta.id}
                  className="flex items-center justify-between gap-3 py-2.5 first:pt-1 last:pb-0.5"
                >
                  <div className="flex min-w-0 items-center gap-3">
                    <span className="flex h-8 w-8 shrink-0 items-center justify-center rounded-full bg-[var(--mio-accent-soft)]/70 text-[var(--mio-accent)]">
                      <Icon className="h-[17px] w-[17px]" />
                    </span>
                    <div className="min-w-0">
                      <div className="flex items-center gap-2">
                        <span className="truncate text-[13px] font-medium text-[var(--mio-text)]">
                          {meta.name}
                        </span>
                        <span className="rounded-full bg-[var(--mio-surface-container)] px-1.5 py-0.5 text-[10px] text-[var(--mio-text-muted)]">
                          {tools.length} 项
                        </span>
                      </div>
                      <div className="truncate text-[11.5px] text-[var(--mio-text-muted)]">
                        {meta.subtitle}
                      </div>
                    </div>
                  </div>
                  <TactileSwitch
                    checked={checked}
                    onChange={(v) => void handleToggle(meta.id, v)}
                    label={meta.name}
                  />
                </div>
              );
            })}
          </div>
        </EntityCard>
      ))}
      {mcpServers.length > 0 && (
        <EntityCard className="flex flex-col gap-2">
          <div className="text-[12.5px] font-semibold text-[var(--mio-accent)]">MCP 服务挂载</div>
          <div className="divide-y divide-[var(--mio-border)]/60">
            {mcpServers.map((srv) => {
              const checked = enabledGroups.includes(srv.id);
              return (
                <div
                  key={srv.id}
                  className="flex items-center justify-between gap-3 py-2.5 first:pt-1 last:pb-0.5"
                >
                  <div className="flex min-w-0 items-center gap-3">
                    <span className="flex h-8 w-8 shrink-0 items-center justify-center rounded-full bg-[var(--mio-accent-soft)]/70 text-[var(--mio-accent)]">
                      <AppIcons.Plugin className="h-[17px] w-[17px]" />
                    </span>
                    <div className="min-w-0">
                      <div className="truncate text-[13px] font-medium text-[var(--mio-text)]">
                        {srv.name}
                      </div>
                      <div className="truncate font-mono text-[11px] text-[var(--mio-text-muted)]">
                        {srv.transport} · {srv.url || srv.command}
                      </div>
                    </div>
                  </div>
                  <TactileSwitch
                    checked={checked}
                    onChange={(v) => void handleToggle(srv.id, v)}
                    label={srv.name}
                  />
                </div>
              );
            })}
          </div>
        </EntityCard>
      )}
    </div>
  );
}
