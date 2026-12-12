import { useState } from "react";
import type { BackgroundJobSnapshot } from "@/api/configTypes";
import type { FlowModuleId, FlowSignal } from "@/api/flowTypes";
import type { ChatMessage, ChatSession, ModelInfo } from "@/api/types";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { EntityCard } from "@/designsystem/components/EntityCard";
import { SegmentedPill } from "@/designsystem/components/SegmentedPill";
import type { LiveReplyOverlay } from "@/store/chatServerEvents";
import type { FlowModuleSummary } from "@/store/flowTapStore";
import { FLOW_MODULE_META } from "./LiveFlowBoard";

interface LiveFlowInspectorProps {
  selectedModule: FlowModuleId;
  activeFlows: FlowSignal[];
  recentFlows: FlowSignal[];
  summary: FlowModuleSummary;
  activeModel: ModelInfo | null;
  messages: ChatMessage[];
  liveReply: LiveReplyOverlay | null;
  subagents: ChatSession[];
  jobs: BackgroundJobSnapshot[];
  onOpenSubagent: (sessionId: string) => void;
}

const PHASE_LABELS: Record<string, string> = {
  start: "启动",
  stream: "推流",
  wait: "等待",
  ok: "完成",
  deny: "拒绝",
  error: "异常",
  cancelled: "取消",
};

function phaseBadgeClass(phase: string): string {
  if (phase === "start" || phase === "stream") {
    return "bg-[color-mix(in_srgb,var(--mio-flow-active)_16%,transparent)] text-[var(--mio-flow-active)]";
  }
  if (phase === "wait") {
    return "bg-[color-mix(in_srgb,var(--mio-flow-wait)_18%,transparent)] text-[var(--mio-flow-wait)]";
  }
  if (phase === "ok") {
    return "bg-[var(--mio-success)]/15 text-[var(--mio-success)]";
  }
  if (phase === "deny" || phase === "error") {
    return "bg-[var(--mio-danger-soft)] text-[var(--mio-danger)]";
  }
  return "bg-[var(--mio-surface-container)] text-[var(--mio-text-muted)]";
}

function fmtClock(ts: number): string {
  if (!ts) return "—";
  return new Date(ts).toLocaleTimeString([], {
    hour: "2-digit",
    minute: "2-digit",
    second: "2-digit",
  });
}

