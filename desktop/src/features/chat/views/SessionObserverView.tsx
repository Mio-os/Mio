import { memo, useCallback, useEffect, useMemo, useState } from "react";
import { hasNodeCapability } from "@/api/capabilities";
import type { FlowSignal } from "@/api/flowTypes";
import { useClientScope } from "@/shared";
import { buildFlowEdgeKey, useFlowTapStore } from "@/store/flowTapStore";
import { useNodeStore } from "@/store/nodeStore";
import { usePageCacheStore } from "@/store/pageCacheStore";
import { LegacyObserverV1View, type ObserverViewCommonProps } from "./LegacyObserverV1View";
import { LiveFlowBoard } from "./LiveFlowBoard";
import { LiveFlowBottomBar } from "./LiveFlowBottomBar";
import { LiveFlowHud } from "./LiveFlowHud";
import { LiveFlowInspector } from "./LiveFlowInspector";
import type { PatchbaySelection } from "./flowPatchbayLayout";

/**
 * 「工作 → 实况」统一入口：
 * - 检测 `/api/v1/info` `capabilities.includes("observability.flow")`：
 *   - 支持 → 接入按需独立示波器 `/api/v1/flow/stream`，渲染「顶部 HUD + 神经总线画布 + 按需右侧详情抽屉 + 可折叠底部遥测条」；
 *   - 老节点不支持 → 平滑回退 `LegacyObserverV1View`（7 模块事件投影），绝不报错。
 */
