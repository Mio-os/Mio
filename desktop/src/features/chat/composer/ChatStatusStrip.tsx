import { useState } from "react";
import type {
  LiveDisplayStats,
  PendingMessageItem,
  SessionGoalInfo,
  TodoItemInfo,
} from "@/api/types";
import { IconButton } from "@/designsystem/components/IconButton";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { usePreferencesStore } from "@/store/preferencesStore";

interface ChatStatusStripProps {
  generating: boolean;
  activeGoal: SessionGoalInfo | null;
  todos: TodoItemInfo[];
  pendingQueue: PendingMessageItem[];
  liveStats: LiveDisplayStats | null;
  onStopAndSendPending: (pendingId: string) => Promise<void>;
  onPromotePending: (pendingId: string) => Promise<void>;
  onDeletePending: (pendingId: string) => Promise<void>;
}

function isTodoDone(item: TodoItemInfo): boolean {
  if (item.completed) return true;
  const st = (item.status ?? "").toLowerCase();
  return st === "completed" || st === "done";
}

function isTodoInProgress(item: TodoItemInfo): boolean {
  const st = (item.status ?? "").toLowerCase();
  return st === "in_progress" || st === "running" || st === "active";
}

function todoLabel(item: TodoItemInfo): string {
  return (item.text || item.content || item.title || "").trim() || "（未命名待办）";
}

/**
 * 输入舱上方的紧凑运行态信息带：
 * - 长程目标（Goal）+ 可折叠待办进度（Todos）；
 * - 运行中实时 Token 统计；
 * - 运行中排队插话（Pending Queue：支持立刻打断直发 / 优先 / 取消）。
 */
