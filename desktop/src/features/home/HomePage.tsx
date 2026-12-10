import { useEffect, useState } from "react";
import type { UsageMetrics, UsageStats } from "@/api/configTypes";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { EntityCard } from "@/designsystem/components/EntityCard";
import { PageHeader } from "@/designsystem/components/PageHeader";
import { SegmentedPill, type SegmentedOption } from "@/designsystem/components/SegmentedPill";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";

type UsageRange = "today" | "7d" | "30d" | "all";

const RANGE_OPTIONS: readonly SegmentedOption<UsageRange>[] = [
  { value: "today", label: "今日" },
  { value: "7d", label: "7 天" },
  { value: "30d", label: "30 天" },
  { value: "all", label: "全部" },
];

function pickMetrics(stats: UsageStats | null, range: UsageRange): UsageMetrics | null {
  if (!stats) return null;
  switch (range) {
    case "today":
      return stats.today;
    case "7d":
      return stats.last7Days;
    case "30d":
      return stats.last30Days;
    case "all":
      return stats.total;
  }
}

interface HomePageProps {
  sidebarOpen: boolean;
  onToggleSidebar: () => void;
}

/**
 * 一级页：主页（用量与工作区总览，统一经总插座 `/api/v1/stats/usage` 拉取）。
 */
export function HomePage({ sidebarOpen, onToggleSidebar }: HomePageProps) {
  const [range, setRange] = useState<UsageRange>("7d");
  const [usage, setUsage] = useState<UsageStats | null>(null);
  const client = useNodeStore((s) => s.client);
  const workspaces = useChatStore((s) => s.workspaces);
  const sessions = useChatStore((s) => s.sessions);
  const models = useChatStore((s) => s.models);

  useEffect(() => {
    if (!client) {
      setUsage(null);
      return;
    }
    let cancelled = false;
    client
      .getUsageStats()
      .then((res) => {
        if (!cancelled) setUsage(res);
      })
      .catch(() => {
        if (!cancelled) setUsage(null);
      });
    return () => {
      cancelled = true;
    };
  }, [client]);

  const metrics = pickMetrics(usage, range);
  const totalTokens = metrics ? metrics.promptTokens + metrics.completionTokens : 0;
  const byModel = usage?.byModel ?? [];

  return (
    <div className="flex min-w-0 flex-1 flex-col overflow-hidden">
      <PageHeader
        title="主页"
        sidebarOpen={sidebarOpen}
        onToggleSidebar={onToggleSidebar}
        actions={
          <SegmentedPill value={range} options={RANGE_OPTIONS} onChange={setRange} size="sm" />
        }
      />

      <div className="min-h-0 flex-1 overflow-y-auto px-6 py-6">
        <div className="mx-auto flex w-full max-w-[var(--mio-page-column)] flex-col gap-5">
          <div className="grid grid-cols-1 gap-3.5 sm:grid-cols-3">
            <EntityCard>
              <div className="flex items-center justify-between text-[12px] text-[var(--mio-text-muted)]">
                <span>工作区 / 会话</span>
                <AppIcons.Workspace className="h-4 w-4 text-[var(--mio-accent)]" />
              </div>
              <div className="mt-2 text-[22px] font-semibold tracking-tight text-[var(--mio-text)]">
                {workspaces.length} / {sessions.length}
              </div>
            </EntityCard>

            <EntityCard>
              <div className="flex items-center justify-between text-[12px] text-[var(--mio-text-muted)]">
                <span>消耗 Token</span>
                <AppIcons.Usage className="h-4 w-4 text-[var(--mio-accent)]" />
              </div>
              <div className="mt-2 text-[22px] font-semibold tracking-tight text-[var(--mio-text)]">
                {totalTokens.toLocaleString()}
              </div>
            </EntityCard>

            <EntityCard>
              <div className="flex items-center justify-between text-[12px] text-[var(--mio-text-muted)]">
                <span>请求次数 / 模型数</span>
                <AppIcons.Model className="h-4 w-4 text-[var(--mio-accent)]" />
              </div>
              <div className="mt-2 text-[22px] font-semibold tracking-tight text-[var(--mio-text)]">
                {(metrics?.requestCount ?? 0).toLocaleString()} / {models.length}
              </div>
            </EntityCard>
          </div>

          <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
            <EntityCard className="flex min-h-[220px] flex-col gap-3">
              <div className="flex items-center justify-between">
                <span className="text-[13.5px] font-semibold text-[var(--mio-text)]">
                  Token 明细
                </span>
                <AppIcons.Usage className="h-4 w-4 text-[var(--mio-text-muted)]" />
              </div>
              {metrics && totalTokens > 0 ? (
                <div className="flex flex-col gap-2 text-[13px]">
                  <div className="flex justify-between">
                    <span className="text-[var(--mio-text-muted)]">输入（Prompt）</span>
                    <span className="font-mono">{metrics.promptTokens.toLocaleString()}</span>
                  </div>
                  <div className="flex justify-between">
                    <span className="text-[var(--mio-text-muted)]">输出（Completion）</span>
                    <span className="font-mono">{metrics.completionTokens.toLocaleString()}</span>
                  </div>
                  <div className="flex justify-between">
                    <span className="text-[var(--mio-text-muted)]">缓存命中（Cached）</span>
                    <span className="font-mono">{metrics.cachedTokens.toLocaleString()}</span>
                  </div>
                  <div className="flex justify-between">
                    <span className="text-[var(--mio-text-muted)]">对话消息数</span>
                    <span className="font-mono">
                      {(metrics.userMessages + metrics.assistantMessages).toLocaleString()}
                    </span>
                  </div>
                </div>
              ) : (
                <div className="flex flex-1 items-center justify-center">
                  <EmptyState />
                </div>
              )}
            </EntityCard>

            <EntityCard className="flex min-h-[220px] flex-col gap-3">
              <div className="flex items-center justify-between">
                <span className="text-[13.5px] font-semibold text-[var(--mio-text)]">
                  模型用量分布
                </span>
                <AppIcons.Layers className="h-4 w-4 text-[var(--mio-text-muted)]" />
              </div>
              {byModel.length > 0 ? (
                <div className="divide-y divide-[var(--mio-border)]/60 text-[12.5px]">
                  {byModel.map((m) => (
                    <div key={m.modelWireId} className="flex items-center justify-between gap-2 py-2">
                      <span className="truncate font-medium text-[var(--mio-text)]">
                        {m.displayName || m.modelWireId}
                      </span>
                      <span className="shrink-0 font-mono text-[var(--mio-text-muted)]">
                        {(m.promptTokens + m.completionTokens).toLocaleString()} tok · {m.requestCount} 次
                      </span>
                    </div>
                  ))}
                </div>
              ) : (
                <div className="flex flex-1 items-center justify-center">
                  <EmptyState />
                </div>
              )}
            </EntityCard>
          </div>
        </div>
      </div>
    </div>
  );
}
