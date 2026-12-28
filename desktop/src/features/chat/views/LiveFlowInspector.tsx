import {
  AppIcons,
  Badge,
  EmptyState,
  IconButton,
  InteractiveSurfaceCard,
  SegmentedPill,
  Surface,
  Z_CLASS,
} from "@/designsystem";
import { useMemo, useState } from "react";
import type { BackgroundJobSnapshot } from "@/api/configTypes";
import type { FlowModuleId, FlowSignal } from "@/api/flowTypes";
import type { ChatMessage, ChatSession, ModelInfo } from "@/api/types";
import type { LiveReplyOverlay } from "@/store/chatServerEvents";
import {
  buildFlowEdgeKey,
  type FlowEdgeRecord,
  type FlowModuleSummary,
} from "@/store/flowTapStore";
import {
  FLOW_MODULE_META,
  fmtBytes,
  fmtClock,
  fmtDuration,
  PHASE_LABELS,
  phaseBadgeClass,
  type PatchbaySelection,
} from "./flowPatchbayLayout";

interface LiveFlowInspectorProps {
  selection: PatchbaySelection | null;
  activeFlows: FlowSignal[];
  edgeHistory: Record<string, FlowEdgeRecord>;
  recentFlows: FlowSignal[];
  modules: Record<FlowModuleId, FlowModuleSummary>;
  activeModel: ModelInfo | null;
  messages: ChatMessage[];
  liveReply: LiveReplyOverlay | null;
  subagents: ChatSession[];
  jobs: BackgroundJobSnapshot[];
  onClose: () => void;
  onSelectFiber: (edgeKey: string) => void;
  onOpenSubagent: (sessionId: string) => void;
}

function extractText(parts: ChatMessage["parts"]): string {
  return parts
    .filter((p): p is Extract<typeof p, { type: "text" | "thinking" }> => p.type === "text" || p.type === "thinking")
    .map((p) => p.content)
    .join("\n")
    .trim();
}

function SignalCard({
  sig,
  onClick,
}: {
  sig: FlowSignal;
  onClick?: () => void;
}) {
  const bytesText = fmtBytes(sig.bytes);
  return (
    <Surface
      onClick={onClick}
      role={onClick ? "button" : undefined}
      tabIndex={onClick ? 0 : undefined}
      onKeyDown={
        onClick
          ? (e) => {
              if (e.target === e.currentTarget && (e.key === "Enter" || e.key === " ")) {
                e.preventDefault();
                onClick();
              }
            }
          : undefined
      }
      slot="inset"
      className={`rounded-mio-sm px-3 py-2 text-mio-xs ${
        onClick ? "mio-pressable cursor-pointer" : ""
      }`}
    >
      <div className="flex items-center justify-between gap-2">
        <div className="flex min-w-0 items-center gap-1.5">
          <span
            className={`shrink-0 rounded-mio-pill px-2 py-0.5 text-mio-2xs font-semibold ${phaseBadgeClass(sig.phase)}`}
          >
            {PHASE_LABELS[sig.phase] ?? sig.phase}
          </span>
          <span className="truncate font-mono text-mio-2xs font-medium text-[var(--mio-text)]">
            {sig.fromPort ? `${sig.from}:${sig.fromPort}` : sig.from} →{" "}
            {sig.toPort ? `${sig.to}:${sig.toPort}` : sig.to}
          </span>
        </div>
        <span className="shrink-0 font-mono text-mio-2xs text-[var(--mio-text-muted)]">
          {sig.durationMs != null && sig.durationMs > 0 ? `${fmtDuration(sig.durationMs)} · ` : ""}
          {fmtClock(sig.ts)}
        </span>
      </div>

      <div className="mt-1 flex flex-wrap items-center justify-between gap-2 text-mio-xs text-[var(--mio-text)]">
        <span className="truncate">{sig.label || "数据流脉冲"}</span>
        <span className="font-mono text-mio-2xs text-[var(--mio-text-muted)]">
          {[
            sig.subTarget,
            bytesText,
            sig.count != null && sig.count > 0 ? `${sig.count} 条` : null,
          ]
            .filter(Boolean)
            .join(" · ")}
        </span>
      </div>

      {sig.detail && (
        <div className="mio-selectable mt-1.5 max-h-[84px] overflow-y-auto rounded-mio-xs bg-[var(--mio-bg)]/70 px-2 py-1 font-mono text-mio-2xs break-all text-[var(--mio-text-muted)]">
          {sig.detail}
        </div>
      )}
    </Surface>
  );
}

