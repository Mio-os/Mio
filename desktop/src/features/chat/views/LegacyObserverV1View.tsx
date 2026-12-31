import { AppIcons, Badge, EntityCard, IconButton, InteractiveSurfaceCard, Surface } from "@/designsystem";
import { useClientScope } from "@/shared";
import { useCallback, useEffect, useMemo, useState } from "react";
import type { ChatMessage, ModelInfo, SessionPermission } from "@/api/types";
import type { LiveReplyOverlay } from "@/store/chatServerEvents";
import { useChatStore } from "@/store/chatStore";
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
import "./liveFlow.css";

export interface ObserverViewCommonProps {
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

const NODE_LAYOUT: readonly { id: ObserverNodeId; x: number; y: number }[] = [
  { id: "input", x: 112, y: 108 },
  { id: "context", x: 324, y: 108 },
  { id: "llm", x: 540, y: 108 },
  { id: "storage", x: 734, y: 108 },
  { id: "guard", x: 324, y: 312 },
  { id: "tools", x: 540, y: 312 },
  { id: "subagent", x: 734, y: 312 },
];

const EDGE_GEOMS: readonly { id: ObserverEdgeId; d: string; labelX: number; labelY: number; defaultLabel: string }[] = [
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
  COMPACTING: "压缩上下文中",
  RETRYING: "等待重试",
  DOOM_LOOP_TRIPPED: "死循环已熔断",
  CANCELLED: "已取消",
  COMPLETED: "本轮已完成",
  FAILED: "执行异常",
};

function statusDotClass(status: ObserverNodeStatus): string {
  switch (status) {
    case "active":
      return "bg-[var(--mio-accent)]";
    case "waiting":
    case "error":
      return "bg-[var(--mio-danger)]";
    case "done":
      return "bg-[var(--mio-success)]";
    default:
      return "bg-[var(--mio-text-muted)]/45";
  }
}

/** 老节点兼容回退视图（未宣告 `observability.flow` 时自动使用 V1 7 模块投影）。 */
export function LegacyObserverV1View({
  sessionId,
  messages,
  liveReply,
  activeModel,
  permissionMode,
  onOpenSubagent,
  visible = true,
}: ObserverViewCommonProps) {
  const client = useNodeStore((s) => s.client);
  const clientScope = useClientScope(client);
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

  useEffect(() => {
    clientScope.invalidateChannel("refresh");
    setRefreshing(false);
    return () => {
      clientScope.invalidateChannel("refresh");
    };
  }, [client, activeNodeId, sessionId, clientScope]);

  const refreshContext = useCallback(
    async (force = false) => {
      if (!client || !sessionId) return;
      const run = force ? clientScope.beginChannel("refresh") : null;
      if (force && !run) return;
      if (force) setRefreshing(true);
      try {
        const res = await ensureSessionInsights(client, activeNodeId, sessionId, {
          includeSubagents: true,
          force,
        });
        if (
          (run && !run.isCurrent()) ||
          useNodeStore.getState().activeNodeId !== activeNodeId ||
          useChatStore.getState().activeSessionId !== sessionId
        ) {
          return;
        }
        hydrateHistorical(sessionId, messages, res.logs, res.subagents, res.jobs, permissionMode);
      } finally {
        if (run) run.apply(() => setRefreshing(false));
      }
    },
    [client, clientScope, activeNodeId, sessionId, messages, permissionMode, hydrateHistorical, ensureSessionInsights],
  );

  useEffect(() => {
    if (!visible) return;
    void refreshContext(false);
  }, [visible, refreshContext]);

  useEffect(() => {
    if (!visible) return;
    if (!telemetry.running && Date.now() - telemetry.lastUpdatedAt > 6000) return;
    const id = window.setInterval(() => setNowMs(Date.now()), 1000);
    return () => window.clearInterval(id);
  }, [visible, telemetry.running, telemetry.lastUpdatedAt]);

  const phaseLabel = PHASE_LABELS[telemetry.phase] ?? telemetry.phase;

  return (
    <div className="mio-scroll-reserved min-h-0 flex-1 pl-6 pr-mio-xl pb-8 pt-[calc(var(--mio-top-bar-inset)+var(--mio-space-xl))]">
      <div className="mx-auto flex w-full max-w-[1280px] flex-col gap-4">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex flex-wrap items-center gap-2.5">
            <span className="text-mio-md font-semibold text-[var(--mio-text)]">运行实况（兼容投影）</span>
            <Badge tone="neutral" size="sm" className="px-3 py-1 text-mio-sm">
              {phaseLabel}
            </Badge>
            {activeModel && (
              <Surface as="span" slot="pill" className="rounded-mio-pill px-2.5 py-0.5 font-mono text-mio-xs text-[var(--mio-text-muted)]">
                {activeModel.name}
              </Surface>
            )}
          </div>
          <IconButton
            label="刷新实况快照"
            size="sm"
            onClick={() => void refreshContext(true)}
            disabled={refreshing}
          >
            <AppIcons.Refresh className={`h-4 w-4 ${refreshing ? "animate-spin" : ""}`} />
          </IconButton>
        </div>

        <div className="grid grid-cols-1 gap-4 xl:grid-cols-[1.45fr_1fr]">
          <EntityCard padding="sm" className="flex flex-col gap-3">
            {/* 移动端紧凑 2 列卡片阵（替代桌面自由画布，杜绝 60px 卡片挤压截断） */}
            <div className="grid grid-cols-2 gap-2 md:hidden">
              {NODE_LAYOUT.map(({ id }) => {
                const meta = OBSERVER_NODE_META[id];
                const rt = telemetry.nodes[id];
                const selected = selectedNode === id;
                return (
                  <InteractiveSurfaceCard
                    key={id}
                    slot="controlInset"
                    radius="md"
                    pressFeedback="tactile"
                    onClick={() => setSelectedNode(id)}
                    className={`px-3 py-2 text-left ${
                      selected
                        ? "border-[var(--mio-accent)] ring-2 ring-[var(--mio-accent)]/25"
                        : ""
                    }`}
                  >
                    <div className="flex items-center justify-between gap-1.5">
                      <span className="truncate text-mio-sm font-semibold text-[var(--mio-text)]">
                        {meta.title}
                      </span>
                      <span className={`h-2 w-2 shrink-0 rounded-mio-pill ${statusDotClass(rt.status)}`} />
                    </div>
                    <div className="mt-1 truncate text-mio-xs text-[var(--mio-text-muted)]">
                      {rt.summary}
                    </div>
                  </InteractiveSurfaceCard>
                );
              })}
            </div>

            <div className="relative hidden w-full overflow-hidden rounded-mio-lg border-mio-hairline border-[var(--mio-border)]/65 bg-[var(--mio-bg)]/70 md:block">
              <div className="relative w-full" style={{ aspectRatio: `${CANVAS_W} / ${CANVAS_H}` }}>
                <svg viewBox={`0 0 ${CANVAS_W} ${CANVAS_H}`} className="pointer-events-none absolute inset-0 h-full w-full">
                  {EDGE_GEOMS.map((edge) => {
                    const rt = telemetry.edges[edge.id];
                    const isFlowing = rt.lastFlowAt > 0 && nowMs - rt.lastFlowAt < 4500;
                    const wasUsed = rt.count > 0;
                    return (
                      <g key={edge.id}>
                        <path
                          d={edge.d}
                          fill="none"
                          stroke={wasUsed ? "var(--mio-accent)" : "var(--mio-border)"}
                          strokeOpacity={isFlowing ? 0.35 : wasUsed ? 0.38 : 0.9}
                          strokeWidth={isFlowing ? 2.4 : 1.75}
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
                      </g>
                    );
                  })}
                </svg>

                {NODE_LAYOUT.map(({ id, x, y }) => {
                  const meta = OBSERVER_NODE_META[id];
                  const rt = telemetry.nodes[id];
                  const selected = selectedNode === id;
                  return (
                    <InteractiveSurfaceCard
                      key={id}
                      slot="controlInset"
                      radius="lg"
                      pressFeedback="tactile"
                      onClick={() => setSelectedNode(id)}
                      style={{
                        left: `${(x / CANVAS_W) * 100}%`,
                        top: `${(y / CANVAS_H) * 100}%`,
                        width: "18.5%",
                      }}
                      className={`absolute -translate-x-1/2 -translate-y-1/2 px-3 py-2.5 text-left ${
                        selected
                          ? "border-[var(--mio-accent)] ring-2 ring-[var(--mio-accent)]/25"
                          : ""
                      }`}
                    >
                      <div className="flex items-center justify-between gap-1.5">
                        <span className="truncate text-mio-sm font-semibold text-[var(--mio-text)]">
                          {meta.title}
                        </span>
                        <span className={`h-2 w-2 shrink-0 rounded-mio-pill ${statusDotClass(rt.status)}`} />
                      </div>
                      <div className="mt-1 truncate text-mio-xs text-[var(--mio-text-muted)]">
                        {rt.summary}
                      </div>
                    </InteractiveSurfaceCard>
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
