import { useEffect, useMemo, useState } from "react";
import type { AssistantUsageSummary, ModelUsageSummary, UsageMetrics, UsageStats } from "@/api/configTypes";
import { SegmentedPill, type SegmentedOption } from "@/designsystem/components/SegmentedPill";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";
import { usePageCacheStore } from "@/store/pageCacheStore";
import { recordAndReadClientActivity } from "./clientActivity";
import { HomeBreakdownCard } from "./HomeBreakdownCard";
import { HomeTrendChart, type HomeTrendMetric, type HomeTrendWindow } from "./HomeTrendChart";

type UsageRange = "today" | "7d" | "30d" | "all";

const RANGE_TABS: readonly SegmentedOption<UsageRange>[] = [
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

function pickModels(stats: UsageStats | null, range: UsageRange): ModelUsageSummary[] {
  if (!stats) return [];
  switch (range) {
    case "today":
      return stats.byModelToday ?? [];
    case "7d":
      return stats.byModel7d ?? [];
    case "30d":
      return stats.byModel30d ?? [];
    case "all":
      return stats.byModel ?? [];
  }
}

function pickAssistants(stats: UsageStats | null, range: UsageRange): AssistantUsageSummary[] {
  if (!stats) return [];
  switch (range) {
    case "today":
      return stats.byAssistantToday ?? [];
    case "7d":
      return stats.byAssistant7d ?? [];
    case "30d":
      return stats.byAssistant30d ?? [];
    case "all":
      return stats.byAssistant ?? [];
  }
}

function formatCompact(n: number): string {
  if (n >= 1_000_000) return `${(n / 1_000_000).toFixed(2)}M`;
  if (n >= 10_000) return `${(n / 1_000).toFixed(1)}K`;
  return n.toLocaleString();
}

function formatFirstDate(ts?: number): string {
  if (!ts) return "—";
  const d = new Date(ts);
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}-${String(d.getDate()).padStart(2, "0")}`;
}

interface HomePageProps {
  onBack: () => void;
  visible?: boolean;
}

/**
 * 全屏覆盖页：主页（接入节点级 SWR 本地底稿：0ms 首帧直出历史统计，后台静默刷新最新值）。
 */
export function HomePage({ visible = true }: HomePageProps) {
  const [range, setRange] = useState<UsageRange>("7d");
  const [trendMetric, setTrendMetric] = useState<HomeTrendMetric>("tokens");
  const [trendWindow, setTrendWindow] = useState<HomeTrendWindow>(7);

  const client = useNodeStore((s) => s.client);
  const activeNodeId = useNodeStore((s) => s.activeNodeId);
  const serverInfo = useNodeStore((s) => s.serverInfo);
  const nodeStatus = useNodeStore((s) => s.status);
  const usage = usePageCacheStore((s) => s.usageStats);
  const switchCacheNode = usePageCacheStore((s) => s.switchNode);
  const ensureUsageStats = usePageCacheStore((s) => s.ensureUsageStats);
  const workspaces = useChatStore((s) => s.workspaces);
  const sessions = useChatStore((s) => s.sessions);
  const models = useChatStore((s) => s.models);

  const activity = useMemo(() => recordAndReadClientActivity(), []);

  useEffect(() => {
    switchCacheNode(activeNodeId);
  }, [activeNodeId, switchCacheNode]);

  useEffect(() => {
    if (!visible || !client) return;
    void ensureUsageStats(client, activeNodeId);
  }, [visible, client, activeNodeId, ensureUsageStats]);

  const metrics = pickMetrics(usage, range);
  const scopedModels = pickModels(usage, range);
  const scopedAssistants = pickAssistants(usage, range);
  const totalTokens = metrics ? metrics.promptTokens + metrics.completionTokens : 0;
  const totalMessages = metrics ? metrics.userMessages + metrics.assistantMessages : 0;
  const avgTtftSec =
    metrics && metrics.ttftCount > 0 ? (metrics.ttftSumMs / metrics.ttftCount / 1000).toFixed(2) : null;
  const cacheBase = metrics ? metrics.promptTokens + metrics.cachedTokens : 0;
  const cacheHitPct = cacheBase > 0 && metrics ? Math.round((metrics.cachedTokens / cacheBase) * 100) : 0;
  const nodeProfile = usage?.nodeProfile ?? null;

  return (
    <div className="min-h-0 flex-1 overflow-y-auto px-7 pb-8 pt-6">
      <div className="mx-auto flex w-full max-w-[var(--mio-page-column)] flex-col gap-6">
        {/* 页内轻量顶条：右侧时间范围切换 */}
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="text-[13px] font-medium text-[var(--mio-text-muted)]">用量与节点总览</div>
          <SegmentedPill value={range} options={RANGE_TABS} onChange={setRange} size="sm" />
        </div>
          {/* 第一层：左侧主角节点活跃卡 + 右侧无框大字指标行与轻过滤胶囊（对齐灵感图层次） */}
          <div className="flex flex-col gap-5 lg:flex-row lg:items-center lg:gap-8">
            {/* 左侧紧凑圆角节点状态卡 */}
            <div
              style={{ boxShadow: "var(--mio-shadow-card)" }}
              className="flex shrink-0 items-center gap-4 rounded-[20px] border border-[var(--mio-border)]/70 bg-[var(--mio-surface)] px-5 py-4 lg:w-[272px]"
            >
              <div className="relative flex h-12 w-12 shrink-0 items-center justify-center rounded-full bg-[var(--mio-accent-soft)] text-[var(--mio-accent-soft-fg)]">
                <AppIcons.Server className="h-6 w-6" />
                <span
                  className={`absolute bottom-0 right-0 h-3 w-3 rounded-full border-2 border-[var(--mio-surface)] ${
                    nodeStatus === "connected"
                      ? "bg-[var(--mio-success)]"
                      : nodeStatus === "error"
                        ? "bg-[var(--mio-danger)]"
                        : "bg-[var(--mio-outline)]"
                  }`}
                />
              </div>

              <div className="min-w-0 flex-1">
                <div className="text-[11.5px] text-[var(--mio-text-muted)]">
                  {serverInfo ? `${serverInfo.platform} · ${serverInfo.runtimeMode}` : "未连接节点"}
                </div>
                <div className="truncate text-[16px] font-semibold tracking-tight text-[var(--mio-text)]">
                  {serverInfo?.name || "等待连接"}
                </div>
                <div className="mt-1 flex items-center gap-2 text-[11.5px] text-[var(--mio-text-muted)]">
                  <span>本机连登 {activity.streakDays} 天</span>
                  <span>·</span>
                  <span>活跃 {nodeProfile?.activeDays ?? activity.totalActiveDays} 天</span>
                </div>
              </div>
            </div>

            {/* 右侧无框清爽大数字指标行 + 下方轻量控制胶囊 */}
            <div className="flex min-w-0 flex-1 flex-col gap-4">
              <div className="grid grid-cols-2 gap-x-6 gap-y-4 sm:grid-cols-3 xl:grid-cols-5">
                <HeroMetric label="总消耗 Token" value={formatCompact(totalTokens)} />
                <HeroMetric label="请求次数" value={String(metrics?.requestCount ?? 0)} unit="次" />
                <HeroMetric
                  label="平均首字耗时"
                  value={avgTtftSec ?? "—"}
                  unit={avgTtftSec ? "s" : undefined}
                />
                <HeroMetric
                  label="对话消息"
                  value={formatCompact(totalMessages)}
                  unit="条"
                />
                <HeroMetric label="缓存命中" value={String(cacheHitPct)} unit="%" />
              </div>

              {/* 轻量胶囊控制条：切换下方趋势图的指标与周期 */}
              <div className="flex flex-wrap items-center gap-2">
                <span className="inline-flex h-8 w-8 items-center justify-center rounded-full bg-[var(--mio-surface)] text-[var(--mio-text-muted)] shadow-[var(--mio-shadow-card)]">
                  <AppIcons.ConfigBox className="h-4 w-4" />
                </span>

                <FilterPill
                  active={trendMetric === "tokens"}
                  onClick={() => setTrendMetric("tokens")}
                  label="Token 趋势"
                />
                <FilterPill
                  active={trendMetric === "messages"}
                  onClick={() => setTrendMetric("messages")}
                  label="消息数趋势"
                />

                <span className="mx-1 h-4 w-px bg-[var(--mio-border)]" />

                <FilterPill
                  active={trendWindow === 7}
                  onClick={() => setTrendWindow(7)}
                  label="近 7 天"
                />
                <FilterPill
                  active={trendWindow === 30}
                  onClick={() => setTrendWindow(30)}
                  label="近 30 天"
                />
              </div>
            </div>
          </div>

          {/* 第二层：左趋势图 + 右模型/角色卡双维分布 */}
          <div className="grid grid-cols-1 gap-4 lg:grid-cols-[1.35fr_1fr]">
            <HomeTrendChart
              dailySeries={usage?.dailySeries ?? []}
              metrics={metrics}
              trendMetric={trendMetric}
              trendWindow={trendWindow}
            />
            <HomeBreakdownCard models={scopedModels} assistants={scopedAssistants} />
          </div>

          {/* 第三层：极简节点资产底条（无杂乱小方块） */}
          <div className="flex flex-wrap items-center justify-between gap-x-6 gap-y-2 rounded-[16px] border border-[var(--mio-border)]/65 bg-[var(--mio-surface)]/75 px-5 py-3 text-[12px] text-[var(--mio-text-muted)]">
            <div className="flex flex-wrap items-center gap-x-5 gap-y-1">
              <span>
                工作区 <strong className="font-mono text-[var(--mio-text)]">{workspaces.length}</strong>
              </span>
              <span>
                主会话{" "}
                <strong className="font-mono text-[var(--mio-text)]">
                  {nodeProfile?.currentMainSessions ?? sessions.length}
                </strong>
              </span>
              <span>
                提供商{" "}
                <strong className="font-mono text-[var(--mio-text)]">
                  {nodeProfile?.providerCount ?? 0}
                </strong>
              </span>
              <span>
                模型{" "}
                <strong className="font-mono text-[var(--mio-text)]">
                  {nodeProfile?.modelCount ?? models.length}
                </strong>
              </span>
              <span>
                角色卡{" "}
                <strong className="font-mono text-[var(--mio-text)]">
                  {nodeProfile?.assistantCount ?? 0}
                </strong>
              </span>
            </div>
            <div className="font-mono text-[11.5px]">
              启用日期 {formatFirstDate(nodeProfile?.firstUsedAt)} · 累计启动 {activity.launchCount} 次
            </div>
          </div>
      </div>
    </div>
  );
}

function HeroMetric({
  label,
  value,
  unit,
}: {
  label: string;
  value: string;
  unit?: string;
}) {
  return (
    <div className="min-w-0">
      <div className="truncate text-[11.5px] text-[var(--mio-text-muted)]">{label}</div>
      <div className="mt-0.5 flex items-baseline gap-1 font-mono text-[26px] font-semibold leading-tight tracking-tight text-[var(--mio-text)] tabular-nums">
        <span>{value}</span>
        {unit && (
          <span className="font-sans text-[13px] font-normal text-[var(--mio-text-muted)]">
            {unit}
          </span>
        )}
      </div>
    </div>
  );
}

function FilterPill({
  active,
  label,
  onClick,
}: {
  active: boolean;
  label: string;
  onClick: () => void;
}) {
  return (
    <button
      type="button"
      onClick={onClick}
      style={active ? { boxShadow: "var(--mio-shadow-card)" } : undefined}
      className={`mio-tactile h-8 cursor-pointer select-none rounded-full px-3.5 text-[12.5px] transition-colors ${
        active
          ? "bg-[var(--mio-surface)] font-medium text-[var(--mio-accent)]"
          : "bg-[var(--mio-surface-container)]/75 text-[var(--mio-text-muted)]"
      }`}
    >
      {label}
    </button>
  );
}
