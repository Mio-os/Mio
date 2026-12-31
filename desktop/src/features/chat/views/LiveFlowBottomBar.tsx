import {
  AppIcons,
  Button,
  EmptyState,
  IconButton,
  Surface,
  surfaceSlotClass,
} from "@/designsystem";
import { useMemo } from "react";
import type { FlowSignal } from "@/api/flowTypes";
import {
  buildFlowEdgeKey,
  type ContextBusChannel,
  type ContextBusSlice,
} from "@/store/flowTapStore";
import {
  fmtBytes,
  fmtClock,
  fmtDuration,
  PHASE_LABELS,
  phaseBadgeClass,
} from "./flowPatchbayLayout";

interface LiveFlowBottomBarProps {
  collapsed: boolean;
  onToggleCollapsed: () => void;
  contextBreakdown: Partial<Record<ContextBusChannel, ContextBusSlice>>;
  recentFlows: FlowSignal[];
  selectedEdgeKey: string | null;
  onSelectSignalFiber: (sig: FlowSignal) => void;
}

const CHANNEL_META: readonly {
  key: ContextBusChannel;
  label: string;
  color: string;
}[] = [
  { key: "preset", label: "预设", color: "var(--mio-accent)" },
  { key: "history", label: "历史", color: "var(--mio-flow-active)" },
  { key: "memory", label: "记忆", color: "var(--mio-flow-thinking)" },
  { key: "skills", label: "技能", color: "var(--mio-success)" },
  { key: "knowledge", label: "知识库", color: "var(--mio-flow-subagent)" },
  { key: "tools", label: "工具表", color: "var(--mio-flow-wait)" },
  { key: "tool_result", label: "工具回灌", color: "var(--mio-accent-soft-fg)" },
];

/**
 * 底部紧凑实时遥测条（支持一键折叠）：
 * - 左栏：中央上下文总线输入构成真实字节占比条（预设 / 历史 / 记忆 / 技能 / 知识库 / 工具）；
 * - 右栏：最近实时事件脉搏滚动流（点击任意事件直接高亮画布对应光纤并滑出详情抽屉）。
 */
