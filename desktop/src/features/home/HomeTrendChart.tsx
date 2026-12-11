import { useMemo, useState } from "react";
import type { DailyUsagePoint, UsageMetrics } from "@/api/configTypes";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { AppIcons } from "@/designsystem/icons/AppIcons";

export type HomeTrendMetric = "tokens" | "messages";
export type HomeTrendWindow = 7 | 30;

interface HomeTrendChartProps {
  dailySeries: DailyUsagePoint[];
  metrics: UsageMetrics | null;
  trendMetric: HomeTrendMetric;
  trendWindow: HomeTrendWindow;
}

function formatCompact(n: number): string {
  if (n >= 1_000_000) return `${(n / 1_000_000).toFixed(1)}M`;
  if (n >= 10_000) return `${(n / 1_000).toFixed(1)}K`;
  return n.toLocaleString();
}

function shortDayLabel(day: string): string {
  const parts = day.split("-");
  if (parts.length === 3) return `${parts[1]}/${parts[2]}`;
  return day;
}

function formatDurationMs(ms: number): string {
  if (!ms || ms <= 0) return "—";
  if (ms < 1000) return `${Math.round(ms)} ms`;
  if (ms < 60_000) return `${(ms / 1000).toFixed(1)} s`;
  return `${(ms / 60_000).toFixed(1)} min`;
}

/**
 * 首页每日用量趋势图（纯 SVG 零重型依赖，支持 Token / 消息数与 7 天 / 30 天切换）。
 */
