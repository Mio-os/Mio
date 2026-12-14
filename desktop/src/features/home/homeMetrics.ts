import type { DailyUsagePoint, UsageMetrics } from "@/api/configTypes";

/** 统一大数字紧凑格式化（全主页共用，消除三处精度不一致）。 */
export function formatCompactCount(n: number): string {
  if (!Number.isFinite(n) || n <= 0) return "0";
  if (n >= 1_000_000) return `${(n / 1_000_000).toFixed(2)}M`;
  if (n >= 10_000) return `${(n / 1_000).toFixed(1)}K`;
  return Math.round(n).toLocaleString();
}

/** 统一耗时格式化（支持 ms / s / min / h 四档，对齐安卓 `HomeAppInfoCard`）。 */
export function formatDurationCompact(ms: number): string {
  if (!Number.isFinite(ms) || ms <= 0) return "—";
  if (ms < 1_000) return `${Math.round(ms)} ms`;
  if (ms < 60_000) return `${(ms / 1_000).toFixed(1)} s`;
  if (ms < 3_600_000) return `${(ms / 60_000).toFixed(1)} min`;
  const hours = Math.floor(ms / 3_600_000);
  const mins = Math.round((ms % 3_600_000) / 60_000);
  return mins > 0 ? `${hours}h ${mins}m` : `${hours}h`;
}

/**
 * 缓存命中率（1:1 对齐 `core/model/UsageStats.kt:21-22`）：
 * `promptTokens` 已包含 `cachedTokens`，正确分母就是 `promptTokens`（严禁重复加 `cachedTokens`）。
 */
export function calcCacheHitPercent(metrics: UsageMetrics | null): number {
  if (!metrics || metrics.promptTokens <= 0 || metrics.cachedTokens <= 0) return 0;
  return Math.min(100, Math.max(0, Math.round((metrics.cachedTokens / metrics.promptTokens) * 100)));
}

/** 生成均速（tokens/s）：仅当有效输出与耗时均 > 0 时计算。 */
export function calcTokensPerSec(metrics: UsageMetrics | null): number | null {
  if (!metrics || metrics.modelTimeMs <= 0 || metrics.completionTokens <= 0) return null;
  return Number(((metrics.completionTokens * 1_000) / metrics.modelTimeMs).toFixed(1));
}

/** 平均首字耗时（秒）。 */
export function calcAvgTtftSec(metrics: UsageMetrics | null): number | null {
  if (!metrics || metrics.ttftCount <= 0) return null;
  return Number((metrics.ttftSumMs / metrics.ttftCount / 1_000).toFixed(2));
}

export interface TokenComposition {
  cachedPct: number;
  freshPromptPct: number;
  completionPct: number;
  hasAny: boolean;
}

/** Token 三色构成条比例（缓存命中 / 新鲜输入 / 生成输出）。 */
export function calcTokenComposition(metrics: UsageMetrics | null): TokenComposition {
  if (!metrics) return { cachedPct: 0, freshPromptPct: 0, completionPct: 0, hasAny: false };
  const total = metrics.promptTokens + metrics.completionTokens;
  if (total <= 0) return { cachedPct: 0, freshPromptPct: 0, completionPct: 0, hasAny: false };
  const cached = Math.min(metrics.cachedTokens, metrics.promptTokens);
  const freshPrompt = Math.max(0, metrics.promptTokens - cached);
  const cachedPct = (cached / total) * 100;
  const freshPromptPct = (freshPrompt / total) * 100;
  const completionPct = Math.max(0, 100 - cachedPct - freshPromptPct);
  return { cachedPct, freshPromptPct, completionPct, hasAny: true };
}

export interface TrendWindowSummary {
  promptTokens: number;
  completionTokens: number;
  cachedTokens: number;
  totalMessages: number;
  requests: number;
  dailyAverageTokens: number;
  dailyAverageMessages: number;
}