export function ChatStatusStrip({
  generating,
  activeGoal,
  todos,
  pendingQueue,
  liveStats,
  onStopAndSendPending,
  onPromotePending,
  onDeletePending,
}: ChatStatusStripProps) {
  const [todosExpanded, setTodosExpanded] = useState(false);
  const [busyId, setBusyId] = useState<string | null>(null);
  const showTokenStats = usePreferencesStore((s) => s.showTokenStats);

  const doneCount = todos.filter(isTodoDone).length;
  const hasGoal = Boolean(activeGoal && (activeGoal.title || activeGoal.description || activeGoal.status));
  const hasTodos = todos.length > 0;
  const hasStats =
    generating &&
    showTokenStats &&
    liveStats &&
    ((liveStats.usage.promptTokens ?? 0) > 0 || (liveStats.usage.completionTokens ?? 0) > 0);
  const hasQueue = pendingQueue.length > 0;

  if (!hasGoal && !hasTodos && !hasStats && !hasQueue) return null;

  async function runQueueAction(id: string, fn: () => Promise<void>) {
    if (busyId) return;
    setBusyId(id);
    try {
      await fn();
    } finally {
      setBusyId(null);
    }
  }

  return (
    <div className="pointer-events-auto mx-auto mb-2 flex w-full max-w-[var(--mio-chat-column)] flex-col gap-1.5">
      {(hasGoal || hasTodos || hasStats) && (
        <div className="mio-slot-float flex flex-col rounded-[16px] px-3 py-2 text-[12px]">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div className="flex min-w-0 flex-wrap items-center gap-2">
              {hasGoal && activeGoal && (
                <span className="inline-flex min-w-0 items-center gap-1.5 rounded-full bg-[var(--mio-accent-soft)]/70 px-2.5 py-0.5 text-[11.5px] font-medium text-[var(--mio-accent-soft-fg)]">
                  <AppIcons.Goal className="h-3.5 w-3.5 shrink-0 text-[var(--mio-accent)]" />
                  <span className="max-w-[260px] truncate">
                    {activeGoal.title || activeGoal.description || "目标进行中"}
                  </span>
                </span>
              )}

              {hasTodos && (
                <button
                  type="button"
                  onClick={() => setTodosExpanded((v) => !v)}
                  className="mio-tactile inline-flex cursor-pointer items-center gap-1.5 rounded-full bg-[var(--mio-surface-container)]/80 px-2.5 py-0.5 text-[11.5px] font-medium text-[var(--mio-text)]"
                >
                  <AppIcons.Todo className="h-3.5 w-3.5 text-[var(--mio-accent)]" />
                  <span>
                    任务清单 {doneCount}/{todos.length}
                  </span>
                  <AppIcons.ChevronDown
                    className={`h-3 w-3 text-[var(--mio-text-muted)] transition-transform ${
                      todosExpanded ? "rotate-180" : ""
                    }`}
                  />
                </button>
              )}
            </div>

            {hasStats && liveStats && (
              <div className="flex shrink-0 items-center gap-2 font-mono text-[11px] text-[var(--mio-text-muted)]">
                {(liveStats.stats.requestCount ?? 0) > 0 && (
                  <span>第 {liveStats.stats.requestCount} 轮</span>
                )}
                <span>
                  ↑{liveStats.usage.promptTokens ?? 0} ↓{liveStats.usage.completionTokens ?? 0}
                </span>
              </div>
            )}
          </div>

          {hasTodos && todosExpanded && (
            <ul className="mio-scroll-hidden mt-2 flex max-h-[150px] flex-col gap-1 overflow-y-auto border-t border-[var(--mio-border)]/50 pt-2">
              {todos.map((item, idx) => {
                const done = isTodoDone(item);
                const active = isTodoInProgress(item);
                return (
                  <li
                    key={item.id ?? `${idx}-${todoLabel(item)}`}
                    className="flex items-start gap-2 text-[12px] leading-snug"
                  >
                    <span
                      className={`mt-1 h-2 w-2 shrink-0 rounded-full ${
                        done
                          ? "bg-[var(--mio-success)]"
                          : active
                            ? "animate-pulse bg-[var(--mio-accent)]"
                            : "bg-[var(--mio-text-muted)]/45"
                      }`}
                    />
                    <span
                      className={
                        done
                          ? "text-[var(--mio-text-muted)] line-through"
                          : "text-[var(--mio-text)]"
                      }
                    >
                      {todoLabel(item)}
                    </span>
                  </li>
                );
              })}
            </ul>
          )}
        </div>
      )}

      {hasQueue && (
        <div className="mio-slot-float flex flex-col gap-1.5 rounded-[16px] px-3 py-2 text-[12px]">
          <div className="flex items-center justify-between text-[11px] font-medium text-[var(--mio-text-muted)]">
            <span>排队待发（{pendingQueue.length}）· 当前轮完成后自动续发</span>
          </div>
          <div className="flex flex-col gap-1">
            {pendingQueue.map((item, idx) => {
              const label =
                item.preview?.trim() ||
                item.texts?.join(" ").trim() ||
                "（附件消息）";
              const busy = busyId === item.id;
              return (
                <div
                  key={item.id}
                  className="mio-slot-inset flex items-center justify-between gap-2 rounded-[10px] px-2.5 py-1.5"
                >
                  <span className="min-w-0 flex-1 truncate text-[12px] text-[var(--mio-text)]">
                    <span className="mr-1.5 font-mono text-[11px] text-[var(--mio-text-muted)]">
                      #{idx + 1}
                    </span>
                    {label}
                  </span>
                  <div className="flex shrink-0 items-center gap-1">
                    {idx > 0 && (
                      <IconButton
                        label="优先发送"
                        size="sm"
                        disabled={busy}
                        onClick={() =>
                          void runQueueAction(item.id, () => onPromotePending(item.id))
                        }
                      >
                        <AppIcons.Promote className="h-3.5 w-3.5" />
                      </IconButton>
                    )}
                    <button
                      type="button"
                      disabled={busy}
                      onClick={() =>
                        void runQueueAction(item.id, () => onStopAndSendPending(item.id))
                      }
                      className="mio-tactile cursor-pointer rounded-[8px] bg-[var(--mio-accent-soft)]/80 px-2 py-0.5 text-[11px] font-medium text-[var(--mio-accent-soft-fg)] disabled:opacity-45"
                    >
                      打断直发
                    </button>
                    <IconButton
                      label="取消排队"
                      size="sm"
                      danger
                      disabled={busy}
                      onClick={() =>
                        void runQueueAction(item.id, () => onDeletePending(item.id))
                      }
                    >
                      <AppIcons.Close className="h-3.5 w-3.5" />
                    </IconButton>
                  </div>
                </div>
              );
            })}
          </div>
        </div>
      )}
    </div>
  );
}
