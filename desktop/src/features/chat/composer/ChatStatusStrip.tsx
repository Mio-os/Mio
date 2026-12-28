import { formatGoalProgress, normalizeActiveGoal } from "@/api/sessionGoal";
import { AppIcons, Button, IconButton, pushEscapeHandler, Surface, Z_CLASS } from "@/designsystem";
import { useEffect, useRef, useState } from "react";
import type {
  LiveViewInfo,
  PendingMessageItem,
  SessionGoalInfo,
  TodoItemInfo,
} from "@/api/types";

type DetailKind = "goal" | "todos" | "queue";

interface ChatStatusStripProps {
  scopeKey?: string;
  visible?: boolean;
  generating: boolean;
  hasLiveParts: boolean;
  liveView: LiveViewInfo | null;
  activeGoal: SessionGoalInfo | null;
  todos: TodoItemInfo[];
  pendingQueue: PendingMessageItem[];
  onStopAndSendPending: (pendingId: string) => Promise<void>;
  onPromotePending: (pendingId: string) => Promise<void>;
  onDeletePending: (pendingId: string) => Promise<void>;
}

function isTodoDone(item: TodoItemInfo): boolean {
  const st = (item.status ?? "").toLowerCase();
  return st === "completed" || st === "done";
}

function isTodoInProgress(item: TodoItemInfo): boolean {
  const st = (item.status ?? "").toLowerCase();
  return st === "in_progress" || st === "running" || st === "active";
}

function todoLabel(item: TodoItemInfo): string {
  return (item.text ?? "").trim() || "（未命名待办）";
}

function resolveLiveBanner(
  generating: boolean,
  hasLiveParts: boolean,
  liveView: LiveViewInfo | null,
): { tone: "danger" | "accent" | "muted"; label: string } | null {
  if (!generating) return null;
  if (liveView?.retry) {
    const { attempt, maxAttempts, reason } = liveView.retry;
    return {
      tone: "danger",
      label: `正在重试 ${attempt}/${maxAttempts}${reason ? ` · ${reason}` : ""}`,
    };
  }
  const phase = (liveView?.phase ?? "").toUpperCase();
  if (phase === "DOOM_LOOP_TRIPPED") {
    return { tone: "danger", label: "检测到重复无效工具调用，已自动熔断" };
  }
  if (phase === "COMPACTING") {
    return { tone: "accent", label: "正在压缩上下文…" };
  }
  if (liveView?.activity?.label) {
    return { tone: "muted", label: liveView.activity.label };
  }
  if (!hasLiveParts) {
    return { tone: "muted", label: "等待模型响应…" };
  }
  return null;
}

/**
 * 输入舱上方任务胶囊条 + 独立上层悬浮详情卡（1:1 对齐安卓 `ComposerTaskBar.kt` + `GeneratingIndicator.kt`）：
 * - 横向单行紧凑胶囊（运行态提示 / 目标 / 任务清单 / 我的待发），点击在独立上浮层平滑展开，绝不顶跳上方聊天记录。
 */
