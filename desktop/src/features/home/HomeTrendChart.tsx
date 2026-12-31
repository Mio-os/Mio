import { AppIcons, EmptyState, Surface, useActiveStylePack } from "@/designsystem";
import { useEffect, useMemo, useState } from "react";
import type { DailyUsagePoint } from "@/api/configTypes";
import { calcTrendWindowSummary, formatCompactCount, normalizeDailySeries } from "./homeMetrics";

export type HomeTrendMetric = "tokens" | "messages";
export type HomeTrendWindow = 7 | 30;

interface HomeTrendChartProps {
  dailySeries: DailyUsagePoint[];
  trendMetric: HomeTrendMetric;
  trendWindow: HomeTrendWindow;
  nodeId: string;
}

function shortDayLabel(day: string): string {
  const parts = day.split("-");
  if (parts.length === 3) return `${parts[1]}/${parts[2]}`;
  return day;
}

/**
 * 首页每日用量趋势图（纯 SVG，支持 Token / 消息数与近 7 天 / 近 30 天切换）：
 * - 全 0 数据正确进入空态「暂无」；
 * - 切窗口、切指标或切节点自动重置选中柱，杜绝错位残留；
 * - 底部 4 格明细严格聚合当前可见窗口，与柱状图时间作用域 100% 同口径；
 * - 附日均虚线与峰值刻度标注。
 */
