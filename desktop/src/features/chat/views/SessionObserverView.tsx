import { useCallback, useEffect, useMemo, useState } from "react";
import type { ChatMessage, ModelInfo, SessionPermission } from "@/api/types";
import { EntityCard } from "@/designsystem/components/EntityCard";
import { IconButton } from "@/designsystem/components/IconButton";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import type { LiveReplyOverlay } from "@/store/chatServerEvents";
import { useNodeStore } from "@/store/nodeStore";
import { usePageCacheStore } from "@/store/pageCacheStore";
import {
  createEmptyObserverSession,
  useObserverStore,
  type ObserverEdgeId,
  type ObserverNodeId,
  type ObserverNodeStatus,
} from "@/store/observerStore";
import { OBSERVER_NODE_META, ObserverNodeInspector } from "./ObserverNodeInspector";

interface SessionObserverViewProps {
  sessionId: string | null;
  messages: ChatMessage[];
  liveReply: LiveReplyOverlay | null;
  activeModel: ModelInfo | null;
  permissionMode: SessionPermission;
  onOpenSubagent: (sessionId: string) => void;
  visible?: boolean;
}

const CANVAS_W = 840;
const CANVAS_H = 420;

interface NodeCoords {
  id: ObserverNodeId;
  x: number;
  y: number;
}

const NODE_LAYOUT: readonly NodeCoords[] = [
  { id: "input", x: 112, y: 108 },
  { id: "context", x: 324, y: 108 },
  { id: "llm", x: 540, y: 108 },
  { id: "storage", x: 734, y: 108 },
  { id: "guard", x: 324, y: 312 },
  { id: "tools", x: 540, y: 312 },
  { id: "subagent", x: 734, y: 312 },
];

interface EdgeGeom {
  id: ObserverEdgeId;
  d: string;
  labelX: number;
  labelY: number;
  defaultLabel: string;
}

const EDGE_GEOMS: readonly EdgeGeom[] = [
  { id: "input->context", d: "M 186 108 L 246 108", labelX: 216, labelY: 94, defaultLabel: "输入" },
  { id: "context->llm", d: "M 402 108 L 462 108", labelX: 432, labelY: 94, defaultLabel: "Prompt" },
  { id: "llm->storage", d: "M 618 108 L 656 108", labelX: 637, labelY: 94, defaultLabel: "落库" },
  { id: "context->guard", d: "M 304 150 L 304 268", labelX: 266, labelY: 210, defaultLabel: "策略校验" },
  { id: "guard->llm", d: "M 382 272 C 425 232, 460 192, 502 150", labelX: 432, labelY: 204, defaultLabel: "放行" },
  { id: "llm->tools", d: "M 560 150 L 560 268", labelX: 598, labelY: 210, defaultLabel: "工具调用" },
  { id: "tools->context", d: "M 476 286 C 424 268, 378 214, 344 150", labelX: 396, labelY: 248, defaultLabel: "结果回灌" },
  { id: "tools->guard", d: "M 462 312 L 402 312", labelX: 432, labelY: 332, defaultLabel: "审批" },
  { id: "tools->subagent", d: "M 618 312 L 656 312", labelX: 637, labelY: 298, defaultLabel: "委派" },
];

const PHASE_LABELS: Record<string, string> = {
  IDLE: "待命",
  ASSEMBLING: "组装上下文与钩子",
  AWAITING_FIRST: "等待模型首字",
  STREAMING: "流式推理生成",
  TOOL_EXECUTING: "执行工具调用",
  AWAITING_ROUND: "准备下一轮推理",
  COMPLETED: "本轮已完成",
  FAILED: "执行异常",
};

function statusDotClass(status: ObserverNodeStatus): string {
  switch (status) {
    case "active":
      return "bg-[var(--mio-accent)]";
    case "waiting":
      return "bg-[var(--mio-danger)]";
    case "done":
      return "bg-[var(--mio-success)]";
    case "error":
      return "bg-[var(--mio-danger)]";
    default:
      return "bg-[var(--mio-text-muted)]/45";
  }
}

/**
 * 「工作 → 实况」实时可观测性拓扑视图：
 * - 直观呈现 Mio Agent 7 大运行模块与 9 条数据流向连线；
 * - SSE 实时驱动节点亮起与连线脉冲动画，点击任意模块右侧即刻透视其内部数据。
 */