export function ChatStatusStrip({
  scopeKey = "",
  visible = true,
  generating,
  hasLiveParts,
  liveView,
  activeGoal,
  todos,
  pendingQueue,
  onStopAndSendPending,
  onPromotePending,
  onDeletePending,
}: ChatStatusStripProps) {
  const [openDetail, setOpenDetail] = useState<DetailKind | null>(null);
  const [busyIds, setBusyIds] = useState<ReadonlySet<string>>(() => new Set());
  const opSeqRef = useRef(0);

  useEffect(() => {
    opSeqRef.current += 1;
    setOpenDetail(null);
    setBusyIds(new Set());
    return () => {
      opSeqRef.current += 1;
    };
  }, [scopeKey]);

  const normalizedGoal = normalizeActiveGoal(activeGoal);
  const doneCount = todos.filter(isTodoDone).length;
  const hasGoal = normalizedGoal !== null;
  const hasTodos = todos.length > 0;
  const hasQueue = pendingQueue.length > 0;
  const liveBanner = resolveLiveBanner(generating, hasLiveParts, liveView);

  const effectiveOpenDetail: DetailKind | null =
    (openDetail === "goal" && hasGoal) ||
    (openDetail === "todos" && hasTodos) ||
    (openDetail === "queue" && hasQueue)
      ? openDetail
      : null;

  useEffect(() => {
    if (openDetail !== null && effectiveOpenDetail === null) {
      setOpenDetail(null);
    }
  }, [openDetail, effectiveOpenDetail]);

  useEffect(() => {
    if (!visible && openDetail !== null) {
      setOpenDetail(null);
    }
  }, [visible, openDetail]);

  useEffect(() => {
    if (!visible || effectiveOpenDetail === null) return;
    return pushEscapeHandler(() => setOpenDetail(null));
  }, [visible, effectiveOpenDetail]);

  if (!liveBanner && !hasGoal && !hasTodos && !hasQueue) return null;

  function toggleDetail(kind: DetailKind) {
    setOpenDetail((cur) => (cur === kind ? null : kind));
  }

  async function runQueueAction(id: string, fn: () => Promise<void>) {
    if (busyIds.has(id)) return;
    const seq = opSeqRef.current;
    setBusyIds((prev) => {
      const next = new Set(prev);
      next.add(id);
      return next;
    });
    try {
      await fn();
    } finally {
      if (opSeqRef.current === seq) {
        setBusyIds((prev) => {
          if (!prev.has(id)) return prev;
          const next = new Set(prev);
          next.delete(id);
          return next;
        });
      }
    }
  }

  return (
    <div className="pointer-events-auto relative mx-auto mb-2 w-full max-w-[var(--mio-chat-column)]">
      {/* 独立悬浮详情卡：实底不透明定位在胶囊条上方，零顶起且绝不透出下方消息正文 */}
      {effectiveOpenDetail && (
        <Surface
          slot="float"
          opaque
          role="region"
          aria-label={
            effectiveOpenDetail === "goal"
              ? "长程目标详情"
              : effectiveOpenDetail === "todos"
                ? "任务清单详情"
                : "排队待发详情"
          }
          className={`mio-pop-in absolute bottom-full left-0 right-0 ${Z_CLASS.drawer} mb-2 overflow-hidden rounded-mio-lg p-3 text-mio-sm`}
        >
          <div className="mb-2 flex items-center justify-between gap-2">
            <span className="font-medium text-[var(--mio-text)]">
              {effectiveOpenDetail === "goal"
                ? "长程目标"
                : effectiveOpenDetail === "todos"
                  ? `任务清单（${doneCount}/${todos.length}）`
                  : `排队待发（${pendingQueue.length}）`}
            </span>
            <IconButton label="收起" size="sm" onClick={() => setOpenDetail(null)}>
              <AppIcons.Close className="h-3.5 w-3.5" />
            </IconButton>
          </div>

          {effectiveOpenDetail === "goal" && normalizedGoal && (
            <div className="flex flex-col gap-1 text-mio-sm">
              <div className="font-medium text-[var(--mio-text)]">{normalizedGoal.text}</div>
              <div className="font-mono text-mio-xs text-[var(--mio-accent)]">
                {formatGoalProgress(normalizedGoal)}
              </div>
            </div>
          )}

          {effectiveOpenDetail === "todos" && (
            <ul className="mio-scroll-hidden m-0 flex max-h-[180px] list-none flex-col gap-1.5 overflow-y-auto p-0">
              {todos.map((item, idx) => {
                const done = isTodoDone(item);
                const active = isTodoInProgress(item);
                return (
                  <li
                    key={`${idx}-${todoLabel(item)}`}
                    className="flex items-start gap-2 text-mio-sm leading-snug"
                  >
                    <span
                      className={`mt-1 h-2 w-2 shrink-0 rounded-mio-pill ${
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

          {effectiveOpenDetail === "queue" && (
            <div className="mio-scroll-hidden flex max-h-[180px] flex-col gap-1.5 overflow-y-auto">
              {pendingQueue.map((item, idx) => {
                const label =
                  item.preview?.trim() || item.texts?.join(" ").trim() || "（附件消息）";
                const busy = busyIds.has(item.id);
                return (
                  <Surface
                    key={item.id}
                    slot="inset" className="flex items-center justify-between gap-2 rounded-mio-sm px-2.5 py-1.5"
                  >
                    <span className="min-w-0 flex-1 truncate text-mio-sm text-[var(--mio-text)]">
                      <span className="mr-1.5 font-mono text-mio-xs text-[var(--mio-text-muted)]">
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
                      <Button
                        variant="ghost"
                        size="xs"
                        disabled={busy}
                        onClick={() =>
                          void runQueueAction(item.id, () => onStopAndSendPending(item.id))
                        }
                        className="h-auto rounded-mio-sm bg-[var(--mio-accent-soft)]/80 px-2 py-0.5 text-mio-xs font-medium text-[var(--mio-accent-soft-fg)]"
                      >
                        打断直发
                      </Button>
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
                  </Surface>
                );
              })}
            </div>
          )}
        </Surface>
      )}

      {/* 横向紧凑胶囊条（固定单行高度；实底高对比表面阻断底文透字） */}
      <div className="mio-scroll-hidden flex items-center gap-1.5 overflow-x-auto px-0.5 py-0.5">
        {liveBanner && (
          <Surface
            as="span"
            slot="pill"
            opaque
            className={`mio-pop-in inline-flex shrink-0 items-center gap-1.5 rounded-mio-pill px-2.5 py-1 text-mio-xs font-medium ${
              liveBanner.tone === "danger"
                ? "border-[var(--mio-danger)]/40 text-[var(--mio-danger)]"
                : liveBanner.tone === "accent"
                  ? "text-[var(--mio-accent)]"
                  : "text-[var(--mio-text-muted)]"
            }`}
          >
            <AppIcons.Loading className="h-3.5 w-3.5 shrink-0 animate-spin" />
            <span className="max-w-[240px] truncate">{liveBanner.label}</span>
          </Surface>
        )}

        {hasQueue && (
          <Surface
            as="button"
            type="button"
            slot="pill"
            opaque
            aria-expanded={effectiveOpenDetail === "queue"}
            onClick={() => toggleDetail("queue")}
            className={`mio-tactile inline-flex shrink-0 cursor-pointer items-center gap-1.5 rounded-mio-pill px-2.5 py-1 text-mio-xs font-medium transition-colors ${
              effectiveOpenDetail === "queue"
                ? "border-[var(--mio-accent)]/55 text-[var(--mio-accent)]"
                : "text-[var(--mio-text)]"
            }`}
          >
            <AppIcons.Send className="h-3 w-3 text-[var(--mio-accent)]" />
            <span>我的待发 {pendingQueue.length}</span>
          </Surface>
        )}

        {hasGoal && normalizedGoal && (
          <Surface
            as="button"
            type="button"
            slot="pill"
            opaque
            aria-expanded={effectiveOpenDetail === "goal"}
            onClick={() => toggleDetail("goal")}
            className={`mio-tactile inline-flex shrink-0 cursor-pointer items-center gap-1.5 rounded-mio-pill px-2.5 py-1 text-mio-xs font-medium transition-colors ${
              effectiveOpenDetail === "goal"
                ? "border-[var(--mio-accent)]/55 text-[var(--mio-accent)]"
                : "text-[var(--mio-text)]"
            }`}
          >
            <AppIcons.Goal className="h-3.5 w-3.5 shrink-0 text-[var(--mio-accent)]" />
            <span className="max-w-[160px] truncate">目标 · {normalizedGoal.text}</span>
          </Surface>
        )}

        {hasTodos && (
          <Surface
            as="button"
            type="button"
            slot="pill"
            opaque
            aria-expanded={effectiveOpenDetail === "todos"}
            onClick={() => toggleDetail("todos")}
            className={`mio-tactile inline-flex shrink-0 cursor-pointer items-center gap-1.5 rounded-mio-pill px-2.5 py-1 text-mio-xs font-medium transition-colors ${
              effectiveOpenDetail === "todos"
                ? "border-[var(--mio-accent)]/55 text-[var(--mio-accent)]"
                : "text-[var(--mio-text)]"
            }`}
          >
            <AppIcons.Todo className="h-3.5 w-3.5 text-[var(--mio-accent)]" />
            <span>
              任务清单 {doneCount}/{todos.length}
            </span>
          </Surface>
        )}
      </div>
    </div>
  );
}
