import { useState } from "react";
import type { BackgroundJobSnapshot, SessionLogRecord } from "@/api/configTypes";
import type { ChatMessage, ChatSession, ModelInfo } from "@/api/types";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { EntityCard } from "@/designsystem/components/EntityCard";
import { SegmentedPill } from "@/designsystem/components/SegmentedPill";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import type { LiveReplyOverlay } from "@/store/chatServerEvents";
import type { ObserverNodeId, SessionObserverState } from "@/store/observerStore";

export interface ObserverNodeMeta {
  id: ObserverNodeId;
  title: string;
  subtitle: string;
  Icon: typeof AppIcons.Work;
}

export const OBSERVER_NODE_META: Record<ObserverNodeId, ObserverNodeMeta> = {
  input: { id: "input", title: "用户输入", subtitle: "消息入口与排队", Icon: AppIcons.Chat },
  context: { id: "context", title: "上下文与钩子", subtitle: "提示词组装与插件钩子", Icon: AppIcons.Preset },
  guard: { id: "guard", title: "权限护栏", subtitle: "模式校验与工具审批", Icon: AppIcons.Permission },
  llm: { id: "llm", title: "模型推理", subtitle: "思考流与正文生成", Icon: AppIcons.Thinking },
  tools: { id: "tools", title: "工具与 MCP", subtitle: "本地工具、Shell 与任务清单", Icon: AppIcons.Tool },
  subagent: { id: "subagent", title: "子代理与后台", subtitle: "子会话编排与异步作业", Icon: AppIcons.BackgroundCenter },
  storage: { id: "storage", title: "状态落库", subtitle: "时间线持久化与多版本槽", Icon: AppIcons.Database },
};

const PERMISSION_LABELS: Record<string, string> = {
  PLAN: "只读规划（PLAN）",
  GUARDED: "受控审批（GUARDED）",
  FULL: "完全放行（FULL）",
};

interface ObserverNodeInspectorProps {
  selectedNode: ObserverNodeId;
  telemetry: SessionObserverState;
  messages: ChatMessage[];
  liveReply: LiveReplyOverlay | null;
  activeModel: ModelInfo | null;
  logs: SessionLogRecord[];
  subagents: ChatSession[];
  jobs: BackgroundJobSnapshot[];
  onOpenSubagent: (sessionId: string) => void;
}

function fmtTime(ts: number): string {
  if (!ts) return "—";
  return new Date(ts).toLocaleTimeString([], {
    hour: "2-digit",
    minute: "2-digit",
    second: "2-digit",
  });
}

function extractText(parts: ChatMessage["parts"]): string {
  return parts
    .filter((p): p is Extract<typeof p, { type: "text" | "thinking" }> => p.type === "text" || p.type === "thinking")
    .map((p) => p.content)
    .join("\n")
    .trim();
}

/**
 * 右侧节点实时透视器：点击任意拓扑节点即可查看当前模块的实时数据预览、钩子/工具明细与原始事件流。
 */
