import { useState } from "react";
import type { PendingQuestionInfo, ToolApprovalInfo } from "@/api/types";
import { AppIcons, Button, Surface, TextInput } from "@/designsystem";

const LEGACY_BOILERPLATE_WARNING = "此操作将修改工作区或执行宿主机命令，请确认后放行。";
const MAX_COLLAPSED_LINES = 3;
const MAX_COLLAPSED_CHARS = 180;

function resolveApprovalTitle(toolName: string): string {
  switch (toolName) {
    case "workenv_shell":
    case "device_adb_shell":
      return "允许执行命令？";
    case "workenv_write_file":
    case "workenv_edit_file":
    case "workenv_apply_patch":
    case "workenv_move_file":
      return "允许修改文件？";
    case "workenv_delete_file":
      return "允许删除文件？";
    case "agent_run":
      return "允许启动子代理？";
    default:
      return "确认工具操作";
  }
}

interface ApprovalSummary {
  subtitle: string | null;
  preview: string;
  fullText: string;
  expandable: boolean;
  riskWarning: string | null;
}

export function summarizeDesktopApproval(
  toolName: string,
  displayText: string,
  riskWarning?: string | null,
): ApprovalSummary {
  const cleanedWarning =
    riskWarning?.trim() && riskWarning.trim() !== LEGACY_BOILERPLATE_WARNING
      ? riskWarning.trim()
      : null;

  const raw = (displayText || toolName).replace(/\r\n/g, "\n").trim();
  let subtitle: string | null = null;
  let body = raw;

  const dollarSplit = raw.indexOf("\n$ ");
  if (dollarSplit > 0) {
    subtitle = raw.slice(0, dollarSplit).trim() || null;
    body = raw.slice(dollarSplit + 1).trim();
  } else if (raw.startsWith(`${toolName} {`)) {
    const jsonStr = raw.slice(toolName.length + 1).trim();
    try {
      const parsed = JSON.parse(jsonStr) as Record<string, unknown>;
      const pairs = Object.entries(parsed)
        .filter(([, v]) => v !== null && v !== undefined && v !== "")
        .slice(0, 4)
        .map(([k, v]) => {
          const val = typeof v === "string" ? v : JSON.stringify(v);
          return `${k}: ${val.length > 60 ? `${val.slice(0, 60)}…` : val}`;
        });
      if (pairs.length > 0) {
        body = pairs.join("\n");
      }
    } catch {
      // 保持原始文本回退
    }
  }

  const lines = body.split("\n").filter((l) => l.length > 0);
  const fullText = raw;
  const lineCapped = lines.slice(0, MAX_COLLAPSED_LINES).join("\n");
  let preview = lineCapped;
  if (preview.length > MAX_COLLAPSED_CHARS) {
    preview = `${preview.slice(0, MAX_COLLAPSED_CHARS)}…`;
  } else if (lines.length > MAX_COLLAPSED_LINES) {
    preview = `${preview}\n…`;
  }
  const expandable =
    lines.length > MAX_COLLAPSED_LINES ||
    lineCapped.length > MAX_COLLAPSED_CHARS ||
    (body !== raw && fullText.length > preview.length + 8);

  return { subtitle, preview, fullText, expandable, riskWarning: cleanedWarning };
}

interface ChatInteractionDockProps {
  activeSessionId?: string | null;
  subagentTitleMap?: Record<string, string>;
  approvals: ToolApprovalInfo[];
  questions: PendingQuestionInfo[];
  onResolveApproval: (
    requestId: string,
    allow: boolean,
    rememberPattern?: string | null,
  ) => Promise<void>;
  onAnswerQuestion: (questionId: string, answer: string) => Promise<void>;
}

/**
 * 悬浮在输入舱正上方的实时人工交互卡（工具审批 + ask_user_question 提问）：
 * - 与输入舱共享 `--mio-chat-column` 列宽与高度测量，绝不遮挡最后一条消息；
 * - 支持跨会话接收当前父会话旗下子代理的审批与提问请求，并明确标注来源子代理。
 */
