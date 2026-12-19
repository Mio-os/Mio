import type { ToolCatalogItem } from "@/api/configTypes";
import type { McpRuntimeSnapshot } from "@/api/runtimeTypes";
import { Button, EmptyState } from "@/designsystem";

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
}

/** MCP 服务「工具」页签子面板。 */
export function McpToolsTab({ tools, isSaved, checking, onRediscover }: McpToolsTabProps) {
  return (
    <div className="flex flex-col gap-2.5">
      <div className="flex items-center justify-between">
        <span className="text-[12px] text-[var(--mio-text-muted)]">
          已发现工具（{tools.length}）
        </span>
        {isSaved && (
          <Button disabled={checking} onClick={onRediscover} variant="secondary">
            {checking ? "拉取中…" : "重新探测拉取"}
          </Button>
        )}
      </div>
      {tools.length === 0 ? (
        <EmptyState className="py-8" />
      ) : (
        tools.map((t) => (
          <div
            key={t.name}
            className="rounded-[12px] border border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/35 px-3.5 py-2.5"
          >
            <div className="font-mono text-[12.5px] font-semibold text-[var(--mio-text)]">
              {t.name}
            </div>
            {t.description && (
              <div className="mt-1 text-[12px] leading-relaxed text-[var(--mio-text-muted)]">
                {t.description}
              </div>
            )}
          </div>
        ))
      )}
    </div>
  );
}
