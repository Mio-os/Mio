import { useCallback, useEffect, useLayoutEffect, useMemo, useState } from "react";
import { hasNodeCapability } from "@/api/capabilities";
import type { ToolCatalogItem } from "@/api/configTypes";
import { AppIcons, SettingsSubTabs, StatusBanner, type SegmentedOption } from "@/designsystem";
import { DisconnectedCard, useClientScope } from "@/shared";
import { useNavStore } from "@/store/navStore";
import { useNodeStore } from "@/store/nodeStore";
import { useScopeRevision } from "@/store/pageCacheStore";
import { LocalToolsCatalogPanel } from "./LocalToolsCatalogPanel";
import { McpServersPanel } from "./McpServersPanel";
import { PluginsSection } from "./PluginsSection";

export type ToolsHubTab = "local" | "mcp" | "plugins";

const CREATE_LABEL_BY_TAB: Record<ToolsHubTab, string | null> = {
  local: null,
  mcp: "新建 MCP 服务",
  plugins: "安装插件",
};

interface ToolsHubSectionProps {
  createSignal: number;
  onCreateLabelChange?: (label: string | null) => void;
}

/**
 * 功能配置 · 工具集合（独立模块 `features/tools`，1:1 对齐安卓三源工具聚合页，全站零编辑弹窗）：
 * 顶部分段切换「本地工具 / MCP 服务 / 插件管理」；
 * 联网搜索按服务动态注册为本地工具（归属「本地工具 → 搜索 → 网络搜索」），不再单独割裂出顶部分页。
 */
export function ToolsHubSection({
  createSignal,
  onCreateLabelChange,
}: ToolsHubSectionProps) {
  const client = useNodeStore((s) => s.client);
  const scope = useClientScope(client);
  const serverInfo = useNodeStore((s) => s.serverInfo);
  const initialSubTab = useNavStore((s) => s.settingsSubTab);
  const setSettingsSection = useNavStore((s) => s.setSettingsSection);
  const [catalog, setCatalog] = useState<ToolCatalogItem[]>([]);
  const [error, setError] = useState<string | null>(null);
  const catalogRev = useScopeRevision("tool_catalog", "tools", "mcp", "mcp_runtime", "plugins", "web_search");

  const visibleTabs = useMemo(() => {
    const out: SegmentedOption<ToolsHubTab>[] = [
      { value: "local", label: "本地工具", icon: <AppIcons.Tool className="h-3.5 w-3.5" /> },
      { value: "mcp", label: "MCP 服务", icon: <AppIcons.Plugin className="h-3.5 w-3.5" /> },
    ];
    if (hasNodeCapability(serverInfo, "plugins")) {
      out.push({ value: "plugins", label: "插件管理", icon: <AppIcons.Layers className="h-3.5 w-3.5" /> });
    }
    return out;
  }, [serverInfo]);

  const resolveTab = useCallback(
    (raw: string | null): ToolsHubTab => {
      if (raw === "search") return "local";
      return visibleTabs.some((t) => t.value === raw) ? (raw as ToolsHubTab) : "local";
    },
    [visibleTabs],
  );

  const [tab, setTab] = useState<ToolsHubTab>(() => resolveTab(initialSubTab));

  useEffect(() => {
    if (initialSubTab) {
      setTab(resolveTab(initialSubTab));
    }
  }, [initialSubTab, resolveTab]);

  useEffect(() => {
    if (!visibleTabs.some((t) => t.value === tab)) {
      setTab("local");
    }
  }, [visibleTabs, tab]);

  useLayoutEffect(() => {
    onCreateLabelChange?.(CREATE_LABEL_BY_TAB[tab]);
  }, [tab, onCreateLabelChange]);

  const reloadCatalog = useCallback(async () => {
    const run = scope.beginChannel("catalog");
    if (!run) return;
    try {
      const next = await run.client.listToolCatalog();
      run.apply(() => {
        setCatalog(next);
        setError(null);
      });
    } catch (e) {
      run.apply(() => {
        setError(e instanceof Error ? e.message : String(e));
      });
    }
  }, [scope]);

  useEffect(() => {
    scope.invalidateChannel("catalog");
    setCatalog([]);
    setError(null);
  }, [client, scope]);

  useEffect(() => {
    if (!client) return;
    void reloadCatalog();
  }, [client, reloadCatalog, catalogRev]);

  if (!client) return <DisconnectedCard />;

  const deepLinkedWebSearch = initialSubTab === "search";

  return (
    <div className="flex flex-col gap-4">
      <SettingsSubTabs
        value={tab}
        options={visibleTabs}
        onChange={(next) => {
          setTab(next);
          setSettingsSection("tools", next);
        }}
      />
      <StatusBanner error={error} onDismiss={() => setError(null)} />

      {tab === "local" && (
        <LocalToolsCatalogPanel
          catalog={catalog}
          onCatalogChanged={() => void reloadCatalog()}
          initialGroupId={deepLinkedWebSearch ? "web_search_api" : undefined}
          initialWebSearchTab={deepLinkedWebSearch ? "services" : "tools"}
        />
      )}
      {tab === "mcp" && (
        <McpServersPanel createSignal={createSignal} onChanged={() => void reloadCatalog()} />
      )}
      {tab === "plugins" && <PluginsSection createSignal={createSignal} />}
    </div>
  );
}
