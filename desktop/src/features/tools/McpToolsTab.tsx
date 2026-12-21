import type { ToolCatalogItem } from "@/api/configTypes";
import type { McpRuntimeSnapshot } from "@/api/runtimeTypes";
import { Button } from "@/designsystem";
import { ToolDescriptionList } from "./ToolDescriptionCard";

export const EMPTY_MCP_SNAPSHOT: McpRuntimeSnapshot = {
  connectionStates: {},
  serverStatuses: {},
  cachedToolCounts: {},
  cachedTools: [],
};

export function mcpStatusPillStyle(state: string): { label: string; cls: string } {
  const s = state.toLowerCase();
  if (s === "connected") {
    return { label: "已连通", cls: "bg-[var(--mio-accent-soft)]/70 text-[var(--mio-success)]" };
  }
  if (s === "checking") {
    return { label: "探测中", cls: "bg-[var(--mio-accent-soft)]/70 text-[var(--mio-accent)]" };
  }
  if (s === "failed") {
    return { label: "失败", cls: "bg-[var(--mio-danger-soft)] text-[var(--mio-danger)]" };
  }
  return { label: "未探测", cls: "bg-[var(--mio-surface-container)] text-[var(--mio-text-muted)]" };
}

export function filterMcpCachedTools(
  snap: McpRuntimeSnapshot,
  serverId: string,
): ToolCatalogItem[] {
  return snap.cachedTools.filter(
    (t) => t.source === serverId || t.group === serverId || t.source === `mcp:${serverId}`,
  );
}

interface McpToolsTabProps {
  tools: ToolCatalogItem[];
  isSaved: boolean;
  checking: boolean;
  onRediscover: () => void;
  onError?: (err: string | null) => void;
}

/** MCP 服务「工具」页签子面板（与本地工具、插件工具共用统一 `ToolDescriptionList`）。 */
export function McpToolsTab({
  tools,
  isSaved,
  checking,
  onRediscover,
  onError,
}: McpToolsTabProps) {
  return (
    <div className="flex flex-col gap-2.5">
      <div className="flex items-center justify-between">
        <span className="text-[length:var(--mio-text-xs)] text-[var(--mio-text-muted)]">
          已发现工具（{tools.length}）
        </span>
        {isSaved && (
          <Button disabled={checking} onClick={onRediscover} variant="secondary">
            {checking ? "拉取中…" : "重新探测拉取"}
          </Button>
        )}
      </div>
      <ToolDescriptionList
        items={tools.map((t) => ({
          name: t.name,
          defaultDescription: t.description,
        }))}
        onError={onError}
      />
    </div>
  );
}