export function HomeTrendChart({
  dailySeries,
  metrics,
  trendMetric,
  trendWindow,
}: HomeTrendChartProps) {
  const visible = useMemo(() => dailySeries.slice(-trendWindow), [dailySeries, trendWindow]);
  const [selectedIdx, setSelectedIdx] = useState<number | null>(null);

  const values = useMemo(
    () =>
      visible.map((p) =>
        trendMetric === "tokens"
          ? p.promptTokens + p.completionTokens
          : p.userMessages + p.assistantMessages,
      ),
    [visible, trendMetric],
  );

  const maxVal = useMemo(() => Math.max(...values, 0), [values]);
  const hasAny = maxVal > 0;

  // 默认高亮最近一天有数据的日期，点击任意柱条可锁定细看
  const defaultIdx = useMemo(() => {
    for (let i = visible.length - 1; i >= 0; i--) {
      if (values[i] > 0) return i;
    }
    return visible.length > 0 ? visible.length - 1 : null;
  }, [visible.length, values]);

  const activeIdx =
    selectedIdx !== null && selectedIdx < visible.length ? selectedIdx : defaultIdx;
  const activePoint = activeIdx !== null ? visible[activeIdx] : null;
  const activeVal = activeIdx !== null ? values[activeIdx] : 0;

  const chartW = 560;
  const chartH = 166;
  const padTop = 14;
  const padBottom = 24;
  const plotH = chartH - padTop - padBottom;
  const count = Math.max(visible.length, 1);
  const slotW = chartW / count;
  const barW = Math.max(6, Math.min(26, slotW * 0.56));

  return (
    <div
      style={{ boxShadow: "var(--mio-shadow-card)" }}
      className="flex flex-col justify-between gap-4 rounded-[20px] border border-[var(--mio-border)]/70 bg-[var(--mio-surface)] p-5"
    >
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex items-center gap-2">
          <AppIcons.Usage className="h-[18px] w-[18px] text-[var(--mio-accent)]" />
          <span className="text-[14px] font-semibold text-[var(--mio-text)]">
            {trendMetric === "tokens" ? "每日 Token 趋势" : "每日消息数趋势"}
          </span>
        </div>

        {activePoint && (
          <div className="flex items-center gap-2 rounded-full bg-[var(--mio-surface-container)] px-3 py-1 font-mono text-[11.5px] text-[var(--mio-text-muted)]">
            <span>{shortDayLabel(activePoint.day)}</span>
            <span className="font-semibold text-[var(--mio-accent)]">
              {formatCompact(activeVal)} {trendMetric === "tokens" ? "tok" : "条"}
            </span>
            {activePoint.requestCount > 0 && <span>· {activePoint.requestCount} 次请求</span>}
          </div>
        )}
      </div>

      {visible.length === 0 ? (
        <div className="flex min-h-[166px] items-center justify-center">
          <EmptyState />
        </div>
      ) : (
        <div className="w-full">
          <svg
            viewBox={`0 0 ${chartW} ${chartH}`}
            className="h-[172px] w-full select-none overflow-visible"
            role="img"
            aria-label="每日用量趋势柱状图"
          >
            {/* 柔和背景水平参考线 */}
            {[0, 0.5, 1].map((ratio) => {
              const y = padTop + plotH * (1 - ratio);
              return (
                <line
                  key={ratio}
                  x1={0}
                  y1={y}
                  x2={chartW}
                  y2={y}
                  stroke="var(--mio-border)"
                  strokeOpacity={ratio === 0 ? 0.85 : 0.45}
                  strokeDasharray={ratio === 0 ? undefined : "3 4"}
                  strokeWidth={1}
                />
              );
            })}

            {visible.map((point, idx) => {
              const val = values[idx];
              const cx = idx * slotW + slotW / 2;
              const x = cx - barW / 2;
              const h = hasAny && val > 0 ? Math.max(5, (val / maxVal) * plotH) : 3;
              const y = padTop + plotH - h;
              const isSelected = idx === activeIdx;

              const promptRatio =
                trendMetric === "tokens" && val > 0 ? point.promptTokens / val : 1;
              const promptH = h * promptRatio;
              const compH = Math.max(0, h - promptH);

              const showTick =
                trendWindow === 7 ||
                idx === 0 ||
                idx === visible.length - 1 ||
                idx % 5 === 0;

              return (
                <g
                  key={point.day}
                  onClick={() => setSelectedIdx(idx)}
                  className="cursor-pointer"
                >
                  {/* 扩大点击热区 */}
                  <rect x={idx * slotW} y={0} width={slotW} height={chartH} fill="transparent" />

                  {val > 0 ? (
                    <>
                      {/* 总柱体（输出部分走柔色，输入部分走主题主色，统一圆角胶囊感） */}
                      <rect
                        x={x}
                        y={y}
                        width={barW}
                        height={h}
                        rx={Math.min(6, barW / 2)}
                        fill={isSelected ? "var(--mio-accent)" : "var(--mio-accent-soft)"}
                        opacity={isSelected ? 1 : 0.92}
                      />
                      {trendMetric === "tokens" && compH > 2 && isSelected && (
                        <rect
                          x={x}
                          y={y}
                          width={barW}
                          height={compH}
                          rx={Math.min(6, barW / 2)}
                          fill="var(--mio-accent-soft)"
                          opacity={0.75}
                        />
                      )}
                    </>
                  ) : (
                    <rect
                      x={x}
                      y={padTop + plotH - 3}
                      width={barW}
                      height={3}
                      rx={1.5}
                      fill="var(--mio-border)"
                      opacity={0.55}
                    />
                  )}

                  {showTick && (
                    <text
                      x={cx}
                      y={chartH - 5}
                      textAnchor="middle"
                      fontSize="10"
                      fill={isSelected ? "var(--mio-text)" : "var(--mio-text-muted)"}
                      fontWeight={isSelected ? 600 : 400}
                    >
                      {shortDayLabel(point.day)}
                    </text>
                  )}
                </g>
              );
            })}
          </svg>
        </div>
      )}

      {/* 底部精简明细脚条 */}
      <div className="grid grid-cols-2 gap-3 border-t border-[var(--mio-border)]/65 pt-3 text-[12px] sm:grid-cols-4">
        <div>
          <div className="text-[var(--mio-text-muted)]">输入 Prompt</div>
          <div className="mt-0.5 font-mono text-[13px] font-medium text-[var(--mio-text)]">
            {formatCompact(metrics?.promptTokens ?? 0)}
          </div>
        </div>
        <div>
          <div className="text-[var(--mio-text-muted)]">输出 Completion</div>
          <div className="mt-0.5 font-mono text-[13px] font-medium text-[var(--mio-text)]">
            {formatCompact(metrics?.completionTokens ?? 0)}
          </div>
        </div>
        <div>
          <div className="text-[var(--mio-text-muted)]">缓存命中</div>
          <div className="mt-0.5 font-mono text-[13px] font-medium text-[var(--mio-text)]">
            {formatCompact(metrics?.cachedTokens ?? 0)}
          </div>
        </div>
        <div>
          <div className="text-[var(--mio-text-muted)]">模型总耗时</div>
          <div className="mt-0.5 font-mono text-[13px] font-medium text-[var(--mio-text)]">
            {formatDurationMs(metrics?.modelTimeMs ?? 0)}
          </div>
        </div>
      </div>
    </div>
  );
}