/** 聚合趋势图当前可见窗口（7天/30天）的真实指标，确保趋势图底脚与柱条时间口径严格一致。 */
export function calcTrendWindowSummary(visible: readonly DailyUsagePoint[]): TrendWindowSummary {
  let promptTokens = 0;
  let completionTokens = 0;
  let cachedTokens = 0;
  let totalMessages = 0;
  let requests = 0;
  for (const p of visible) {
    promptTokens += p.promptTokens;
    completionTokens += p.completionTokens;
    cachedTokens += p.cachedTokens;
    totalMessages += p.userMessages + p.assistantMessages;
    requests += p.requestCount;
  }
  const days = Math.max(visible.length, 1);
  return {
    promptTokens,
    completionTokens,
    cachedTokens,
    totalMessages,
    requests,
    dailyAverageTokens: Math.round((promptTokens + completionTokens) / days),
    dailyAverageMessages: Number((totalMessages / days).toFixed(1)),
  };
}

function formatLocalYmd(date: Date): string {
  const y = date.getFullYear();
  const m = String(date.getMonth() + 1).padStart(2, "0");
  const d = String(date.getDate()).padStart(2, "0");
  return `${y}-${m}-${d}`;
}

function parseYmd(day: string): Date | null {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(day);
  if (!match) return null;
  const year = Number(match[1]);
  const month = Number(match[2]);
  const dom = Number(match[3]);
  const date = new Date(year, month - 1, dom);
  if (date.getFullYear() !== year || date.getMonth() !== month - 1 || date.getDate() !== dom) {
    return null;
  }
  return date;
}

/**
 * 补齐连续 windowDays 自然日窗口：即使远端节点仅返回 1 天或稀疏日期，也向前补满 7/30 天并填 0；
 * 全 0 数据保持返回原切片，由图表按 hasAny === false 正常落入「暂无」空态。
 */
export function normalizeDailySeries(
  raw: readonly DailyUsagePoint[],
  windowDays: number,
  today: Date = new Date(),
): DailyUsagePoint[] {
  if (windowDays <= 0 || raw.length === 0) return [];
  const hasAny = raw.some(
    (p) => p.promptTokens + p.completionTokens > 0 || p.userMessages + p.assistantMessages > 0,
  );
  if (!hasAny) return [];

  const byDay = new Map<string, DailyUsagePoint>();
  let latest: Date | null = null;
  for (const pt of raw) {
    const parsed = parseYmd(pt.day);
    if (parsed && (!latest || parsed.getTime() > latest.getTime())) {
      latest = parsed;
    }
    const prev = byDay.get(pt.day);
    byDay.set(
      pt.day,
      prev
        ? {
            day: pt.day,
            promptTokens: prev.promptTokens + pt.promptTokens,
            completionTokens: prev.completionTokens + pt.completionTokens,
            cachedTokens: prev.cachedTokens + pt.cachedTokens,
            userMessages: prev.userMessages + pt.userMessages,
            assistantMessages: prev.assistantMessages + pt.assistantMessages,
            requestCount: prev.requestCount + pt.requestCount,
          }
        : pt,
    );
  }
  if (!latest) return raw.slice(-windowDays);

  const todayMidnight = new Date(today.getFullYear(), today.getMonth(), today.getDate());
  const windowStart = new Date(todayMidnight);
  windowStart.setDate(windowStart.getDate() - (windowDays - 1));
  const endDate =
    latest.getTime() >= windowStart.getTime()
      ? new Date(Math.max(todayMidnight.getTime(), latest.getTime()))
      : latest;

  const out: DailyUsagePoint[] = [];
  for (let offset = windowDays - 1; offset >= 0; offset--) {
    const d = new Date(endDate);
    d.setDate(d.getDate() - offset);
    const key = formatLocalYmd(d);
    out.push(
      byDay.get(key) ?? {
        day: key,
        promptTokens: 0,
        completionTokens: 0,
        cachedTokens: 0,
        userMessages: 0,
        assistantMessages: 0,
        requestCount: 0,
      },
    );
  }
  return out;
}
