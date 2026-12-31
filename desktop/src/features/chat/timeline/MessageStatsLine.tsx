import { AppIcons, Button, Surface, Z_CLASS } from "@/designsystem";
import { memo, useCallback, useEffect, useRef, useState } from "react";
import type { GenerationStats, TokenUsage } from "@/api/types";

export const STATS_HOVER_OPEN_DELAY_MS = 250;

interface MessageStatsLineProps {
  usage?: TokenUsage | null;
  stats?: GenerationStats | null;
  streaming?: boolean;
}

function formatCompactTokens(n: number): string {
  if (n >= 1_000_000) return `${(n / 1_000_000).toFixed(2)}M`;
  if (n >= 10_000) return `${(n / 1_000).toFixed(1)}K`;
  return n.toLocaleString();
}

function formatMs(ms: number): string {
  if (ms <= 0) return "—";
  if (ms < 1000) return `${Math.round(ms)}ms`;
  return `${(ms / 1000).toFixed(2)}s`;
}

/**
 * AI 气泡底部紧凑统计行（1:1 对齐安卓 `MessageStatsLine.kt`）：
 * - 左块：`{N}req · {tps}tok/s`，悬停 250ms 后弹出模型用时 / 工具用时 / 首字 TTFT / 输出速度拆解；
 * - 右块：`{total} tok · 缓存{pct}%`，悬停 250ms 后弹出缓存命中 / 未缓存输入 / 缓存读取 / 输出精数；
 * - 流式生成期随 `liveStats` 实时跳动，生成完自动切换落库真实值。
 */