export function LiveFlowBottomBar({
  collapsed,
  onToggleCollapsed,
  contextBreakdown,
  recentFlows,
  selectedEdgeKey,
  onSelectSignalFiber,
}: LiveFlowBottomBarProps) {
  const { slices, totalBytes } = useMemo(() => {
    const items = CHANNEL_META.map((meta) => ({
      ...meta,
      slice: contextBreakdown[meta.key],
      bytes: contextBreakdown[meta.key]?.bytes ?? 0,
      count: contextBreakdown[meta.key]?.count ?? 0,
    })).filter((it) => it.bytes > 0 || it.count > 0);
    const total = items.reduce((acc, it) => acc + it.bytes, 0);
    return { slices: items, totalBytes: total };
  }, [contextBreakdown]);

  const latestEvents = useMemo(() => recentFlows.slice(0, 12), [recentFlows]);

  return (
    <Surface slot="bottomBar" className="shrink-0 overflow-hidden rounded-mio-lg">
      {/* 极简条头：折叠/展开开关 + 总览摘要 */}
      <div className="flex h-mio-control-sm items-center justify-between gap-2 border-b-mio-hairline border-[var(--mio-border)]/55 px-3">
        <div className="flex min-w-0 items-center gap-2 text-mio-xs">
          <span className="font-semibold text-[var(--mio-text)]">实时遥测条</span>
          <span className="text-[var(--mio-text-muted)]">·</span>
          <span className="truncate font-mono text-mio-xs text-[var(--mio-text-muted)]">
            {totalBytes > 0
              ? `上下文汇流 ${fmtBytes(totalBytes)}`
              : "上下文待命"}
            {latestEvents.length > 0 ? ` · 近期 ${recentFlows.length} 帧` : ""}
          </span>
        </div>

        <IconButton
          label={collapsed ? "展开底部遥测条" : "折叠底部遥测条"}
          size="sm"
          onClick={onToggleCollapsed}
        >
          <AppIcons.ChevronDown
            className={`h-3.5 w-3.5 transition-transform duration-mio-fast ${
              collapsed ? "rotate-180" : ""
            }`}
          />
        </IconButton>
      </div>

      {!collapsed && (
        <div className="grid grid-cols-1 divide-y-mio-hairline divide-[var(--mio-border)]/55 lg:grid-cols-[1fr_1.35fr] lg:divide-x-mio-hairline lg:divide-y-0">
          {/* 左半区：上下文总线构成占比条 */}
          <div className="flex flex-col justify-between gap-2 px-3.5 py-2.5">
            <div className="flex items-center justify-between text-mio-xs">
              <span className="font-medium text-[var(--mio-text)]">上下文总线输入构成</span>
              <span className="font-mono text-[var(--mio-text-muted)]">
                {totalBytes > 0 ? fmtBytes(totalBytes) : "暂无组装数据"}
              </span>
            </div>

            <div className="flex h-2.5 w-full overflow-hidden rounded-mio-pill bg-[var(--mio-surface-container)]">
              {totalBytes > 0 ? (
                slices.map((it) => {
                  const pct = Math.max(2.5, (it.bytes / totalBytes) * 100);
                  return (
                    <div
                      key={it.key}
                      title={`${it.label}: ${fmtBytes(it.bytes) ?? "0 B"} (${Math.round((it.bytes / totalBytes) * 100)}%)`}
                      style={{ width: `${pct}%`, backgroundColor: it.color }}
                      className="h-full transition-all duration-mio-slow"
                    />
                  );
                })
              ) : (
                <div className="h-full w-full bg-[var(--mio-border)]/35" />
              )}
            </div>

            <div className="flex flex-wrap items-center gap-x-3 gap-y-1 text-mio-2xs">
              {slices.length > 0 ? (
                slices.map((it) => {
                  const pct = totalBytes > 0 ? Math.round((it.bytes / totalBytes) * 100) : 0;
                  return (
                    <span key={it.key} className="inline-flex items-center gap-1.5 text-[var(--mio-text-muted)]">
                      <span
                        className="h-2 w-2 shrink-0 rounded-mio-pill"
                        style={{ backgroundColor: it.color }}
                      />
                      <span className="text-[var(--mio-text)]">{it.label}</span>
                      <span className="font-mono">
                        {fmtBytes(it.bytes) ?? `${it.count}条`}
                        {totalBytes > 0 ? ` (${pct}%)` : ""}
                      </span>
                    </span>
                  );
                })
              ) : (
                <span className="text-[var(--mio-text-muted)]">
                  发送消息后实时显示预设、历史、记忆、技能与工具表的真实字节占比
                </span>
              )}
            </div>
          </div>

          {/* 右半区：最近实时事件滚动流（点击联动高亮画布光纤） */}
          <div className="flex min-w-0 flex-col gap-1.5 px-3.5 py-2">
            <div className="flex items-center justify-between text-mio-xs">
              <span className="font-medium text-[var(--mio-text)]">实时事件脉搏</span>
              <span className="text-mio-2xs text-[var(--mio-text-muted)]">
                点击事件定位对应光纤
              </span>
            </div>

            <div className="mio-scroll-hidden flex max-h-[84px] flex-col gap-1 overflow-y-auto pr-0.5">
              {latestEvents.length === 0 ? (
                <EmptyState className="min-h-0 py-3 text-mio-xs" />
              ) : (
                latestEvents.map((sig, idx) => {
                  const edgeKey = buildFlowEdgeKey(sig);
                  const isSelected = selectedEdgeKey === edgeKey;
                  const bytesStr = fmtBytes(sig.bytes);
                  return (
                    <Button
                      key={`${sig.flowId}-${sig.seq}-${idx}`}
                      variant="ghost"
                      pressFeedback="pressable"
                      onClick={() => onSelectSignalFiber(sig)}
                      className={`flex h-auto w-full justify-between gap-2 rounded-mio-sm px-2 py-1 text-left text-mio-xs ${surfaceSlotClass("controlInset")} ${
                        isSelected
                          ? "font-semibold text-[var(--mio-accent)]"
                          : "font-normal text-[var(--mio-text)]"
                      }`}
                    >
                      <span className="flex min-w-0 items-center gap-1.5">
                        <span
                          className={`shrink-0 rounded-mio-pill px-1.5 py-0.5 text-mio-2xs font-semibold ${phaseBadgeClass(sig.phase)}`}
                        >
                          {PHASE_LABELS[sig.phase] ?? sig.phase}
                        </span>
                        <span className="shrink-0 font-mono text-mio-2xs text-[var(--mio-text-muted)]">
                          {sig.fromPort || sig.from}→{sig.toPort || sig.to}
                        </span>
                        <span className="truncate text-[var(--mio-text)]">
                          {sig.label || "脉冲"}
                        </span>
                      </span>
                      <span className="shrink-0 font-mono text-mio-2xs text-[var(--mio-text-muted)]">
                        {[
                          bytesStr,
                          sig.durationMs != null && sig.durationMs > 0 ? fmtDuration(sig.durationMs) : null,
                          fmtClock(sig.ts),
                        ]
                          .filter(Boolean)
                          .join(" · ")}
                      </span>
                    </Button>
                  );
                })
              )}
            </div>
          </div>
        </div>
      )}
    </Surface>
  );
}