function fmtBytes(bytes?: number | null): string | null {
  if (!bytes || bytes <= 0) return null;
  if (bytes >= 1024 * 1024) return `${(bytes / (1024 * 1024)).toFixed(2)} MB`;
  if (bytes >= 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  return `${bytes} B`;
}

function extractText(parts: ChatMessage["parts"]): string {
  return parts
    .filter((p): p is Extract<typeof p, { type: "text" | "thinking" }> => p.type === "text" || p.type === "thinking")
    .map((p) => p.content)
    .join("\n")
    .trim();
}

function SignalCard({ sig }: { sig: FlowSignal }) {
  const bytesText = fmtBytes(sig.bytes);
  return (
    <div className="mio-slot-inset rounded-[10px] px-3 py-2 text-[12px]">
      <div className="flex items-center justify-between gap-2">
        <div className="flex min-w-0 items-center gap-1.5">
          <span className={`shrink-0 rounded-full px-2 py-0.5 text-[10px] font-semibold ${phaseBadgeClass(sig.phase)}`}>
            {PHASE_LABELS[sig.phase] ?? sig.phase}
          </span>
          <span className="truncate font-mono text-[11px] font-medium text-[var(--mio-text)]">
            {sig.from} → {sig.to}
          </span>
          {sig.subTarget && (
            <span className="shrink-0 rounded bg-[var(--mio-accent-soft)]/70 px-1.5 py-0.2 font-mono text-[10px] text-[var(--mio-accent-soft-fg)]">
              {sig.subTarget}
            </span>
          )}
        </div>
        <span className="shrink-0 font-mono text-[10.5px] text-[var(--mio-text-muted)]">
          {sig.durationMs != null && sig.durationMs > 0 ? `${sig.durationMs}ms · ` : ""}
          {fmtClock(sig.ts)}
        </span>
      </div>
      <div className="mt-1 flex flex-wrap items-center justify-between gap-2 text-[11.5px] text-[var(--mio-text)]">
        <span className="truncate">{sig.label || "数据流脉冲"}</span>
        <span className="font-mono text-[10.5px] text-[var(--mio-text-muted)]">
          {[bytesText, sig.count != null && sig.count > 0 ? `${sig.count} 条` : null]
            .filter(Boolean)
            .join(" · ")}
        </span>
      </div>
      {sig.detail && (
        <div className="mt-1 line-clamp-3 rounded-[7px] bg-[var(--mio-bg)]/70 px-2 py-1 font-mono text-[10.5px] text-[var(--mio-text-muted)]">
          {sig.detail}
        </div>
      )}
    </div>
  );
}

/**
 * 活体数据流右侧实时透视器：
 * - 「模块透视」：聚焦选中模块当前在飞流、执行舱子目标、真实载荷与近期记录；
 * - 「实时脉搏」：滚动展示当前视角（单会话或全节点全局）的全部真实 FlowSignal 脉冲。
 */
export function LiveFlowInspector({
  selectedModule,
  activeFlows,
  recentFlows,
  summary,
  activeModel,
  messages,
  liveReply,
  subagents,
  jobs,
  onOpenSubagent,
}: LiveFlowInspectorProps) {
  const [pane, setPane] = useState<"module" | "pulse">("module");
  const meta = FLOW_MODULE_META[selectedModule];

  const moduleActive = activeFlows.filter(
    (s) => s.from === selectedModule || s.to === selectedModule,
  );
  const moduleRecent = recentFlows
    .filter((s) => s.from === selectedModule || s.to === selectedModule)
    .slice(0, 16);

  const lastAssistant = [...messages].reverse().find((m) => m.role === "Assistant");
  const liveOrLastParts = liveReply?.parts ?? lastAssistant?.parts ?? [];

  return (
    <EntityCard padding="none" className="flex min-h-[400px] flex-col overflow-hidden">
      <div className="flex items-center justify-between gap-2 border-b border-[var(--mio-border)]/70 px-4 py-3">
        <div className="flex min-w-0 items-center gap-2.5">
          <span className="inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-[10px] bg-[var(--mio-accent-soft)]/70 text-[var(--mio-accent)]">
            <meta.Icon className="h-4 w-4" />
          </span>
          <div className="min-w-0">
            <div className="truncate text-[13.5px] font-semibold text-[var(--mio-text)]">
              {meta.title}
            </div>
            <div className="truncate text-[11px] text-[var(--mio-text-muted)]">{meta.subtitle}</div>
          </div>
        </div>
        <SegmentedPill
          size="sm"
          value={pane}
          onChange={setPane}
          options={[
            { value: "module", label: "模块透视" },
            { value: "pulse", label: `脉搏 (${recentFlows.length})` },
          ]}
        />
      </div>

      <div className="mio-scroll-hidden min-h-0 flex-1 overflow-y-auto p-3.5">
        {pane === "pulse" ? (
          recentFlows.length === 0 ? (
            <EmptyState label="暂无脉冲（发送消息或后台触发任务后实时点亮）" />
          ) : (
            <div className="flex flex-col gap-1.5">
              {recentFlows.slice(0, 40).map((sig, idx) => (
                <SignalCard key={`${sig.flowId}-${sig.seq}-${idx}`} sig={sig} />
              ))}
            </div>
          )
        ) : (
          <div className="flex flex-col gap-3 text-[12px]">
            {/* 1. 模块汇总卡 */}
            <div className="rounded-[12px] border border-[var(--mio-border)]/70 bg-[var(--mio-surface-container)]/45 px-3.5 py-2.5">
              <div className="flex items-center justify-between text-[11px] text-[var(--mio-text-muted)]">
                <span>
                  在飞 {moduleActive.length} · 累计 {summary.totalCount} 次
                </span>
                <span className="font-mono">{fmtClock(summary.lastActiveAt)}</span>
              </div>
              <div className="mt-1 flex flex-wrap items-center gap-2">
                <span className="font-medium text-[var(--mio-text)]">{summary.lastLabel}</span>
                {summary.lastSubTarget && (
                  <span className="rounded bg-[var(--mio-accent-soft)]/75 px-1.5 py-0.5 font-mono text-[10.5px] text-[var(--mio-accent-soft-fg)]">
                    {summary.lastSubTarget}
                  </span>
                )}
              </div>
            </div>

            {/* 2. 正在飞行的实时流 */}
            {moduleActive.length > 0 && (
              <div className="flex flex-col gap-1.5">
                <div className="text-[11px] font-medium text-[var(--mio-flow-active)]">
                  正在传输（{moduleActive.length}）
                </div>
                {moduleActive.map((sig) => (
                  <SignalCard key={sig.flowId} sig={sig} />
                ))}
              </div>
            )}

            {/* 3. 核心模块专属附加信息 */}
            {selectedModule === "llm" && (
              <div className="flex flex-col gap-2">
                <div className="flex items-center justify-between rounded-[10px] border border-[var(--mio-border)]/60 px-3 py-1.5 text-[11.5px]">
                  <span className="text-[var(--mio-text-muted)]">当前模型</span>
                  <span className="truncate font-mono text-[var(--mio-text)]">
                    {activeModel?.name || "未指定"}
                  </span>
                </div>
                {extractText(liveOrLastParts) && (
                  <div className="mio-slot-code-block max-h-[120px] overflow-y-auto rounded-[10px] p-2.5 font-mono text-[11px] leading-relaxed whitespace-pre-wrap text-[var(--mio-text)]">
                    {extractText(liveOrLastParts).slice(-360)}
                  </div>
                )}
              </div>
            )}

            {selectedModule === "subagent" && (subagents.length > 0 || jobs.length > 0) && (
              <div className="flex flex-col gap-1.5">
                {subagents.map((sa) => (
                  <button
                    key={sa.id}
                    type="button"
                    onClick={() => onOpenSubagent(sa.id)}
                    className="mio-slot-inset mio-tactile flex w-full cursor-pointer items-center justify-between rounded-[10px] px-3 py-1.5 text-left"
                  >
                    <span className="truncate font-medium text-[var(--mio-text)]">
                      {sa.title || "子代理"}
                    </span>
                    <span className="shrink-0 font-mono text-[11px] text-[var(--mio-accent)]">
                      进入 →
                    </span>
                  </button>
                ))}
                {jobs.slice(0, 4).map((j) => (
                  <div
                    key={j.id}
                    className="flex items-center justify-between rounded-[10px] border border-[var(--mio-border)]/60 px-3 py-1.5 text-[11px]"
                  >
                    <span className="truncate font-mono">{j.title || j.command || j.id}</span>
                    <span className="shrink-0 rounded-full bg-[var(--mio-surface-container)] px-2 py-0.5 font-mono text-[10px] text-[var(--mio-text-muted)]">
                      {j.state}
                    </span>
                  </div>
                ))}
              </div>
            )}

            {selectedModule === "storage" && (
              <div className="flex items-center justify-between rounded-[10px] border border-[var(--mio-border)]/60 px-3 py-2 text-[11.5px]">
                <span className="text-[var(--mio-text-muted)]">当前会话已落库消息</span>
                <span className="font-mono text-[14px] font-semibold text-[var(--mio-text)]">
                  {messages.length}
                </span>
              </div>
            )}

            {/* 4. 该模块近期流信号 */}
            <div className="flex flex-col gap-1.5">
              <div className="text-[11px] font-medium text-[var(--mio-text-muted)]">
                近期数据流（{moduleRecent.length}）
              </div>
              {moduleRecent.length === 0 ? (
                <EmptyState label="暂无该模块记录" />
              ) : (
                moduleRecent.map((sig, idx) => (
                  <SignalCard key={`${sig.flowId}-${sig.seq}-${idx}`} sig={sig} />
                ))
              )}
            </div>
          </div>
        )}
      </div>
    </EntityCard>
  );
}