export const MessageStatsLine = memo(function MessageStatsLine({
  usage,
  stats,
  streaming = false,
}: MessageStatsLineProps) {
  const rootRef = useRef<HTMLDivElement>(null);
  const [hovered, setHovered] = useState<"speed" | "tokens" | null>(null);
  const hoverTimerRef = useRef<number | null>(null);

  const clearHoverTimer = useCallback(() => {
    if (hoverTimerRef.current !== null) {
      window.clearTimeout(hoverTimerRef.current);
      hoverTimerRef.current = null;
    }
  }, []);

  const scheduleHoverOpen = useCallback(
    (target: "speed" | "tokens") => {
      clearHoverTimer();
      hoverTimerRef.current = window.setTimeout(() => {
        hoverTimerRef.current = null;
        setHovered(target);
      }, STATS_HOVER_OPEN_DELAY_MS);
    },
    [clearHoverTimer],
  );

  const cancelHover = useCallback(
    (target: "speed" | "tokens") => {
      clearHoverTimer();
      setHovered((cur) => (cur === target ? null : cur));
    },
    [clearHoverTimer],
  );

  const toggleTap = useCallback(
    (target: "speed" | "tokens") => {
      clearHoverTimer();
      setHovered((cur) => (cur === target ? null : target));
    },
    [clearHoverTimer],
  );

  useEffect(() => clearHoverTimer, [clearHoverTimer]);

  useEffect(() => {
    if (!hovered) return;
    const onOutside = (e: Event) => {
      if (rootRef.current?.contains(e.target as Node | null)) return;
      setHovered(null);
    };
    window.addEventListener("pointerdown", onOutside, true);
    return () => window.removeEventListener("pointerdown", onOutside, true);
  }, [hovered]);

  const prompt = usage?.promptTokens ?? 0;
  const cached = usage?.cachedTokens ?? 0;
  const completion = usage?.completionTokens ?? 0;
  const total = prompt + completion;
  const uncachedPrompt = Math.max(0, prompt - cached);
  const cachePct = prompt > 0 ? Math.round((cached / prompt) * 100) : 0;

  const reqCount = stats?.requestCount ?? 0;
  const modelMs = stats?.modelTimeMs ?? 0;
  const toolMs = stats?.toolTimeMs ?? 0;
  const ttftAvgMs =
    (stats?.ttftCount ?? 0) > 0 ? (stats?.ttftSumMs ?? 0) / (stats?.ttftCount ?? 1) : 0;

  // 纯输出解码速率：扣除首字等待与工具调用时间（对齐安卓 GenerationStats 算法）
  const decodeMs = modelMs > (stats?.ttftSumMs ?? 0) ? modelMs - (stats?.ttftSumMs ?? 0) : modelMs;
  const tps = completion > 0 && decodeMs > 0 ? (completion * 1000) / decodeMs : 0;

  const isInterrupted = Boolean(stats?.interrupted);
  const hasSpeed = reqCount > 0 || modelMs > 0 || tps > 0 || isInterrupted;
  const hasTokens = total > 0 || prompt > 0 || completion > 0;
  if (!hasSpeed && !hasTokens) return null;

  const speedParts: string[] = [];
  if (reqCount > 0) {
    speedParts.push(`${reqCount}req`);
  } else if (!isInterrupted) {
    speedParts.push("1req");
  }
  if (tps > 0) {
    speedParts.push(`${tps >= 100 ? Math.round(tps) : tps.toFixed(1)}tok/s`);
  }
  if (isInterrupted) {
    speedParts.push("已中断");
  }
  const speedLabel = speedParts.join(" · ");

  return (
    <div
      ref={rootRef}
      className="relative flex select-none flex-wrap items-center gap-x-3.5 gap-y-1 px-1 pt-0.5 font-mono text-mio-xs text-[var(--mio-text-muted)]/75"
    >
      {hasSpeed && (
        <div
          className="inline-flex items-center gap-1 sm:relative"
          onMouseEnter={() => scheduleHoverOpen("speed")}
          onMouseLeave={() => cancelHover("speed")}
        >
          <Button
            variant="ghost"
            size="xs"
            onClick={() => toggleTap("speed")}
            className="h-auto gap-1 border-0 px-0 py-0 text-left font-mono text-mio-xs font-normal text-inherit"
          >
            <AppIcons.ViewStats
              className={`h-3 w-3 shrink-0 ${streaming ? "text-[var(--mio-accent)]" : "opacity-80"}`}
            />
            <span>{speedLabel}</span>
          </Button>

          {hovered === "speed" && (
            <Surface
              slot="dialogSurface"
              opaque
              className={`mio-pop-in pointer-events-none absolute bottom-full left-0 ${Z_CLASS.drawer} mb-1.5 w-[210px] max-w-[calc(100vw-24px)] rounded-mio-md p-2.5 text-mio-xs text-[var(--mio-text)]`}
            >
              <div className="flex justify-between py-0.5">
                <span className="text-[var(--mio-text-muted)]">模型用时</span>
                <span>{formatMs(modelMs)}</span>
              </div>
              <div className="flex justify-between py-0.5">
                <span className="text-[var(--mio-text-muted)]">工具调用</span>
                <span>{formatMs(toolMs)}</span>
              </div>
              <div className="flex justify-between py-0.5">
                <span className="text-[var(--mio-text-muted)]">首字平均 (TTFT)</span>
                <span>{formatMs(ttftAvgMs)}</span>
              </div>
              <div className="flex justify-between py-0.5">
                <span className="text-[var(--mio-text-muted)]">输出速度</span>
                <span>{tps > 0 ? `${tps.toFixed(1)} tok/s` : "—"}</span>
              </div>
            </Surface>
          )}
        </div>
      )}

      {hasTokens && (
        <div
          className="inline-flex items-center gap-1 sm:relative"
          onMouseEnter={() => scheduleHoverOpen("tokens")}
          onMouseLeave={() => cancelHover("tokens")}
        >
          <Button
            variant="ghost"
            size="xs"
            onClick={() => toggleTap("tokens")}
            className="h-auto gap-1 border-0 px-0 py-0 text-left font-mono text-mio-xs font-normal text-inherit"
          >
            <AppIcons.Knowledge className="h-3 w-3 shrink-0 opacity-80" />
            <span>
              {formatCompactTokens(total)} tok
              {prompt > 0 ? ` · 缓存${cachePct}%` : ""}
            </span>
          </Button>

          {hovered === "tokens" && (
            <Surface
              slot="dialogSurface"
              opaque
              className={`mio-pop-in pointer-events-none absolute bottom-full right-0 ${Z_CLASS.drawer} mb-1.5 w-[210px] max-w-[calc(100vw-24px)] rounded-mio-md p-2.5 text-mio-xs text-[var(--mio-text)] sm:left-auto sm:right-0`}
            >
              <div className="flex justify-between py-0.5">
                <span className="text-[var(--mio-text-muted)]">缓存命中</span>
                <span>{cachePct}%</span>
              </div>
              <div className="flex justify-between py-0.5">
                <span className="text-[var(--mio-text-muted)]">未缓存输入</span>
                <span>{uncachedPrompt.toLocaleString()}</span>
              </div>
              <div className="flex justify-between py-0.5">
                <span className="text-[var(--mio-text-muted)]">缓存读取</span>
                <span>{cached.toLocaleString()}</span>
              </div>
              <div className="flex justify-between py-0.5">
                <span className="text-[var(--mio-text-muted)]">输出</span>
                <span>{completion.toLocaleString()}</span>
              </div>
            </Surface>
          )}
        </div>
      )}
    </div>
  );
});
