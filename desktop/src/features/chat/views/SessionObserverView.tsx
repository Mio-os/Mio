import { useEffect, useMemo, useState } from "react";
import { hasNodeCapability } from "@/api/capabilities";
import type { FlowModuleId, FlowStreamScope } from "@/api/flowTypes";
import { IconButton } from "@/designsystem/components/IconButton";
import { SegmentedPill } from "@/designsystem/components/SegmentedPill";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useFlowTapStore } from "@/store/flowTapStore";
import { useNodeStore } from "@/store/nodeStore";
import { usePageCacheStore } from "@/store/pageCacheStore";
import { LegacyObserverV1View, type ObserverViewCommonProps } from "./LegacyObserverV1View";
import { LiveFlowBoard } from "./LiveFlowBoard";
import { LiveFlowInspector } from "./LiveFlowInspector";

/**
 * 「工作 → 实况」统一入口：
 * - 检测 `/api/v1/info` `capabilities.includes("observability.flow")`：
 *   - 支持 → 自动接入独立按需示波器 `/api/v1/flow/stream`（12 模块活体电路板，支持单会话 / 全节点全局切换，切走即断零后台开销）；
 *   - 老节点不支持 → 平滑回退 `LegacyObserverV1View`（7 模块事件投影），绝不报错。
 */