export function HomeTrendChart({
  dailySeries,
  trendMetric,
  trendWindow,
  nodeId,
}: HomeTrendChartProps) {
  const visible = useMemo(
    () => normalizeDailySeries(dailySeries, trendWindow),
    [dailySeries, trendWindow],
  );
  const [selectedIdx, setSelectedIdx] = useState<number | null>(null);

  const firstDay = visible[0]?.day ?? "";
  useEffect(() => {
    setSelectedIdx(null);
  }, [trendWindow, trendMetric, nodeId, visible.length, firstDay]);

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
  const windowSummary = useMemo(() => calcTrendWindowSummary(visible), [visible]);
  const avgVal =
    trendMetric === "tokens"
      ? windowSummary.dailyAverageTokens
      : windowSummary.dailyAverageMessages;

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

  const activePack = useActiveStylePack();
  const chartW = Math.max(560, visible.length * 24);
  const chartH = 176;
  const padTop = 18;
  const padBottom = 28;
  const plotH = chartH - padTop - padBottom;
  const count = Math.max(visible.length, 1);
  const slotW = chartW / count;
  const barW = Math.max(8, Math.min(26, slotW * 0.56));
  const barRx = Math.min(6, activePack.tokens.radii.xs, barW / 2);
  const zeroBarRx = Math.min(1.5, activePack.tokens.radii.xs);
  const avgY = hasAny && avgVal > 0 ? padTop + plotH * (1 - Math.min(1, avgVal / maxVal)) : null;

  return (
    <Surface slot="card" className="flex flex-col justify-between gap-4 rounded-mio-xl p-4 sm:p-5">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex items-center gap-2">
          <AppIcons.Usage className="h-mio-icon-md w-mio-icon-md text-[var(--mio-accent)]" />
          <span className="text-mio-md font-semibold text-[var(--mio-text)]">
            {trendMetric === "tokens" ? "每日 Token 趋势" : "每日消息数趋势"}
          </span>
          {hasAny && (
            <span className="font-mono text-mio-xs text-[var(--mio-text-muted)]">
              日均 {formatCompactCount(avgVal)} {trendMetric === "tokens" ? "tok" : "条"}
            </span>
          )}
        </div>

        {hasAny && activePoint && (
          <div className="flex items-center gap-2 rounded-mio-pill bg-[var(--mio-surface-container)] px-3 py-1 font-mono text-mio-xs text-[var(--mio-text-muted)]">
            <span>{shortDayLabel(activePoint.day)}</span>
            <span className="font-semibold text-[var(--mio-accent)]">
              {formatCompactCount(activeVal)} {trendMetric === "tokens" ? "tok" : "条"}
            </span>
            {activePoint.requestCount > 0 && <span>· {activePoint.requestCount} 次请求</span>}
          </div>
        )}
      </div>

      {!hasAny || visible.length === 0 ? (
        <div className="flex min-h-[166px] items-center justify-center">
          <EmptyState />
        </div>
      ) : (
        <div className="mio-scroll-hidden w-full overflow-x-auto">
          <svg
            viewBox={`0 0 ${chartW} ${chartH}`}
            style={{ minWidth: trendWindow > 7 ? `${Math.max(480, visible.length * 22)}px` : "320px" }}
            className="h-[176px] w-full select-none overflow-visible"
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

            {/* Y 轴峰值刻度 */}
            <text
              x={chartW}
              y={padTop - 5}
              textAnchor="end"
              fontSize="10"
              fill="var(--mio-text-muted)"
            >
              峰值 {formatCompactCount(maxVal)}
            </text>

            {/* 日均虚线 */}
            {avgY !== null && (
              <line
                x1={0}
                y1={avgY}
                x2={chartW}
                y2={avgY}
                stroke="var(--mio-accent)"
                strokeOpacity={0.45}
                strokeDasharray="4 4"
                strokeWidth={1}
              />
            )}

            {visible.map((point, idx) => {
              const val = values[idx];
              const cx = idx * slotW + slotW / 2;
              const x = cx - barW / 2;
              const h = val > 0 ? Math.max(5, (val / maxVal) * plotH) : 3;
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
                  <rect x={idx * slotW} y={0} width={slotW} height={chartH} fill="transparent" />

                  {val > 0 ? (
                    <>
                      <rect
                        x={x}
                        y={y}
                        width={barW}
                        height={h}
                        rx={barRx}
                        fill={isSelected ? "var(--mio-accent)" : "var(--mio-accent-soft)"}
                        opacity={isSelected ? 1 : 0.92}
                      />
                      {trendMetric === "tokens" && compH > 2 && isSelected && (
                        <rect
                          x={x}
                          y={y}
                          width={barW}
                          height={compH}
                          rx={barRx}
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
                      rx={zeroBarRx}
                      fill="var(--mio-border)"
                      opacity={0.55}
                    />
                  )}

                  {showTick && (
                    <text
                      x={cx}
                      y={chartH - 7}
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

      {/* 底部窗口明细脚条：严格同口径聚合当前近 7/30 天窗口 */}
      <div className="grid grid-cols-2 gap-3 border-t-mio-hairline border-[var(--mio-border)]/65 pt-3 text-mio-sm sm:grid-cols-4">
        <div>
          <div className="text-[var(--mio-text-muted)]">近 {trendWindow} 天输入</div>
          <div className="mt-0.5 font-mono text-mio-base font-medium text-[var(--mio-text)]">
            {formatCompactCount(windowSummary.promptTokens)}
          </div>
        </div>
        <div>
          <div className="text-[var(--mio-text-muted)]">近 {trendWindow} 天输出</div>
          <div className="mt-0.5 font-mono text-mio-base font-medium text-[var(--mio-text)]">
            {formatCompactCount(windowSummary.completionTokens)}
          </div>
        </div>
        <div>
          <div className="text-[var(--mio-text-muted)]">近 {trendWindow} 天缓存</div>
          <div className="mt-0.5 font-mono text-mio-base font-medium text-[var(--mio-text)]">
            {formatCompactCount(windowSummary.cachedTokens)}
          </div>
        </div>
        <div>
          <div className="text-[var(--mio-text-muted)]">近 {trendWindow} 天请求</div>
          <div className="mt-0.5 font-mono text-mio-base font-medium text-[var(--mio-text)]">
            {formatCompactCount(windowSummary.requests)} 次
          </div>
        </div>
      </div>
    </Surface>
  );
}