export function SessionObserverView({
  sessionId,
  messages,
  liveReply,
  activeModel,
  permissionMode,
  onOpenSubagent,
  visible = true,
}: SessionObserverViewProps) {
  const client = useNodeStore((s) => s.client);
  const activeNodeId = useNodeStore((s) => s.activeNodeId);
  const storedTelemetry = useObserverStore((s) =>
    sessionId ? s.bySession[sessionId] : undefined,
  );
  const hydrateHistorical = useObserverStore((s) => s.hydrateHistorical);
  const cachedLogs = usePageCacheStore((s) => (sessionId ? s.sessionLogs[sessionId]?.records : undefined));
  const cachedSubagents = usePageCacheStore((s) =>
    sessionId ? s.subagents[sessionId]?.items : undefined,
  );
  const jobs = usePageCacheStore((s) => s.backgroundJobs);
  const ensureSessionInsights = usePageCacheStore((s) => s.ensureSessionInsights);

  const logs = cachedLogs ?? [];
  const subagents = cachedSubagents ?? [];

  const telemetry = useMemo(
    () => storedTelemetry ?? createEmptyObserverSession(),
    [storedTelemetry],
  );

  const [selectedNode, setSelectedNode] = useState<ObserverNodeId>("llm");
  const [refreshing, setRefreshing] = useState(false);
  const [nowMs, setNowMs] = useState(() => Date.now());

  const refreshContext = useCallback(
    async (force = false) => {
      if (!client || !sessionId) return;
      if (force) setRefreshing(true);
      try {
        const res = await ensureSessionInsights(client, activeNodeId, sessionId, {
          includeSubagents: true,
          force,
        });
        hydrateHistorical(sessionId, messages, res.logs, res.subagents, res.jobs, permissionMode);
      } finally {
        if (force) setRefreshing(false);
      }
    },
    [client, activeNodeId, sessionId, messages, permissionMode, hydrateHistorical, ensureSessionInsights],
  );

  useEffect(() => {
    if (!visible) return;
    void refreshContext(false);
  }, [visible, refreshContext]);

  // 仅在可见且运行中/刚产生脉冲时以 1s 节奏刷新连线衰减，切走或空闲零消耗
  useEffect(() => {
    if (!visible) return;
    if (!telemetry.running && Date.now() - telemetry.lastUpdatedAt > 6000) return;
    const id = window.setInterval(() => setNowMs(Date.now()), 1000);
    return () => window.clearInterval(id);
  }, [visible, telemetry.running, telemetry.lastUpdatedAt]);

  // 运行时若某节点刚变为 active/waiting，且用户未手动点别的节点时保持直观；这里默认尊重用户点击
  const phaseLabel = PHASE_LABELS[telemetry.phase] ?? telemetry.phase;
  const totalTokens =
    (telemetry.liveUsage?.promptTokens ?? 0) + (telemetry.liveUsage?.completionTokens ?? 0);

  return (
    <div className="min-h-0 flex-1 overflow-y-auto px-6 pb-8 pt-5">
      <div className="mx-auto flex w-full max-w-[1280px] flex-col gap-4">
        {/* 顶栏实时状态条 */}
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex flex-wrap items-center gap-2.5">
            <span className="text-[15px] font-semibold text-[var(--mio-text)]">运行实况</span>
            <span
              className={`inline-flex items-center gap-1.5 rounded-full px-3 py-1 text-[12px] font-medium ${
                telemetry.running
                  ? "bg-[var(--mio-accent-soft)] text-[var(--mio-accent-soft-fg)]"
                  : telemetry.phase === "FAILED"
                    ? "bg-[var(--mio-danger-soft)] text-[var(--mio-danger)]"
                    : "bg-[var(--mio-surface-container)] text-[var(--mio-text-muted)]"
              }`}
            >
              <span
                className={`h-2 w-2 rounded-full ${
                  telemetry.running
                    ? "animate-pulse bg-[var(--mio-accent)]"
                    : telemetry.phase === "FAILED"
                      ? "bg-[var(--mio-danger)]"
                      : "bg-[var(--mio-success)]"
                }`}
              />
              {phaseLabel}
            </span>
            {activeModel && (
              <span className="rounded-full border border-[var(--mio-border)]/75 bg-[var(--mio-surface)] px-2.5 py-0.5 font-mono text-[11.5px] text-[var(--mio-text-muted)]">
                {activeModel.name}
              </span>
            )}
            <span className="rounded-full border border-[var(--mio-border)]/75 bg-[var(--mio-surface)] px-2.5 py-0.5 font-mono text-[11.5px] text-[var(--mio-text-muted)]">
              {permissionMode}
            </span>
          </div>

          <div className="flex items-center gap-3">
            {totalTokens > 0 && (
              <span className="font-mono text-[12px] text-[var(--mio-text-muted)]">
                {totalTokens.toLocaleString()} tok
                {telemetry.liveStats?.tokensPerSecond
                  ? ` · ${telemetry.liveStats.tokensPerSecond.toFixed(1)} tok/s`
                  : ""}
              </span>
            )}
            <IconButton
              label="刷新实况快照"
              size="sm"
              onClick={() => void refreshContext(true)}
              disabled={refreshing}
            >
              <AppIcons.Refresh className={`h-4 w-4 ${refreshing ? "animate-spin" : ""}`} />
            </IconButton>
          </div>
        </div>

        {/* 主双栏：左侧实时模块拓扑画布 + 右侧点击透视器 */}
        <div className="grid grid-cols-1 gap-4 xl:grid-cols-[1.45fr_1fr]">
          <EntityCard padding="sm" className="flex flex-col gap-3">
            <div className="flex items-center justify-between px-1 text-[11.5px] text-[var(--mio-text-muted)]">
              <span>点击任意模块查看实时数据 · 虚线流动表示正在传输</span>
              <span className="flex items-center gap-3">
                <span className="inline-flex items-center gap-1">
                  <span className="h-2 w-2 rounded-full bg-[var(--mio-accent)]" />
                  运行中
                </span>
                <span className="inline-flex items-center gap-1">
                  <span className="h-2 w-2 rounded-full bg-[var(--mio-success)]" />
                  已执行
                </span>
                <span className="inline-flex items-center gap-1">
                  <span className="h-2 w-2 rounded-full bg-[var(--mio-danger)]" />
                  审批/异常
                </span>
              </span>
            </div>

            {/* 响应式等比拓扑画布 */}
            <div className="relative w-full overflow-hidden rounded-[16px] border border-[var(--mio-border)]/65 bg-[var(--mio-bg)]/70">
              <div className="relative w-full" style={{ aspectRatio: `${CANVAS_W} / ${CANVAS_H}` }}>
                {/* 连线层（SVG 精准贝塞尔箭头 + 实时流动虚线） */}
                <svg
                  viewBox={`0 0 ${CANVAS_W} ${CANVAS_H}`}
                  className="pointer-events-none absolute inset-0 h-full w-full"
                >
                  <defs>
                    <marker
                      id="mio-arrow-muted"
                      viewBox="0 0 10 10"
                      refX="8"
                      refY="5"
                      markerWidth="5.5"
                      markerHeight="5.5"
                      orient="auto-start-reverse"
                    >
                      <path d="M 1 1.5 L 8.5 5 L 1 8.5 z" fill="var(--mio-outline)" opacity="0.65" />
                    </marker>
                    <marker
                      id="mio-arrow-accent"
                      viewBox="0 0 10 10"
                      refX="8"
                      refY="5"
                      markerWidth="6"
                      markerHeight="6"
                      orient="auto-start-reverse"
                    >
                      <path d="M 1 1.5 L 8.5 5 L 1 8.5 z" fill="var(--mio-accent)" />
                    </marker>
                  </defs>

                  {EDGE_GEOMS.map((edge) => {
                    const rt = telemetry.edges[edge.id];
                    const isFlowing = rt.lastFlowAt > 0 && nowMs - rt.lastFlowAt < 4500;
                    const wasUsed = rt.count > 0;
                    const labelText = isFlowing && rt.label ? rt.label : edge.defaultLabel;
                    return (
                      <g key={edge.id}>
                        <path
                          d={edge.d}
                          fill="none"
                          stroke={wasUsed ? "var(--mio-accent)" : "var(--mio-border)"}
                          strokeOpacity={isFlowing ? 0.35 : wasUsed ? 0.38 : 0.9}
                          strokeWidth={isFlowing ? 2.4 : 1.75}
                          markerEnd={
                            wasUsed || isFlowing ? "url(#mio-arrow-accent)" : "url(#mio-arrow-muted)"
                          }
                        />
                        {isFlowing && (
                          <path
                            d={edge.d}
                            fill="none"
                            stroke="var(--mio-accent)"
                            strokeWidth={2.5}
                            strokeLinecap="round"
                            className="mio-flow-dash"
                          />
                        )}
                        <text
                          x={edge.labelX}
                          y={edge.labelY}
                          textAnchor="middle"
                          fontSize="11"
                          fontWeight={isFlowing ? "600" : "500"}
                          fill={isFlowing ? "var(--mio-accent)" : "var(--mio-text-muted)"}
                          opacity={isFlowing ? 1 : wasUsed ? 0.85 : 0.55}
                        >
                          {labelText}
                        </text>
                      </g>
                    );
                  })}
                </svg>

                {/* 模块节点卡片层（百分比定位，高分屏清晰文字） */}
                {NODE_LAYOUT.map(({ id, x, y }) => {
                  const meta = OBSERVER_NODE_META[id];
                  const rt = telemetry.nodes[id];
                  const selected = selectedNode === id;
                  const active = rt.status === "active";
                  const waiting = rt.status === "waiting";
                  const errored = rt.status === "error";

                  return (
                    <button
                      key={id}
                      type="button"
                      onClick={() => setSelectedNode(id)}
                      style={{
                        left: `${(x / CANVAS_W) * 100}%`,
                        top: `${(y / CANVAS_H) * 100}%`,
                        width: "18.5%",
                        boxShadow: selected ? "var(--mio-shadow-float)" : "var(--mio-shadow-card)",
                      }}
                      className={`mio-tactile absolute -translate-x-1/2 -translate-y-1/2 cursor-pointer rounded-[14px] border px-3 py-2.5 text-left transition-colors ${
                        active ? "mio-observer-pulse" : ""
                      } ${
                        selected
                          ? "border-[var(--mio-accent)] bg-[var(--mio-surface)] ring-2 ring-[var(--mio-accent)]/25"
                          : active
                            ? "border-[var(--mio-accent)]/80 bg-[var(--mio-accent-soft)]/35"
                            : waiting || errored
                              ? "border-[var(--mio-danger)]/60 bg-[var(--mio-danger-soft)]/30"
                              : "border-[var(--mio-border)]/85 bg-[var(--mio-surface)]"
                      }`}
                    >
                      <div className="flex items-center justify-between gap-1.5">
                        <span className="flex min-w-0 items-center gap-1.5">
                          <meta.Icon
                            className={`h-4 w-4 shrink-0 ${
                              active || selected
                                ? "text-[var(--mio-accent)]"
                                : "text-[var(--mio-text-muted)]"
                            }`}
                          />
                          <span className="truncate text-[12.5px] font-semibold text-[var(--mio-text)]">
                            {meta.title}
                          </span>
                        </span>
                        <span className={`h-2 w-2 shrink-0 rounded-full ${statusDotClass(rt.status)}`} />
                      </div>
                      <div className="mt-1.5 flex items-center justify-between gap-1">
                        <span className="truncate text-[11px] text-[var(--mio-text-muted)]">
                          {rt.summary}
                        </span>
                        {rt.count > 0 && (
                          <span className="shrink-0 rounded-full bg-[var(--mio-surface-container)] px-1.5 py-0.2 font-mono text-[10px] text-[var(--mio-text-muted)]">
                            {rt.count}
                          </span>
                        )}
                      </div>
                    </button>
                  );
                })}
              </div>
            </div>
          </EntityCard>

          <ObserverNodeInspector
            selectedNode={selectedNode}
            telemetry={telemetry}
            messages={messages}
            liveReply={liveReply}
            activeModel={activeModel}
            logs={logs}
            subagents={subagents}
            jobs={jobs}
            onOpenSubagent={onOpenSubagent}
          />
        </div>
      </div>
    </div>
  );
}