export function SessionObserverView(props: ObserverViewCommonProps) {
  const {
    sessionId,
    messages,
    liveReply,
    activeModel,
    permissionMode,
    onOpenSubagent,
    visible = true,
  } = props;

  const client = useNodeStore((s) => s.client);
  const activeNodeId = useNodeStore((s) => s.activeNodeId);
  const serverInfo = useNodeStore((s) => s.serverInfo);
  const supportsFlowTap = Boolean(client && hasNodeCapability(serverInfo, "observability.flow"));

  const scope = useFlowTapStore((s) => s.scope);
  const setScope = useFlowTapStore((s) => s.setScope);
  const connected = useFlowTapStore((s) => s.connected);
  const connecting = useFlowTapStore((s) => s.connecting);
  const error = useFlowTapStore((s) => s.error);
  const activeByFlowId = useFlowTapStore((s) => s.activeByFlowId);
  const trails = useFlowTapStore((s) => s.trails);
  const recentFlows = useFlowTapStore((s) => s.recentFlows);
  const modules = useFlowTapStore((s) => s.modules);
  const connectFlow = useFlowTapStore((s) => s.connect);
  const disconnectFlow = useFlowTapStore((s) => s.disconnect);
  const refreshSnapshot = useFlowTapStore((s) => s.refreshSnapshot);

  const cachedSubagents = usePageCacheStore((s) =>
    sessionId ? s.subagents[sessionId]?.items : undefined,
  );
  const jobs = usePageCacheStore((s) => s.backgroundJobs);
  const ensureSessionInsights = usePageCacheStore((s) => s.ensureSessionInsights);

  const [selectedModule, setSelectedModule] = useState<FlowModuleId>("llm");
  const [refreshing, setRefreshing] = useState(false);

  // 独立按需示波器连接：仅在实况页可见且节点支持 `observability.flow` 时建连，切走立刻断开释放服务端订阅
  useEffect(() => {
    if (!visible || !client || !supportsFlowTap) {
      disconnectFlow();
      return;
    }
    connectFlow(client, sessionId, scope);
    return () => {
      disconnectFlow();
    };
  }, [visible, client, supportsFlowTap, sessionId, scope, connectFlow, disconnectFlow]);

  // 顺手补齐当前会话子代理与后台作业列表供右栏透视器快速跳转
  useEffect(() => {
    if (!visible || !client || !supportsFlowTap) return;
    void ensureSessionInsights(client, activeNodeId, sessionId, { includeSubagents: true });
  }, [visible, client, supportsFlowTap, activeNodeId, sessionId, ensureSessionInsights]);

  const activeFlows = useMemo(() => Object.values(activeByFlowId), [activeByFlowId]);

  if (!supportsFlowTap) {
    return <LegacyObserverV1View {...props} />;
  }

  async function handleManualRefresh() {
    if (!client) return;
    setRefreshing(true);
    try {
      await Promise.all([
        refreshSnapshot(client, sessionId),
        ensureSessionInsights(client, activeNodeId, sessionId, {
          includeSubagents: true,
          force: true,
        }),
      ]);
    } finally {
      setRefreshing(false);
    }
  }

  return (
    <div className="mio-scroll-reserved min-h-0 flex-1 pl-6 pr-[18px] pb-8 pt-[calc(var(--mio-top-bar-inset,54px)+18px)]">
      <div className="mx-auto flex w-full max-w-[1320px] flex-col gap-4">
        {/* 顶栏：探针状态 + 单会话/全节点全局视角切换 + 模型/权限标识 */}
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex flex-wrap items-center gap-2.5">
            <span className="mio-ink-heading text-[15px] font-semibold">运行实况</span>
            <span
              className={`inline-flex items-center gap-1.5 rounded-full px-3 py-1 text-[12px] font-medium ${
                error
                  ? "bg-[var(--mio-danger-soft)] text-[var(--mio-danger)]"
                  : activeFlows.length > 0
                    ? "bg-[color-mix(in_srgb,var(--mio-flow-active)_16%,transparent)] text-[var(--mio-flow-active)]"
                    : connected
                      ? "bg-[var(--mio-success)]/14 text-[var(--mio-success)]"
                      : "bg-[var(--mio-surface-container)] text-[var(--mio-text-muted)]"
              }`}
            >
              <span
                className={`h-2 w-2 rounded-full ${
                  error
                    ? "bg-[var(--mio-danger)]"
                    : activeFlows.length > 0
                      ? "animate-pulse bg-[var(--mio-flow-active)]"
                      : connected
                        ? "bg-[var(--mio-success)]"
                        : "animate-pulse bg-[var(--mio-text-muted)]"
                }`}
              />
              {error
                ? "探针重连中"
                : connecting
                  ? "接入探针中…"
                  : activeFlows.length > 0
                    ? `活体流动 · ${activeFlows.length} 条在飞`
                    : "活体探针在线"}
            </span>

            <SegmentedPill<FlowStreamScope>
              size="sm"
              value={scope}
              onChange={setScope}
              options={[
                { value: "session", label: "当前会话" },
                { value: "global", label: "全节点全局" },
              ]}
            />
          </div>

          <div className="flex flex-wrap items-center gap-2">
            {activeModel && (
              <span className="mio-slot-pill rounded-full px-2.5 py-0.5 font-mono text-[11.5px] text-[var(--mio-text-muted)]">
                {activeModel.name}
              </span>
            )}
            <span className="mio-slot-pill rounded-full px-2.5 py-0.5 font-mono text-[11.5px] text-[var(--mio-text-muted)]">
              {permissionMode}
            </span>
            <IconButton
              label="拉取最新活体快照"
              size="sm"
              onClick={() => void handleManualRefresh()}
              disabled={refreshing}
            >
              <AppIcons.Refresh className={`h-4 w-4 ${refreshing ? "animate-spin" : ""}`} />
            </IconButton>
          </div>
        </div>

        {/* 主双栏：12 模块活体电路板 + 右侧模块实时透视器 */}
        <div className="grid grid-cols-1 gap-4 xl:grid-cols-[1.52fr_1fr]">
          <LiveFlowBoard
            activeFlows={activeFlows}
            trails={trails}
            modules={modules}
            selectedModule={selectedModule}
            onSelectModule={setSelectedModule}
          />

          <LiveFlowInspector
            selectedModule={selectedModule}
            activeFlows={activeFlows}
            recentFlows={recentFlows}
            summary={modules[selectedModule]}
            activeModel={activeModel}
            messages={messages}
            liveReply={liveReply}
            subagents={cachedSubagents ?? []}
            jobs={jobs}
            onOpenSubagent={onOpenSubagent}
          />
        </div>
      </div>
    </div>
  );
}
