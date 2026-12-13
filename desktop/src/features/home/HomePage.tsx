import { useEffect, useRef, useState } from "react";
import type { AssistantUsageSummary, ModelUsageSummary, UsageMetrics, UsageStats } from "@/api/configTypes";
import { SegmentedPill, type SegmentedOption } from "@/designsystem/components/SegmentedPill";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { PageColumnResizeHandles } from "@/shared/layout/PageColumnResizeHandles";
import { useChatStore } from "@/store/chatStore";
import { useNavStore } from "@/store/navStore";
import { useNodeStore } from "@/store/nodeStore";
import { usePageCacheStore } from "@/store/pageCacheStore";
import { useClientActivity } from "./clientActivity";
import { HomeBreakdownCard } from "./HomeBreakdownCard";
import {
  calcAvgTtftSec,
  calcCacheHitPercent,
  calcTokenComposition,
  calcTokensPerSec,
  formatCompactCount,
  formatDurationCompact,
} from "./homeMetrics";
import { HomeTrendChart, type HomeTrendMetric, type HomeTrendWindow } from "./HomeTrendChart";

type UsageRange = "today" | "7d" | "30d" | "all";

const RANGE_TABS: readonly SegmentedOption<UsageRange>[] = [
  { value: "today", label: "今日" },
  { value: "7d", label: "7 天" },
  { value: "30d", label: "30 天" },
  { value: "all", label: "累计" },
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

function formatFirstDate(ts?: number, fallbackDay?: string): string {
  if (ts && ts > 0) {
    const d = new Date(ts);
    return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}-${String(d.getDate()).padStart(2, "0")}`;
  }
  return fallbackDay || "—";
}

interface HomePageProps {
  visible?: boolean;
}

/**
 * 全屏覆盖页：主页（接入节点级 SWR 本地底稿 + SSE 停页自动刷新 + 首次冷加载骨架）。
 */
export function HomePage({ visible = true }: HomePageProps) {
  const [range, setRange] = useState<UsageRange>("today");
  const [trendMetric, setTrendMetric] = useState<HomeTrendMetric>("tokens");
  const [trendWindow, setTrendWindow] = useState<HomeTrendWindow>(7);

  const client = useNodeStore((s) => s.client);
  const activeNodeId = useNodeStore((s) => s.activeNodeId);
  const serverInfo = useNodeStore((s) => s.serverInfo);
  const nodeStatus = useNodeStore((s) => s.status);
  const openSettingsSection = useNavStore((s) => s.openSettingsSection);

  const cachedUsage = usePageCacheStore((s) => s.usageStats);
  const usageUpdatedAt = usePageCacheStore((s) => s.usageUpdatedAt);
  const usageLoading = usePageCacheStore((s) => s.usageLoading);
  const switchCacheNode = usePageCacheStore((s) => s.switchNode);
  const ensureUsageStats = usePageCacheStore((s) => s.ensureUsageStats);

  const isActiveConnection = nodeStatus === "connected" || nodeStatus === "connecting";
  const usage = isActiveConnection ? cachedUsage : null;

  const workspaces = useChatStore((s) => s.workspaces);
  const sessions = useChatStore((s) => s.sessions);
  const models = useChatStore((s) => s.models);

  const activity = useClientActivity();

  useEffect(() => {
    switchCacheNode(isActiveConnection ? activeNodeId : "");
  }, [activeNodeId, isActiveConnection, switchCacheNode]);

  // 进页加载 + 停留主页收到 SSE markUsageStale()（usageUpdatedAt 归零）时自动轻量重拉
  useEffect(() => {
    if (!visible || !client) return;
    const timer = window.setTimeout(() => {
      void ensureUsageStats(client, activeNodeId);
    }, usageUpdatedAt === 0 && usage !== null ? 240 : 0);
    return () => window.clearTimeout(timer);
  }, [visible, client, activeNodeId, usageUpdatedAt, ensureUsageStats]);

  const metrics = pickMetrics(usage, range);
  const scopedModels = pickModels(usage, range);
  const scopedAssistants = pickAssistants(usage, range);
  const totalTokens = metrics ? metrics.promptTokens + metrics.completionTokens : 0;
  const totalMessages = metrics ? metrics.userMessages + metrics.assistantMessages : 0;
  const avgTtftSec = calcAvgTtftSec(metrics);
  const tokensPerSec = calcTokensPerSec(metrics);
  const cacheHitPct = calcCacheHitPercent(metrics);
  const composition = calcTokenComposition(metrics);
  const nodeProfile = usage?.nodeProfile ?? null;
  const combinedActiveDays = Math.max(activity.totalActiveDays, nodeProfile?.activeDays ?? 0);
  const canOpenNodes = nodeStatus !== "connected";
  const showSkeleton = usageLoading && usage === null;

  const stageRef = useRef<HTMLDivElement>(null);
  const scrollRef = useRef<HTMLDivElement>(null);

  return (
    <div ref={stageRef} className="relative flex min-h-0 min-w-0 flex-1 overflow-hidden">
      <div
        ref={scrollRef}
        className="mio-scroll-reserved mio-scroll-top-fade mt-[var(--mio-top-bar-inset,54px)] min-h-0 flex-1 pl-7 pr-[22px] pb-8 pt-4"
      >
        <div className="mx-auto flex w-full max-w-[var(--mio-page-column)] flex-col gap-6">
        {/* 页内轻量顶条：右侧时间范围切换 */}
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="text-[13px] font-medium text-[var(--mio-text-muted)]">用量与节点总览</div>
          <SegmentedPill value={range} options={RANGE_TABS} onChange={setRange} size="sm" />
        </div>

        {/* 第一层：左侧节点状态卡 + 右侧无框大字指标、三色构成条与趋势控制胶囊 */}
        <div className="flex flex-col gap-5 lg:flex-row lg:items-center lg:gap-8">
          <div
            role={canOpenNodes ? "button" : undefined}
            tabIndex={canOpenNodes ? 0 : undefined}
            onClick={canOpenNodes ? () => openSettingsSection("nodes") : undefined}
            onKeyDown={
              canOpenNodes
                ? (e) => {
                    if (e.key === "Enter" || e.key === " ") {
                      e.preventDefault();
                      openSettingsSection("nodes");
                    }
                  }
                : undefined
            }
            className={`mio-slot-card flex shrink-0 items-center gap-4 rounded-[20px] px-5 py-4 lg:w-[276px] ${
              canOpenNodes ? "mio-pressable cursor-pointer" : ""
            }`}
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
              <div className="mio-ink-heading truncate text-[16px] font-semibold tracking-tight">
                {serverInfo?.name || "点击配置节点"}
              </div>
              <div className="mt-1 flex items-center gap-2 text-[11.5px] text-[var(--mio-text-muted)]">
                {canOpenNodes ? (
                  <span className="font-medium text-[var(--mio-accent)]">前往服务器节点 →</span>
                ) : (
                  <>
                    <span>连登 {activity.streakDays} 天</span>
                    <span>·</span>
                    <span>活跃 {combinedActiveDays} 天</span>
                  </>
                )}
              </div>
            </div>
          </div>

          <div className="flex min-w-0 flex-1 flex-col gap-3.5">
            {showSkeleton ? (
              <div className="grid grid-cols-2 gap-x-6 gap-y-4 sm:grid-cols-3 xl:grid-cols-5">
                {Array.from({ length: 5 }).map((_, i) => (
                  <div key={i} className="space-y-2">
                    <div className="h-3 w-16 animate-pulse rounded bg-[var(--mio-surface-container)]" />
                    <div className="h-7 w-24 animate-pulse rounded bg-[var(--mio-surface-container)]" />
                  </div>
                ))}
              </div>
            ) : (
              <>
                <div className="grid grid-cols-2 gap-x-6 gap-y-4 sm:grid-cols-3 xl:grid-cols-5">
                  <HeroMetric label="总消耗 Token" value={formatCompactCount(totalTokens)} />
                  <HeroMetric
                    label="请求次数"
                    value={formatCompactCount(metrics?.requestCount ?? 0)}
                    unit="次"
                  />
                  <HeroMetric
                    label={tokensPerSec !== null ? "平均生成速率" : "平均首字耗时"}
                    value={
                      tokensPerSec !== null
                        ? String(tokensPerSec)
                        : avgTtftSec !== null
                          ? String(avgTtftSec)
                          : "—"
                    }
                    unit={tokensPerSec !== null ? "t/s" : avgTtftSec !== null ? "s" : undefined}
                  />
                  <HeroMetric
                    label="对话消息"
                    value={formatCompactCount(totalMessages)}
                    unit="条"
                  />
                  <HeroMetric label="缓存命中" value={String(cacheHitPct)} unit="%" />
                </div>

                {/* 当前所选时间范围的 Token 三色构成条 + 细分明细 */}
                <div className="flex flex-col gap-1.5">
                  <div className="flex h-1.5 w-full overflow-hidden rounded-full bg-[var(--mio-surface-container)]">
                    {composition.hasAny && (
                      <>
                        {composition.cachedPct > 0 && (
                          <div
                            style={{ width: `${composition.cachedPct}%` }}
                            className="h-full bg-[var(--mio-success)]"
                            title="缓存命中"
                          />
                        )}
                        {composition.freshPromptPct > 0 && (
                          <div
                            style={{ width: `${composition.freshPromptPct}%` }}
                            className="h-full bg-[var(--mio-accent)]"
                            title="新鲜输入"
                          />
                        )}
                        {composition.completionPct > 0 && (
                          <div
                            style={{ width: `${composition.completionPct}%` }}
                            className="h-full bg-[var(--mio-accent-soft)]"
                            title="生成输出"
                          />
                        )}
                      </>
                    )}
                  </div>
                  <div className="flex flex-wrap items-center gap-x-4 gap-y-1 font-mono text-[11px] text-[var(--mio-text-muted)]">
                    <span>输入 {formatCompactCount(metrics?.promptTokens ?? 0)}</span>
                    <span>输出 {formatCompactCount(metrics?.completionTokens ?? 0)}</span>
                    <span>缓存 {formatCompactCount(metrics?.cachedTokens ?? 0)}</span>
                    {avgTtftSec !== null && tokensPerSec !== null && (
                      <span>首字 {avgTtftSec}s</span>
                    )}
                    <span>模型耗时 {formatDurationCompact(metrics?.modelTimeMs ?? 0)}</span>
                    {(metrics?.toolTimeMs ?? 0) > 0 && (
                      <span>工具耗时 {formatDurationCompact(metrics?.toolTimeMs ?? 0)}</span>
                    )}
                  </div>
                </div>
              </>
            )}

            {/* 趋势图维度与窗口控制胶囊 */}
            <div className="flex flex-wrap items-center gap-2">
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
            trendMetric={trendMetric}
            trendWindow={trendWindow}
            nodeId={activeNodeId}
          />
          <HomeBreakdownCard models={scopedModels} assistants={scopedAssistants} />
        </div>

        {/* 第三层：极简节点资产底条 */}
        <div className="mio-slot-card flex flex-wrap items-center justify-between gap-x-6 gap-y-2 rounded-[16px] px-5 py-3 text-[12px] text-[var(--mio-text-muted)]">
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
            {(nodeProfile?.currentSubagentSessions ?? 0) > 0 && (
              <span>
                子代理{" "}
                <strong className="font-mono text-[var(--mio-text)]">
                  {nodeProfile?.currentSubagentSessions ?? 0}
                </strong>
              </span>
            )}
            {(nodeProfile?.totalSessionsCreated ?? 0) > 0 && (
              <span>
                累计会话{" "}
                <strong className="font-mono text-[var(--mio-text)]">
                  {nodeProfile?.totalSessionsCreated ?? 0}
                </strong>
              </span>
            )}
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
            启用日期 {formatFirstDate(nodeProfile?.firstUsedAt, activity.firstDay)} · 累计启动{" "}
            {activity.launchCount} 次
          </div>
        </div>
      </div>
      </div>
      <PageColumnResizeHandles
        stageRef={stageRef}
        scrollElementRef={scrollRef}
        padClassName="px-7"
        horizontalPadPx={56}
      />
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
      <div className="mt-0.5 flex items-baseline gap-1 font-mono text-[26px] font-semibold leading-tight tracking-tight tabular-nums">
        <span className="mio-ink-metric">{value}</span>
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
      className={`mio-tactile h-8 cursor-pointer select-none rounded-full px-3.5 text-[12.5px] transition-colors ${
        active
          ? "mio-slot-pill font-medium text-[var(--mio-accent)]"
          : "mio-slot-inset text-[var(--mio-text-muted)]"
      }`}
    >
      {label}
    </button>
  );
}
