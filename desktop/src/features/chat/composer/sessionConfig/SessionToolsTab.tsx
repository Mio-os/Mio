import { useEffect, useMemo, useRef, useState } from "react";
import { useShallow } from "zustand/react/shallow";
import type { ToolCatalogItem } from "@/api/configTypes";
import {
  AppIcons,
  CardGroup,
  EmptyState,
  ListRow,
  TactileSwitch,
} from "@/designsystem";
import { groupLocalToolCatalog } from "@/shared";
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
  const chat = useChatStore(
    useShallow((s) => ({
      activeSessionId: s.activeSessionId,
      activeWorkspaceId: s.activeWorkspaceId,
      sessions: s.sessions,
      activeSubagents: s.activeSubagents,
      viewedSubagent: s.viewedSubagent,
      globalConfig: s.globalConfig,
      workspaceConfigs: s.workspaceConfigs,
      draftConfigByWorkspace: s.draftConfigByWorkspace,
      updateSessionConfig: s.updateSessionConfig,
    })),
  );
  const [catalog, setCatalog] = useState<ToolCatalogItem[]>([]);
  const [loading, setLoading] = useState(true);
  const activeClientRef = useRef(client);
  const mountedRef = useRef(true);

  useEffect(() => {
    activeClientRef.current = client;
  }, [client]);

  useEffect(
    () => () => {
      mountedRef.current = false;
    },
    [],
  );

  const effectiveCfg = resolveEffectiveSessionConfig(chat);
  const enabledGroups = effectiveCfg.localTools ?? [];
  const isNewChatScope = !chat.activeSessionId;
  const offlineExistingSession = !isNewChatScope && !client;

  useEffect(() => {
    if (!client) {
      setCatalog([]);
      setLoading(false);
      return;
    }
    let cancelled = false;
    setCatalog([]);
    setLoading(true);
    onStatus(null, null);
    client
      .listToolCatalog()
      .then((items) => {
        if (!cancelled) setCatalog(items);
      })
      .catch((e) => {
        if (!cancelled) {
          setCatalog([]);
          onStatus(null, e instanceof Error ? e.message : String(e));
        }
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [client]);

  const sections = useMemo(
    () => groupLocalToolCatalog(catalog, { includeAllCanonical: true }),
    [catalog],
  );

  const enabledGroupSet = useMemo(() => new Set(enabledGroups), [enabledGroups]);
  const enabledLocalCount = useMemo(() => {
    const counted = new Set<string>();
    for (const sec of sections) {
      for (const { meta } of sec.groups) {
        if (enabledGroupSet.has(meta.id)) {
          counted.add(meta.id);
        }
      }
    }
    return counted.size;
  }, [sections, enabledGroupSet]);

  async function handleToggle(groupId: string, enabled: boolean) {
    const startClient = client;
    if (!isNewChatScope && !startClient) {
      onStatus(null, "当前未连接到服务器节点，无法修改已有会话的工具配置");
      return;
    }
    const latestEnabled = resolveEffectiveSessionConfig(useChatStore.getState()).localTools ?? [];
    const next = enabled
      ? Array.from(new Set([...latestEnabled, groupId]))
      : latestEnabled.filter((id) => id !== groupId);
    onStatus(null, null);
    const saved = await chat.updateSessionConfig(startClient, { localTools: next });
    if (
      !mountedRef.current ||
      activeClientRef.current !== startClient ||
      useNodeStore.getState().client !== startClient
    ) {
      return;
    }
    if (!saved) {
      onStatus(null, useChatStore.getState().bannerError || "保存本地工具配置失败");
    }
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
            ? "新对话草稿：仅对本条待发会话生效，可一键设为当前工作区默认"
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
            const checked = enabledGroupSet.has(meta.id);
            const unavailable = offlineExistingSession || (tools.length === 0 && !checked);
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
    </div>
  );
}