export function ChatInteractionDock({
  activeSessionId = null,
  subagentTitleMap = {},
  approvals,
  questions,
  onResolveApproval,
  onAnswerQuestion,
}: ChatInteractionDockProps) {
  const headApproval = approvals[0] ?? null;
  const headQuestion = !headApproval ? (questions[0] ?? null) : null;

  const [busyId, setBusyId] = useState<string | null>(null);
  const [expandedApproval, setExpandedApproval] = useState(false);
  const [selected, setSelected] = useState<string[]>([]);
  const [customAnswer, setCustomAnswer] = useState("");

  const interactionKey = `${headApproval?.id ?? ""}|${headQuestion?.id ?? ""}`;
  const [prevInteractionKey, setPrevInteractionKey] = useState(interactionKey);
  if (prevInteractionKey !== interactionKey) {
    setPrevInteractionKey(interactionKey);
    setSelected([]);
    setCustomAnswer("");
    setExpandedApproval(false);
    setBusyId(null);
  }

  if (!headApproval && !headQuestion) return null;

  if (headApproval) {
    const busy = busyId === headApproval.id;
    const remember = headApproval.rememberOption;
    const summary = summarizeDesktopApproval(
      headApproval.toolName,
      headApproval.displayText,
      headApproval.riskWarning,
    );

    async function decide(allow: boolean, pattern?: string | null) {
      if (busy) return;
      setBusyId(headApproval.id);
      try {
        await onResolveApproval(headApproval.id, allow, pattern);
      } finally {
        setBusyId(null);
      }
    }

    return (
      <Surface slot="float" className="pointer-events-auto mx-auto mb-2.5 w-full max-w-[var(--mio-chat-column)] rounded-[20px] border-[var(--mio-accent)]/35 p-4">
        <div className="flex items-center justify-between gap-2">
          <div className="flex min-w-0 items-center gap-2">
            <span className="flex h-7 w-7 shrink-0 items-center justify-center rounded-full bg-[var(--mio-accent-soft)]/80 text-[var(--mio-accent)]">
              <AppIcons.Terminal className="h-4 w-4" />
            </span>
            <span className="truncate text-[13.5px] font-semibold text-[var(--mio-text)]">
              {resolveApprovalTitle(headApproval.toolName)}
            </span>
            {activeSessionId && headApproval.sessionId && headApproval.sessionId !== activeSessionId && (
              <span className="truncate rounded-full bg-[var(--mio-accent-soft)]/80 px-2 py-0.5 text-[11px] font-medium text-[var(--mio-accent-soft-fg)]">
                来自子代理 · {subagentTitleMap[headApproval.sessionId] || headApproval.sessionId.slice(0, 8)}
              </span>
            )}
            <span className="truncate rounded-full bg-[var(--mio-surface-container)] px-2 py-0.5 font-mono text-[11px] text-[var(--mio-text-muted)]">
              {headApproval.toolName}
            </span>
          </div>
          {approvals.length > 1 && (
            <span className="shrink-0 rounded-full bg-[var(--mio-accent-soft)]/70 px-2 py-0.5 text-[11px] font-medium text-[var(--mio-accent-soft-fg)]">
              待审批 {approvals.length} 项
            </span>
          )}
        </div>

        {summary.subtitle && (
          <div className="mt-1.5 truncate text-[12px] text-[var(--mio-text-muted)]">
            {summary.subtitle}
          </div>
        )}

        {summary.riskWarning && (
          <div className="mt-2 rounded-[10px] border border-[var(--mio-danger)]/35 bg-[var(--mio-danger-soft)]/75 px-3 py-1.5 text-[12px] text-[var(--mio-danger)]">
            {summary.riskWarning}
          </div>
        )}

        <Surface as="pre" slot="inset" className="mio-scroll-hidden m-0 mt-2 max-h-[160px] select-text overflow-auto rounded-[12px] px-3 py-2 font-mono text-[12px] leading-relaxed whitespace-pre-wrap break-all text-[var(--mio-text)]">
          {expandedApproval ? summary.fullText : summary.preview}
        </Surface>

        {summary.expandable && (
          <div className="mt-1 flex justify-end">
            <button
              type="button"
              onClick={() => setExpandedApproval((v) => !v)}
              className="cursor-pointer text-[11.5px] font-medium text-[var(--mio-accent)] hover:underline"
            >
              {expandedApproval ? "收起" : "展开完整内容"}
            </button>
          </div>
        )}

        <div className="mt-3 flex flex-wrap items-center justify-end gap-2">
          <button
            type="button"
            disabled={busy}
            onClick={() => void decide(false, null)}
            className="mio-tactile inline-flex h-8 cursor-pointer items-center rounded-full border border-[var(--mio-border)] px-3.5 text-[12px] font-medium text-[var(--mio-text)] hover:border-[var(--mio-danger)]/50 hover:text-[var(--mio-danger)] disabled:opacity-45"
          >
            拒绝
          </button>
          {remember?.pattern && (
            <Button
              disabled={busy}
              title={remember.label || remember.pattern}
              onClick={() => void decide(true, remember.pattern)}
              variant="secondary"
            >
              <span className="max-w-[200px] truncate">
                {remember.label ? `本会话记住：${remember.label}` : "本会话记住"}
              </span>
            </Button>
          )}
          <Button
            disabled={busy}
            onClick={() => void decide(true, null)}
            variant="primary"
          >
            {busy ? "处理中…" : "允许本次"}
          </Button>
        </div>
      </Surface>
    );
  }

  if (headQuestion) {
    const busy = busyId === headQuestion.id;
    const options = headQuestion.options ?? [];
    const multi = Boolean(headQuestion.multiSelect);

    async function submitAnswer(text: string) {
      const cleaned = text.trim();
      if (!cleaned || busy || !headQuestion) return;
      setBusyId(headQuestion.id);
      try {
        await onAnswerQuestion(headQuestion.id, cleaned);
      } finally {
        setBusyId(null);
      }
    }

    const trimmedCustom = customAnswer.trim();
    const effectiveSubmit = multi
      ? [...selected, trimmedCustom].filter(Boolean).join("、")
      : trimmedCustom;

    return (
      <Surface slot="float" className="pointer-events-auto mx-auto mb-2.5 w-full max-w-[var(--mio-chat-column)] rounded-[20px] border-[var(--mio-accent)]/35 p-4">
        <div className="flex items-center justify-between gap-2">
          <div className="flex min-w-0 items-center gap-2">
            <span className="flex h-7 w-7 shrink-0 items-center justify-center rounded-full bg-[var(--mio-accent-soft)]/80 text-[var(--mio-accent)]">
              <AppIcons.Chat className="h-4 w-4" />
            </span>
            <span className="truncate text-[13.5px] font-semibold text-[var(--mio-text)]">
              {headQuestion.header?.trim() || "助手向你提问"}
            </span>
            {activeSessionId && headQuestion.sessionId && headQuestion.sessionId !== activeSessionId && (
              <span className="truncate rounded-full bg-[var(--mio-accent-soft)]/80 px-2 py-0.5 text-[11px] font-medium text-[var(--mio-accent-soft-fg)]">
                来自子代理 · {subagentTitleMap[headQuestion.sessionId] || headQuestion.sessionId.slice(0, 8)}
              </span>
            )}
            {multi && (
              <span className="rounded-full bg-[var(--mio-surface-container)] px-2 py-0.5 text-[10.5px] text-[var(--mio-text-muted)]">
                可多选
              </span>
            )}
          </div>
          {questions.length > 1 && (
            <span className="shrink-0 rounded-full bg-[var(--mio-accent-soft)]/70 px-2 py-0.5 text-[11px] font-medium text-[var(--mio-accent-soft-fg)]">
              待回答 {questions.length} 项
            </span>
          )}
        </div>

        <div className="mt-2 select-text text-[13px] leading-relaxed text-[var(--mio-text)]">
          {headQuestion.question}
        </div>

        {options.length > 0 && (
          <div className="mt-2.5 flex flex-wrap gap-2">
            {options.map((opt) => {
              const picked = selected.includes(opt.label);
              return (
                <button
                  key={opt.label}
                  type="button"
                  disabled={busy}
                  onClick={() => {
                    if (multi) {
                      setSelected((prev) =>
                        prev.includes(opt.label)
                          ? prev.filter((x) => x !== opt.label)
                          : [...prev, opt.label],
                      );
                    } else {
                      void submitAnswer(opt.label);
                    }
                  }}
                  className={`mio-pressable flex max-w-full cursor-pointer flex-col items-start rounded-[12px] border px-3 py-1.5 text-left transition-colors disabled:opacity-45 ${
                    picked
                      ? "border-[var(--mio-accent)]/65 bg-[var(--mio-accent-soft)]/70 text-[var(--mio-accent-soft-fg)]"
                      : "border-[var(--mio-border)]/80 bg-[var(--mio-surface-container)]/50 text-[var(--mio-text)]"
                  }`}
                >
                  <span className="text-[12.5px] font-medium">{opt.label}</span>
                  {opt.description && (
                    <span className="mt-0.5 text-[11px] text-[var(--mio-text-muted)]">
                      {opt.description}
                    </span>
                  )}
                </button>
              );
            })}
          </div>
        )}

        <div className="mt-3 flex items-center gap-2">
          <TextInput
            type="text"
            value={customAnswer}
            disabled={busy}
            onChange={(e) => setCustomAnswer(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === "Enter" && !e.nativeEvent.isComposing) {
                e.preventDefault();
                void submitAnswer(effectiveSubmit);
              }
            }}
            placeholder={
              options.length > 0 ? "或输入自定义回答…" : "输入你的回答，按 Enter 提交…"
            }
            className="flex-1"
          />
          <Button
            disabled={busy || !effectiveSubmit}
            onClick={() => void submitAnswer(effectiveSubmit)}
            variant="primary"
          >
            {busy ? "提交中…" : "提交"}
          </Button>
        </div>
      </Surface>
    );
  }

  return null;
}