export const SessionObserverView = memo(function SessionObserverView(props: ObserverViewCommonProps) {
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
  const clientScope = useClientScope(client);
  const activeNodeId = useNodeStore((s) => s.activeNodeId);
  const serverInfo = useNodeStore((s) => s.serverInfo);
  const supportsFlowTap = Boolean(client && hasNodeCapability(serverInfo, "observability.flow"));

  const scope = useFlowTapStore((s) => s.scope);
  const setScope = useFlowTapStore((s) => s.setScope);
  const connected = useFlowTapStore((s) => s.connected);
  const connecting = useFlowTapStore((s) => s.connecting);
  const error = useFlowTapStore((s) => s.error);
  const flareTick = useFlowTapStore((s) => s.flareTick);
  const activeByFlowId = useFlowTapStore((s) => s.activeByFlowId);
  const edgeHistory = useFlowTapStore((s) => s.edgeHistory);
  const recentFlows = useFlowTapStore((s) => s.recentFlows);
  const modules = useFlowTapStore((s) => s.modules);
  const contextBreakdown = useFlowTapStore((s) => s.contextBreakdown);
  const metrics = useFlowTapStore((s) => s.metrics);
  const connectFlow = useFlowTapStore((s) => s.connect);
  const disconnectFlow = useFlowTapStore((s) => s.disconnect);
  const refreshSnapshot = useFlowTapStore((s) => s.refreshSnapshot);
  const clearTrails = useFlowTapStore((s) => s.clearTrails);

  const cachedSubagents = usePageCacheStore((s) =>
    sessionId ? s.subagents[sessionId]?.items : undefined,
  );
  const jobs = usePageCacheStore((s) => s.backgroundJobs);
  const ensureSessionInsights = usePageCacheStore((s) => s.ensureSessionInsights);

  const [selection, setSelection] = useState<PatchbaySelection | null>(null);
  const [drawerOpen, setDrawerOpen] = useState(false);
  const [bottomCollapsed, setBottomCollapsed] = useState(false);
  const [refreshing, setRefreshing] = useState(false);

  // 节点或会话切换/卸载时立即清空详情选中态与在途刷新态，防止旧节点 subagentId 或刷新转圈跨节点串联
  useEffect(() => {
    clientScope.invalidateChannel("refresh");
    setSelection(null);
    setDrawerOpen(false);
    setRefreshing(false);
    return () => {
      clientScope.invalidateChannel("refresh");
    };
  }, [client, activeNodeId, sessionId, clientScope]);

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

  // 补齐当前会话子代理与后台作业列表，供动态分支卡片显示标题与跳转
  useEffect(() => {
    if (!visible || !client || !supportsFlowTap) return;
    void ensureSessionInsights(client, activeNodeId, sessionId, { includeSubagents: true });
  }, [visible, client, supportsFlowTap, activeNodeId, sessionId, ensureSessionInsights]);

  const activeFlows = useMemo(() => Object.values(activeByFlowId), [activeByFlowId]);

  const handleSelect = useCallback((sel: PatchbaySelection | null) => {
    setSelection(sel);
    if (sel) setDrawerOpen(true);
  }, []);

  const handleSelectSignalFiber = useCallback((sig: FlowSignal) => {
    setSelection({ kind: "fiber", edgeKey: buildFlowEdgeKey(sig) });
    setDrawerOpen(true);
  }, []);

  const handleSelectFiberKey = useCallback((edgeKey: string) => {
    setSelection({ kind: "fiber", edgeKey });
    setDrawerOpen(true);
  }, []);

  const handleClearTrails = useCallback(() => {
    clearTrails();
    setSelection((cur) => (cur?.kind === "fiber" ? null : cur));
  }, [clearTrails]);

  if (!supportsFlowTap) {
    return <LegacyObserverV1View {...props} />;
  }

  async function handleManualRefresh() {
    const run = clientScope.beginChannel("refresh");
    if (!run) return;
    setRefreshing(true);
    try {
      await Promise.all([
        refreshSnapshot(run.client, sessionId),
        ensureSessionInsights(run.client, activeNodeId, sessionId, {
          includeSubagents: true,
          force: true,
        }),
      ]);
    } finally {
      run.apply(() => setRefreshing(false));
    }
  }

  return (
    <div className="flex min-h-0 flex-1 flex-col gap-2.5 overflow-hidden px-4 pb-3 pt-[calc(var(--mio-top-bar-inset)+var(--mio-space-compact))]">
      {/* 1. 顶部极简 HUD 指标栏 */}
      <LiveFlowHud
        connected={connected}
        connecting={connecting}
        error={error}
        scope={scope}
        onScopeChange={setScope}
        metrics={metrics}
        activeModel={activeModel}
        permissionMode={permissionMode}
        refreshing={refreshing}
        drawerOpen={drawerOpen}
        hasSelection={selection !== null}
        onRefresh={() => void handleManualRefresh()}
        onClearTrails={handleClearTrails}
        onToggleDrawer={() => setDrawerOpen((v) => !v)}
      />

      {/* 2. 中区超大神经总线画布 + 按需右侧滑出详情抽屉（零画布挤压抖动） */}
      <div className="relative flex min-h-0 flex-1">
        <LiveFlowBoard
          activeFlows={activeFlows}
          edgeHistory={edgeHistory}
          contextBreakdown={contextBreakdown}
          modules={modules}
          subagents={cachedSubagents ?? []}
          flareTick={flareTick}
          activeModelName={activeModel?.name ?? null}
          messageCount={messages.length}
          selection={selection}
          onSelect={handleSelect}
          onOpenSubagent={onOpenSubagent}
        />

        {drawerOpen && (
          <LiveFlowInspector
            selection={selection}
            activeFlows={activeFlows}
            edgeHistory={edgeHistory}
            recentFlows={recentFlows}
            modules={modules}
            activeModel={activeModel}
            messages={messages}
            liveReply={liveReply}
            subagents={cachedSubagents ?? []}
            jobs={jobs}
            onClose={() => setDrawerOpen(false)}
            onSelectFiber={handleSelectFiberKey}
            onOpenSubagent={onOpenSubagent}
          />
        )}
      </div>

      {/* 3. 底部可折叠紧凑实时遥测条 */}
      <LiveFlowBottomBar
        collapsed={bottomCollapsed}
        onToggleCollapsed={() => setBottomCollapsed((v) => !v)}
        contextBreakdown={contextBreakdown}
        recentFlows={recentFlows}
        selectedEdgeKey={selection?.kind === "fiber" ? selection.edgeKey : null}
        onSelectSignalFiber={handleSelectSignalFiber}
      />
    </div>
  );
});
