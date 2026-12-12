import { useEffect, useState } from "react";
import type { FlowStreamScope } from "@/api/flowTypes";
import type { ModelInfo, SessionPermission } from "@/api/types";
import { Button } from "@/designsystem/components/Button";
import { IconButton } from "@/designsystem/components/IconButton";
import { SegmentedPill } from "@/designsystem/components/SegmentedPill";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import type { FlowMetrics } from "@/store/flowTapStore";
import { fmtDuration } from "./flowPatchbayLayout";

interface LiveFlowHudProps {
  connected: boolean;
  connecting: boolean;
  error: string | null;
  scope: FlowStreamScope;
  onScopeChange: (scope: FlowStreamScope) => void;
  metrics: FlowMetrics;
  activeModel: ModelInfo | null;
  permissionMode: SessionPermission;
  refreshing: boolean;
  drawerOpen: boolean;
  hasSelection: boolean;
  onRefresh: () => void;
  onClearTrails: () => void;
  onToggleDrawer: () => void;
}

function HudStat({
  label,
  value,
  highlight = false,
}: {
  label: string;
  value: string;
  highlight?: boolean;
}) {
  return (
    <div className="flex items-baseline gap-1.5 px-2">
      <span className="text-[10.5px] font-medium text-[var(--mio-text-muted)]">{label}</span>
      <span
        className={`font-mono text-[12px] font-semibold tabular-nums ${
          highlight ? "text-[var(--mio-flow-active)]" : "text-[var(--mio-text)]"
        }`}
      >
        {value}
      </span>
    </div>
  );
}

/**
 * 实况页顶部极简 HUD 栏：
 * 展示活体连接状态、实时关键指标（在飞 / 光纤束 / 工具 / 速度 / 耗时）、视角切换、一键清尾迹与详情抽屉开关。
 */
export function LiveFlowHud({
  connected,
  connecting,
  error,
  scope,
  onScopeChange,
  metrics,
  activeModel,
  permissionMode,
  refreshing,
  drawerOpen,
  hasSelection,
  onRefresh,
  onClearTrails,
  onToggleDrawer,
}: LiveFlowHudProps) {
  const [liveNow, setLiveNow] = useState(() => Date.now());

  // 仅当有流正在飞行时以 120ms 刷新本轮实时耗时，静止时零定时器消耗
  useEffect(() => {
    if (!metrics.runStartedAt || metrics.activeCount === 0) return;
    setLiveNow(Date.now());
    const id = window.setInterval(() => setLiveNow(Date.now()), 120);
    return () => window.clearInterval(id);
  }, [metrics.runStartedAt, metrics.activeCount]);

  const elapsedMs =
    metrics.runStartedAt && metrics.activeCount > 0
      ? Math.max(0, liveNow - metrics.runStartedAt)
      : metrics.lastRunElapsedMs;

  const statusToneClass = error
    ? "bg-[var(--mio-danger-soft)] text-[var(--mio-danger)]"
    : metrics.activeCount > 0
      ? "bg-[color-mix(in_srgb,var(--mio-flow-active)_16%,transparent)] text-[var(--mio-flow-active)]"
      : connected
        ? "bg-[var(--mio-success)]/14 text-[var(--mio-success)]"
        : "bg-[var(--mio-surface-container)] text-[var(--mio-text-muted)]";

  const dotClass = error
    ? "bg-[var(--mio-danger)]"
    : metrics.activeCount > 0
      ? "animate-pulse bg-[var(--mio-flow-active)]"
      : connected
        ? "bg-[var(--mio-success)]"
        : "animate-pulse bg-[var(--mio-text-muted)]";

  return (
    <div className="mio-slot-card flex flex-wrap items-center justify-between gap-2.5 rounded-[14px] px-3.5 py-2">
      {/* 左侧：状态徽章 + 核心指标串 */}
      <div className="flex flex-wrap items-center gap-2">
        <span
          className={`inline-flex items-center gap-1.5 rounded-full px-2.5 py-1 text-[11.5px] font-medium ${statusToneClass}`}
        >
          <span className={`h-2 w-2 rounded-full ${dotClass}`} />
          {error
            ? "探针重连中"
            : connecting
              ? "接入探针…"
              : metrics.activeCount > 0
                ? `活体流动 · ${metrics.activeCount} 在飞`
                : "活体探针在线"}
        </span>

        <div className="mio-slot-inset hidden items-center divide-x divide-[var(--mio-border)]/70 rounded-full py-0.5 md:flex">
          <HudStat label="在飞" value={String(metrics.activeCount)} highlight={metrics.activeCount > 0} />
          <HudStat label="光纤" value={String(metrics.edgeCount)} />
          <HudStat label="工具" value={String(metrics.toolCallCount)} />
          <HudStat
            label="速度"
            value={metrics.streamTokPerSec !== null ? `${metrics.streamTokPerSec} tok/s` : "—"}
            highlight={metrics.streamTokPerSec !== null}
          />
          <HudStat label="耗时" value={fmtDuration(elapsedMs)} />
        </div>
      </div>

      {/* 右侧：视角切换 + 模型/权限胶囊 + 清尾迹 + 刷新 + 详情抽屉开关 */}
      <div className="flex flex-wrap items-center gap-2">
        {activeModel && (
          <span className="mio-slot-pill hidden max-w-[180px] truncate rounded-full px-2.5 py-0.5 font-mono text-[11px] text-[var(--mio-text-muted)] xl:inline-block">
            {activeModel.name}
          </span>
        )}
        <span className="mio-slot-pill hidden rounded-full px-2 py-0.5 text-[10.5px] text-[var(--mio-text-muted)] 2xl:inline-block">
          {permissionMode === "FULL"
            ? "完全授权"
            : permissionMode === "PLAN"
              ? "只读计划"
              : "受控审批"}
        </span>

        <SegmentedPill<FlowStreamScope>
          size="sm"
          value={scope}
          onChange={onScopeChange}
          options={[
            { value: "session", label: "当前会话" },
            { value: "global", label: "全节点" },
          ]}
        />

        <Button
          variant="ghost"
          size="sm"
          onClick={onClearTrails}
          disabled={metrics.edgeCount === 0}
          title="清除画布上累积的历史光纤尾迹（保留当前正在飞行的实时流）"
        >
          <AppIcons.Delete className="h-3.5 w-3.5" />
          清尾迹
        </Button>

        <IconButton
          label="拉取最新活体快照"
          size="sm"
          onClick={onRefresh}
          disabled={refreshing}
        >
          <AppIcons.Refresh className={`h-3.5 w-3.5 ${refreshing ? "animate-spin" : ""}`} />
        </IconButton>

        <Button
          variant={drawerOpen ? "primary" : "ghost"}
          size="sm"
          onClick={onToggleDrawer}
          title={drawerOpen ? "收起右侧详情抽屉" : "展开右侧详情抽屉"}
        >
          <AppIcons.InspectorToggle className="h-3.5 w-3.5" />
          详情{hasSelection && !drawerOpen ? " · 已选" : ""}
        </Button>
      </div>
    </div>
  );
}