/**
 * 右侧按需滑出详情抽屉：
 * - 选中某根光纤 → 展示精确针脚路由、累计吞吐/命中次数与该光纤完整历史脉冲；
 * - 选中某张卡片或针脚 → 聚焦该模块/针脚的在飞流、专属上下文信息（模型/子代理/落库）与近期信号；
 * - 「全量脉搏」标签 → 查看后端 256 槽近期全部事件流（支持一键定位光纤）。
 */
export function LiveFlowInspector({
  selection,
  activeFlows,
  edgeHistory,
  recentFlows,
  modules,
  activeModel,
  messages,
  liveReply,
  subagents,
  jobs,
  onClose,
  onSelectFiber,
  onOpenSubagent,
}: LiveFlowInspectorProps) {
  const [pane, setPane] = useState<"focus" | "pulse">(selection ? "focus" : "pulse");
  const [pulseFilter, setPulseFilter] = useState<"all" | "active" | "error">("all");

  const effectivePane = selection ? pane : "pulse";

  const selectedEdge =
    selection?.kind === "fiber" ? edgeHistory[selection.edgeKey] ?? null : null;

  const focusModuleIds: FlowModuleId[] = useMemo(() => {
    if (!selection) return ["llm"];
    if (selection.kind === "card") return selection.moduleIds;
    const list: FlowModuleId[] = [];
    if (selectedEdge && selectedEdge.from in modules) list.push(selectedEdge.from as FlowModuleId);
    if (selectedEdge && selectedEdge.to in modules && selectedEdge.to !== selectedEdge.from) {
      list.push(selectedEdge.to as FlowModuleId);
    }
    return list.length > 0 ? list : ["llm"];
  }, [selection, selectedEdge, modules]);

  const primaryMeta = FLOW_MODULE_META[focusModuleIds[0] ?? "llm"];

  const filteredActive = useMemo(() => {
    if (!selection) return activeFlows;
    if (selection.kind === "fiber") {
      return activeFlows.filter((s) => buildFlowEdgeKey(s) === selection.edgeKey);
    }
    return activeFlows.filter((s) => {
      if (selection.subagentId) {
        return (
          s.sessionId === selection.subagentId ||
          s.toPort === `subagent.${selection.subagentId}` ||
          s.fromPort === `subagent.${selection.subagentId}`
        );
      }
      if (selection.focusPort) {
        return s.fromPort === selection.focusPort || s.toPort === selection.focusPort;
      }
      return (
        selection.moduleIds.includes(s.from as FlowModuleId) ||
        selection.moduleIds.includes(s.to as FlowModuleId)
      );
    });
  }, [selection, activeFlows]);

  const filteredRecent = useMemo(() => {
    if (!selection) return recentFlows.slice(0, 48);
    if (selection.kind === "fiber") {
      return recentFlows.filter((s) => buildFlowEdgeKey(s) === selection.edgeKey).slice(0, 40);
    }
    return recentFlows
      .filter((s) => {
        if (selection.subagentId) {
          return (
            s.sessionId === selection.subagentId ||
            s.toPort === `subagent.${selection.subagentId}` ||
            s.fromPort === `subagent.${selection.subagentId}`
          );
        }
        if (selection.focusPort) {
          return s.fromPort === selection.focusPort || s.toPort === selection.focusPort;
        }
        return (
          selection.moduleIds.includes(s.from as FlowModuleId) ||
          selection.moduleIds.includes(s.to as FlowModuleId)
        );
      })
      .slice(0, 40);
  }, [selection, recentFlows]);

  const pulseList = useMemo(() => {
    if (pulseFilter === "active") return activeFlows;
    if (pulseFilter === "error") {
      return recentFlows.filter((s) => s.phase === "error" || s.phase === "deny" || s.phase === "wait");
    }
    return recentFlows.slice(0, 120);
  }, [pulseFilter, activeFlows, recentFlows]);

  const lastAssistant = useMemo(
    () => [...messages].reverse().find((m) => m.role === "Assistant"),
    [messages],
  );
  const liveOrLastParts = liveReply?.parts ?? lastAssistant?.parts ?? [];

  const headerTitle =
    selection?.kind === "fiber"
      ? selectedEdge
        ? `${selectedEdge.fromPort || selectedEdge.from} → ${selectedEdge.toPort || selectedEdge.to}`
        : "光纤链路详情"
      : selection?.kind === "card"
        ? selection.title
        : "全量实时脉搏";

  const headerSubtitle =
    selection?.kind === "fiber"
      ? selectedEdge
        ? `累计 ${selectedEdge.hitCount} 次 · ${fmtBytes(selectedEdge.totalBytes) ?? "0 B"}`
        : selection.edgeKey
      : selection?.kind === "card"
        ? selection.subtitle
        : `后端保留最近 ${recentFlows.length} / 256 帧信号`;

  const showLlmBox =
    selection?.kind === "card" &&
    (selection.moduleIds.includes("llm") || selection.moduleIds.includes("client"));
  const showSubagentBox =
    selection?.kind === "card" && selection.moduleIds.includes("subagent");
  const showStorageBox =
    selection?.kind === "card" && selection.moduleIds.includes("storage");

  return (
    <Surface as="aside" slot="float" className={`mio-drawer-in absolute top-2 right-2 bottom-2 ${Z_CLASS.floating} flex w-[min(390px,calc(100%-16px))] flex-col overflow-hidden rounded-mio-lg`}>
      {/* 抽屉头 */}
      <div className="flex items-center justify-between gap-2 border-b-mio-hairline border-[var(--mio-border)]/70 px-3.5 py-2.5">
        <div className="flex min-w-0 items-center gap-2">
          <span className="inline-flex h-7 w-7 shrink-0 items-center justify-center rounded-mio-sm bg-[var(--mio-accent-soft)]/70 text-[var(--mio-accent)]">
            <primaryMeta.Icon className="h-3.5 w-3.5" />
          </span>
          <div className="min-w-0">
            <div className="truncate text-mio-base font-semibold text-[var(--mio-text)]">
              {headerTitle}
            </div>
            <div className="truncate font-mono text-mio-2xs text-[var(--mio-text-muted)]">
              {headerSubtitle}
            </div>
          </div>
        </div>

        <IconButton label="收起详情抽屉" size="sm" onClick={onClose}>
          <AppIcons.Close className="h-3.5 w-3.5" />
        </IconButton>
      </div>

      {/* 标签切换栏 */}
      <div className="flex items-center justify-between gap-2 border-b-mio-hairline border-[var(--mio-border)]/50 px-3.5 py-2">
        <SegmentedPill<"focus" | "pulse">
          size="sm"
          value={effectivePane}
          onChange={setPane}
          options={[
            {
              value: "focus",
              label: selection?.kind === "fiber" ? "光纤透视" : "焦点透视",
            },
            { value: "pulse", label: `全量脉搏 (${recentFlows.length})` },
          ]}
        />

        {effectivePane === "pulse" && (
          <SegmentedPill<"all" | "active" | "error">
            size="sm"
            value={pulseFilter}
            onChange={setPulseFilter}
            options={[
              { value: "all", label: "全部" },
              { value: "active", label: "在飞" },
              { value: "error", label: "告警" },
            ]}
          />
        )}
      </div>

      {/* 主滚动体 */}
      <div className="mio-scroll-hidden min-h-0 flex-1 overflow-y-auto p-3">
        {effectivePane === "pulse" ? (
          pulseList.length === 0 ? (
            <EmptyState className="h-full py-10" />
          ) : (
            <div className="flex flex-col gap-1.5">
              {pulseList.map((sig, idx) => (
                <SignalCard
                  key={`${sig.flowId}-${sig.seq}-${idx}`}
                  sig={sig}
                  onClick={() => onSelectFiber(buildFlowEdgeKey(sig))}
                />
              ))}
            </div>
          )
        ) : (
          <div className="flex flex-col gap-3 text-mio-sm">
            {/* 1. 光纤或模块汇总卡 */}
            {selection?.kind === "fiber" && selectedEdge ? (
              <Surface slot="inset" className="rounded-mio-md px-3 py-2.5">
                <div className="flex items-center justify-between text-mio-xs text-[var(--mio-text-muted)]">
                  <span>
                    累计 {selectedEdge.hitCount} 次 · 耗时 {fmtDuration(selectedEdge.lastDurationMs)}
                  </span>
                  <span className="font-mono">{fmtClock(selectedEdge.lastTs)}</span>
                </div>
                <div className="mt-1 flex flex-wrap items-center gap-1.5">
                  <span
                    className={`rounded-mio-pill px-2 py-0.5 text-mio-2xs font-semibold ${phaseBadgeClass(selectedEdge.lastPhase)}`}
                  >
                    {PHASE_LABELS[selectedEdge.lastPhase] ?? selectedEdge.lastPhase}
                  </span>
                  <span className="font-medium text-[var(--mio-text)]">
                    {selectedEdge.lastSignal.label}
                  </span>
                </div>
              </Surface>
            ) : (
              <Surface slot="inset" className="rounded-mio-md px-3 py-2.5">
                <div className="flex items-center justify-between text-mio-xs text-[var(--mio-text-muted)]">
                  <span>
                    在飞 {filteredActive.length} · 近期匹配 {filteredRecent.length} 条
                  </span>
                  <span className="font-mono">
                    {fmtClock(modules[focusModuleIds[0] ?? "llm"]?.lastActiveAt ?? 0)}
                  </span>
                </div>
                <div className="mt-1 font-medium text-[var(--mio-text)]">
                  {modules[focusModuleIds[0] ?? "llm"]?.lastLabel || "待命"}
                </div>
              </Surface>
            )}

            {/* 2. 正在飞行中的流 */}
            {filteredActive.length > 0 && (
              <div className="flex flex-col gap-1.5">
                <div className="text-mio-xs font-semibold text-[var(--mio-flow-active)]">
                  正在传输（{filteredActive.length}）
                </div>
                {filteredActive.map((sig) => (
                  <SignalCard key={sig.flowId} sig={sig} />
                ))}
              </div>
            )}

            {/* 3. 特定卡片附加信息 */}
            {showLlmBox && (
              <div className="flex flex-col gap-2">
                <Surface slot="inset" className="flex items-center justify-between rounded-mio-sm px-3 py-1.5 text-mio-xs">
                  <span className="text-[var(--mio-text-muted)]">当前模型</span>
                  <span className="truncate font-mono text-[var(--mio-text)]">
                    {activeModel?.name || "未指定"}
                  </span>
                </Surface>
                {extractText(liveOrLastParts) && (
                  <Surface slot="codeBlock" className="mio-selectable max-h-[120px] overflow-y-auto rounded-mio-sm p-2.5 font-mono text-mio-xs leading-relaxed whitespace-pre-wrap text-[var(--mio-text)]">
                    {extractText(liveOrLastParts).slice(-420)}
                  </Surface>
                )}
              </div>
            )}

            {showSubagentBox && (
              <div className="flex flex-col gap-1.5">
                {selection.kind === "card" && selection.subagentId && (
                  <InteractiveSurfaceCard
                    slot="inset"
                    radius="sm"
                    pressFeedback="pressable"
                    onClick={() => onOpenSubagent(selection.subagentId!)}
                    className="flex w-full items-center justify-between px-3 py-2 text-left"
                  >
                    <span className="truncate font-medium text-[var(--mio-text)]">
                      打开此子代理会话
                    </span>
                    <span className="shrink-0 font-mono text-mio-xs text-[var(--mio-accent)]">
                      进入 →
                    </span>
                  </InteractiveSurfaceCard>
                )}
                {subagents.map((sa) => (
                  <InteractiveSurfaceCard
                    key={sa.id}
                    slot="inset"
                    radius="sm"
                    pressFeedback="pressable"
                    onClick={() => onOpenSubagent(sa.id)}
                    className="flex w-full items-center justify-between px-3 py-1.5 text-left"
                  >
                    <span className="truncate font-medium text-[var(--mio-text)]">
                      {sa.title || "子代理"}
                    </span>
                    <span className="shrink-0 font-mono text-mio-xs text-[var(--mio-accent)]">
                      进入 →
                    </span>
                  </InteractiveSurfaceCard>
                ))}
                {jobs.slice(0, 4).map((j) => (
                  <Surface
                    key={j.id}
                    slot="inset" className="flex items-center justify-between rounded-mio-sm px-3 py-1.5 text-mio-xs"
                  >
                    <span className="truncate font-mono">{j.title || j.command || j.id}</span>
                    <Badge tone="neutral" mono>
                      {j.state}
                    </Badge>
                  </Surface>
                ))}
              </div>
            )}

            {showStorageBox && (
              <Surface slot="inset" className="flex items-center justify-between rounded-mio-sm px-3 py-2 text-mio-xs">
                <span className="text-[var(--mio-text-muted)]">当前会话已落库消息</span>
                <span className="font-mono text-mio-base font-semibold text-[var(--mio-text)]">
                  {messages.length}
                </span>
              </Surface>
            )}

            {/* 4. 匹配的近期数据流记录 */}
            <div className="flex flex-col gap-1.5">
              <div className="text-mio-xs font-medium text-[var(--mio-text-muted)]">
                近期数据流（{filteredRecent.length}）
              </div>
              {filteredRecent.length === 0 ? (
                <EmptyState className="py-6" />
              ) : (
                filteredRecent.map((sig, idx) => (
                  <SignalCard
                    key={`${sig.flowId}-${sig.seq}-${idx}`}
                    sig={sig}
                    onClick={() => onSelectFiber(buildFlowEdgeKey(sig))}
                  />
                ))
              )}
            </div>
          </div>
        )}
      </div>
    </Surface>
  );
}