export function ObserverNodeInspector({
  selectedNode,
  telemetry,
  messages,
  liveReply,
  activeModel,
  logs,
  subagents,
  jobs,
  onOpenSubagent,
}: ObserverNodeInspectorProps) {
  const [pane, setPane] = useState<"detail" | "feed">("detail");
  const meta = OBSERVER_NODE_META[selectedNode];
  const nodeRt = telemetry.nodes[selectedNode];

  const lastUser = [...messages].reverse().find((m) => m.role === "User");
  const lastAssistant = [...messages].reverse().find((m) => m.role === "Assistant");
  const liveOrLastParts = liveReply?.parts ?? lastAssistant?.parts ?? [];
  const promptLogs = logs.filter((r) => r.type === "prompt/assembled").slice(-5).reverse();

  return (
    <EntityCard padding="none" className="flex min-h-[380px] flex-col overflow-hidden">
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
            { value: "detail", label: "实时预览" },
            { value: "feed", label: `事件流 (${telemetry.feed.length})` },
          ]}
        />
      </div>

      <div className="mio-scroll-hidden min-h-0 flex-1 overflow-y-auto p-4">
        {pane === "feed" ? (
          telemetry.feed.length === 0 ? (
            <EmptyState className="h-full py-10" />
          ) : (
            <div className="flex flex-col gap-1.5">
              {telemetry.feed.map((item, idx) => (
                <div
                  key={`${item.seq}-${idx}`}
                  className="rounded-[10px] border border-[var(--mio-border)]/65 bg-[var(--mio-surface-container)]/45 px-3 py-2 text-[12px]"
                >
                  <div className="flex items-center justify-between gap-2">
                    <span className="font-mono text-[11px] font-semibold text-[var(--mio-accent)]">
                      {item.type}
                    </span>
                    <span className="font-mono text-[10.5px] text-[var(--mio-text-muted)]">
                      {fmtTime(item.ts)}
                    </span>
                  </div>
                  <div className="mt-0.5 text-[var(--mio-text)]">{item.summary}</div>
                </div>
              ))}
            </div>
          )
        ) : (
          <div className="flex flex-col gap-3.5 text-[12.5px]">
            {/* 节点实时状态摘要 */}
            <div className="rounded-[12px] border border-[var(--mio-border)]/70 bg-[var(--mio-surface-container)]/50 px-3.5 py-2.5">
              <div className="flex items-center justify-between text-[11.5px] text-[var(--mio-text-muted)]">
                <span>当前摘要 · 累计 {nodeRt.count} 次</span>
                <span className="font-mono">{fmtTime(nodeRt.lastActiveAt)}</span>
              </div>
              <div className="mt-1 font-medium text-[var(--mio-text)]">{nodeRt.summary}</div>
            </div>

            {/* 按模块定制实时内容透视 */}
            {selectedNode === "input" && (
              <div className="flex flex-col gap-2">
                <div className="text-[11.5px] font-medium text-[var(--mio-text-muted)]">
                  最近一条用户输入（排队：{telemetry.pendingQueueCount}）
                </div>
                <div className="rounded-[12px] border border-[var(--mio-border)]/65 bg-[var(--mio-surface)] p-3 text-[12.5px] leading-relaxed text-[var(--mio-text)]">
                  {lastUser ? extractText(lastUser.parts).slice(0, 320) || "（附件消息）" : "暂无"}
                </div>
              </div>
            )}

            {selectedNode === "context" && (
              <div className="flex flex-col gap-2.5">
                {telemetry.liveView?.activity && (
                  <div className="rounded-[10px] border border-[var(--mio-accent)]/40 bg-[var(--mio-accent-soft)]/35 px-3 py-2">
                    <div className="font-mono text-[11px] text-[var(--mio-accent)]">
                      正在执行：{telemetry.liveView.activity.hookId} · {telemetry.liveView.activity.stage}
                    </div>
                    <div className="mt-0.5 text-[var(--mio-text)]">
                      {telemetry.liveView.activity.label}
                    </div>
                  </div>
                )}
                {telemetry.hooks.length > 0 && (
                  <div className="flex flex-col gap-1.5">
                    <div className="text-[11.5px] font-medium text-[var(--mio-text-muted)]">
                      钩子执行记录（{telemetry.hooks.length}）
                    </div>
                    {telemetry.hooks.slice(0, 8).map((h) => (
                      <div
                        key={h.id}
                        className="flex items-center justify-between gap-2 rounded-[10px] border border-[var(--mio-border)]/60 px-3 py-1.5"
                      >
                        <div className="min-w-0">
                          <div className="truncate font-mono text-[11.5px] text-[var(--mio-text)]">
                            {h.hookId} <span className="text-[var(--mio-text-muted)]">[{h.event}]</span>
                          </div>
                          {h.detail && (
                            <div className="truncate text-[11px] text-[var(--mio-text-muted)]">
                              {h.detail}
                            </div>
                          )}
                        </div>
                        <span className="shrink-0 font-mono text-[11px] text-[var(--mio-accent)]">
                          {h.outcome} · {h.durationMs}ms
                        </span>
                      </div>
                    ))}
                  </div>
                )}
                {promptLogs.length > 0 && (
                  <div className="flex flex-col gap-1.5">
                    <div className="text-[11.5px] font-medium text-[var(--mio-text-muted)]">
                      最近 Prompt 组装快照
                    </div>
                    {promptLogs.map((p, idx) => (
                      <div
                        key={p.seq ?? idx}
                        className="flex items-center justify-between rounded-[10px] border border-[var(--mio-border)]/60 px-3 py-1.5 font-mono text-[11px]"
                      >
                        <span>
                          步 #{String(p.payload?.step ?? "?")} · {String(p.payload?.messageCount ?? 0)} 条消息
                        </span>
                        <span className="text-[var(--mio-text-muted)]">
                          {Math.round(Number(p.payload?.bytes ?? 0) / 1024)} KB
                        </span>
                      </div>
                    ))}
                  </div>
                )}
              </div>
            )}

            {selectedNode === "guard" && (
              <div className="flex flex-col gap-2.5">
                <div className="rounded-[10px] border border-[var(--mio-border)]/65 bg-[var(--mio-surface)] px-3 py-2">
                  <div className="text-[11px] text-[var(--mio-text-muted)]">当前权限策略</div>
                  <div className="mt-0.5 font-medium text-[var(--mio-text)]">
                    {PERMISSION_LABELS[telemetry.permissionMode] ?? telemetry.permissionMode}
                  </div>
                </div>
                {telemetry.approvals.length > 0 && (
                  <div className="flex flex-col gap-1.5">
                    <div className="text-[11.5px] font-medium text-[var(--mio-danger)]">
                      待审批工具（{telemetry.approvals.length}）
                    </div>
                    {telemetry.approvals.map((ap) => (
                      <div
                        key={ap.id}
                        className="rounded-[10px] border border-[var(--mio-danger)]/35 bg-[var(--mio-danger-soft)]/50 px-3 py-2"
                      >
                        <div className="font-mono text-[11.5px] font-semibold text-[var(--mio-danger)]">
                          {ap.toolName}
                        </div>
                        <div className="mt-0.5 text-[11.5px] text-[var(--mio-text)]">
                          {ap.displayText}
                        </div>
                      </div>
                    ))}
                  </div>
                )}
                {telemetry.questions.length > 0 && (
                  <div className="flex flex-col gap-1.5">
                    <div className="text-[11.5px] font-medium text-[var(--mio-accent)]">
                      待用户回答（{telemetry.questions.length}）
                    </div>
                    {telemetry.questions.map((q) => (
                      <div
                        key={q.id}
                        className="rounded-[10px] border border-[var(--mio-border)]/70 px-3 py-2 text-[12px]"
                      >
                        {q.question}
                      </div>
                    ))}
                  </div>
                )}
              </div>
            )}

            {selectedNode === "llm" && (
              <div className="flex flex-col gap-2.5">
                <div className="grid grid-cols-2 gap-2">
                  <div className="rounded-[10px] border border-[var(--mio-border)]/65 px-3 py-2">
                    <div className="text-[11px] text-[var(--mio-text-muted)]">当前模型</div>
                    <div className="mt-0.5 truncate font-medium text-[var(--mio-text)]">
                      {activeModel?.name || "未指定"}
                    </div>
                  </div>
                  <div className="rounded-[10px] border border-[var(--mio-border)]/65 px-3 py-2">
                    <div className="text-[11px] text-[var(--mio-text-muted)]">实时速率 / 首字</div>
                    <div className="mt-0.5 font-mono text-[12px] text-[var(--mio-text)]">
                      {(() => {
                        const st = telemetry.liveStats;
                        const cTok = telemetry.liveUsage?.completionTokens ?? 0;
                        const tps =
                          st?.modelTimeMs && st.modelTimeMs > 0 && cTok > 0
                            ? cTok / (st.modelTimeMs / 1000)
                            : 0;
                        const ttftMs =
                          st?.ttftSumMs && st.ttftCount && st.ttftCount > 0
                            ? st.ttftSumMs / st.ttftCount
                            : 0;
                        return (
                          <>
                            {tps > 0 ? `${tps.toFixed(1)} tok/s` : "—"}
                            {ttftMs > 0 ? ` · ${(ttftMs / 1000).toFixed(2)}s` : ""}
                          </>
                        );
                      })()}
                    </div>
                  </div>
                </div>
                {telemetry.liveView?.retry && (
                  <div className="rounded-[10px] border border-[var(--mio-danger)]/35 bg-[var(--mio-danger-soft)]/45 px-3 py-2 text-[11.5px] text-[var(--mio-danger)]">
                    重试 {telemetry.liveView.retry.attempt}/{telemetry.liveView.retry.maxAttempts}：
                    {telemetry.liveView.retry.reason}
                  </div>
                )}
                <div className="text-[11.5px] font-medium text-[var(--mio-text-muted)]">
                  {liveReply ? "实时输出流预览" : "最近一轮输出摘要"}
                </div>
                <div className="mio-slot-code-block max-h-[160px] overflow-y-auto rounded-[12px] p-3 font-mono text-[11.5px] leading-relaxed whitespace-pre-wrap text-[var(--mio-text)]">
                  {extractText(liveOrLastParts).slice(-480) || "暂无输出"}
                </div>
              </div>
            )}

            {selectedNode === "tools" && (
              <div className="flex flex-col gap-2.5">
                {telemetry.todos.length > 0 && (
                  <div className="flex flex-col gap-1">
                    <div className="text-[11.5px] font-medium text-[var(--mio-text-muted)]">
                      任务清单（{telemetry.todos.length}）
                    </div>
                    {telemetry.todos.map((t, i) => {
                      const done = Boolean(t.completed || t.status === "completed" || t.status === "DONE");
                      return (
                        <div
                          key={t.id ?? i}
                          className="flex items-center gap-2 rounded-[8px] border border-[var(--mio-border)]/55 px-2.5 py-1 text-[12px]"
                        >
                          <span
                            className={`h-2 w-2 shrink-0 rounded-full ${
                              done ? "bg-[var(--mio-success)]" : "bg-[var(--mio-accent)]"
                            }`}
                          />
                          <span className={done ? "line-through opacity-60" : ""}>
                            {t.content || t.text || t.title || "任务项"}
                          </span>
                        </div>
                      );
                    })}
                  </div>
                )}
              </div>
            )}

            {selectedNode === "subagent" && (
              <div className="flex flex-col gap-2">
                {subagents.length > 0 && (
                  <div className="flex flex-col gap-1.5">
                    <div className="text-[11.5px] font-medium text-[var(--mio-text-muted)]">
                      子代理会话（{subagents.length}）
                    </div>
                    {subagents.map((sa) => (
                      <button
                        key={sa.id}
                        type="button"
                        onClick={() => onOpenSubagent(sa.id)}
                        className="mio-tactile flex w-full cursor-pointer items-center justify-between rounded-[10px] border border-[var(--mio-border)]/65 bg-[var(--mio-surface)] px-3 py-2 text-left"
                      >
                        <span className="truncate font-medium text-[var(--mio-text)]">
                          {sa.title || "子代理"}
                        </span>
                        <span className="shrink-0 font-mono text-[11px] text-[var(--mio-accent)]">
                          进入 →
                        </span>
                      </button>
                    ))}
                  </div>
                )}
                {jobs.length > 0 && (
                  <div className="flex flex-col gap-1.5">
                    <div className="text-[11.5px] font-medium text-[var(--mio-text-muted)]">
                      后台作业（{jobs.length}）
                    </div>
                    {jobs.slice(0, 6).map((j) => (
                      <div
                        key={j.id}
                        className="flex items-center justify-between rounded-[10px] border border-[var(--mio-border)]/65 px-3 py-1.5 text-[11.5px]"
                      >
                        <span className="truncate font-mono">{j.title || j.command || j.id}</span>
                        <span className="shrink-0 rounded-full bg-[var(--mio-surface-container)] px-2 py-0.5 font-mono text-[10.5px] text-[var(--mio-text-muted)]">
                          {j.state}
                        </span>
                      </div>
                    ))}
                  </div>
                )}
                {subagents.length === 0 && jobs.length === 0 && (
                  <EmptyState label="暂无子代理或后台作业" className="py-6" />
                )}
              </div>
            )}

            {selectedNode === "storage" && (
              <div className="grid grid-cols-2 gap-2">
                <div className="rounded-[10px] border border-[var(--mio-border)]/65 px-3 py-2">
                  <div className="text-[11px] text-[var(--mio-text-muted)]">已落库消息</div>
                  <div className="mt-0.5 font-mono text-[18px] font-semibold text-[var(--mio-text)]">
                    {messages.length}
                  </div>
                </div>
                <div className="rounded-[10px] border border-[var(--mio-border)]/65 px-3 py-2">
                  <div className="text-[11px] text-[var(--mio-text-muted)]">日志事件数</div>
                  <div className="mt-0.5 font-mono text-[18px] font-semibold text-[var(--mio-text)]">
                    {logs.length}
                  </div>
                </div>
              </div>
            )}

            {/* 该节点最近事件明细 */}
            {nodeRt.events.length > 0 && (
              <div className="flex flex-col gap-1.5">
                <div className="text-[11.5px] font-medium text-[var(--mio-text-muted)]">
                  模块活动记录
                </div>
                {nodeRt.events.slice(0, 10).map((ev) => (
                  <div
                    key={ev.id}
                    className="rounded-[10px] border border-[var(--mio-border)]/60 bg-[var(--mio-surface)] px-3 py-2"
                  >
                    <div className="flex items-center justify-between gap-2 text-[11.5px]">
                      <span className="truncate font-medium text-[var(--mio-text)]">{ev.title}</span>
                      <span className="shrink-0 font-mono text-[10.5px] text-[var(--mio-text-muted)]">
                        {ev.durationMs !== undefined ? `${ev.durationMs}ms · ` : ""}
                        {fmtTime(ev.ts)}
                      </span>
                    </div>
                    {ev.detail && (
                      <div className="mt-0.5 line-clamp-2 font-mono text-[11px] text-[var(--mio-text-muted)]">
                        {ev.detail}
                      </div>
                    )}
                  </div>
                ))}
              </div>
            )}
          </div>
        )}
      </div>
    </EntityCard>
  );
}
