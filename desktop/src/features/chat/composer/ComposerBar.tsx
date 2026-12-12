import { useEffect, useRef, useState } from "react";
import type {
  ModelInfo,
  PendingQuestionInfo,
  ThinkingLevelItem,
  ToolApprovalInfo,
} from "@/api/types";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { Popover } from "@/designsystem/components/Popover";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { ModelBrandIcon } from "@/designsystem/icons/ModelBrandIcon";
import { ChatInteractionDock } from "./ChatInteractionDock";

interface ComposerBarProps {
  models: ModelInfo[];
  selectedModelId: string;
  thinkingLevels: ThinkingLevelItem[];
  thinkingIndex: number;
  generating: boolean;
  disabled: boolean;
  approvals?: ToolApprovalInfo[];
  questions?: PendingQuestionInfo[];
  onHeightChange?: (height: number) => void;
  onSelectModel: (modelId: string) => void;
  onSelectThinking: (index: number) => void;
  onSend: (text: string) => Promise<void>;
  onStop: () => Promise<void>;
  onResolveApproval?: (
    requestId: string,
    allow: boolean,
    rememberPattern?: string | null,
  ) => Promise<void>;
  onAnswerQuestion?: (questionId: string, answer: string) => Promise<void>;
}

/**
 * 悬浮大圆角输入舱（对齐安卓 Mio：左下仅保留一枚干净模型图标按钮，右下发送/停止）。
 */
export function ComposerBar({
  models,
  selectedModelId,
  thinkingLevels,
  thinkingIndex,
  generating,
  disabled,
  approvals = [],
  questions = [],
  onHeightChange,
  onSelectModel,
  onSelectThinking,
  onSend,
  onStop,
  onResolveApproval,
  onAnswerQuestion,
}: ComposerBarProps) {
  const [draft, setDraft] = useState("");
  const [modelPopoverOpen, setModelPopoverOpen] = useState(false);
  const textareaRef = useRef<HTMLTextAreaElement>(null);
  const wrapperRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    const el = wrapperRef.current;
    if (!el || !onHeightChange) return;
    const notify = () => {
      const h = Math.ceil(el.getBoundingClientRect().height);
      if (h > 0) onHeightChange(h);
    };
    notify();
    if (typeof ResizeObserver === "undefined") return;
    const ro = new ResizeObserver(notify);
    ro.observe(el);
    return () => ro.disconnect();
  }, [onHeightChange]);

  const chatModels = models.filter((m) => m.type === "CHAT");
  const modelList = chatModels.length > 0 ? chatModels : models;
  // 严格真实反映 selectedModelId，未选时不伪装选中第一项
  const activeModel = modelList.find((m) => m.id === selectedModelId) ?? null;

  useEffect(() => {
    const el = textareaRef.current;
    if (!el) return;
    el.style.height = "auto";
    el.style.height = `${Math.min(el.scrollHeight, 190)}px`;
  }, [draft]);

  async function submit() {
    const text = draft.trim();
    if (!text || disabled) return;
    setDraft("");
    await onSend(text);
  }

  return (
    <div
      ref={wrapperRef}
      className="pointer-events-none absolute inset-x-0 bottom-0 z-20 px-4 pb-4 pt-2 sm:px-6 sm:pb-5"
    >
      {onResolveApproval && onAnswerQuestion && (
        <ChatInteractionDock
          approvals={approvals}
          questions={questions}
          onResolveApproval={onResolveApproval}
          onAnswerQuestion={onAnswerQuestion}
        />
      )}
      <div className="mio-slot-float pointer-events-auto mx-auto w-full max-w-[var(--mio-chat-column)] rounded-[24px] p-3.5 transition-shadow focus-within:ring-2 focus-within:ring-[var(--mio-accent)]/25">
        <textarea
          ref={textareaRef}
          rows={1}
          value={draft}
          disabled={disabled}
          onChange={(e) => setDraft(e.target.value)}
          onKeyDown={(e) => {
            if (e.key === "Enter" && !e.shiftKey && !e.nativeEvent.isComposing) {
              e.preventDefault();
              void submit();
            }
          }}
          placeholder="输入消息…"
          className="max-h-[190px] w-full resize-none border-0 bg-transparent px-1.5 text-[14.5px] leading-relaxed text-[var(--mio-text)] outline-none placeholder:text-[var(--mio-text-muted)]/75 disabled:cursor-not-allowed"
        />

        <div className="mt-2.5 flex select-none items-center justify-between gap-3">
          {/* 左侧：仅一枚极简模型品牌图标按钮 */}
          <div className="relative flex items-center">
            <button
              type="button"
              onClick={() => setModelPopoverOpen((v) => !v)}
              aria-label={activeModel ? `切换模型（${activeModel.name || activeModel.wireId}）` : "选择模型"}
              title={activeModel ? activeModel.name || activeModel.wireId : "选择模型"}
              className="mio-tactile inline-flex h-[38px] w-[38px] cursor-pointer items-center justify-center rounded-full bg-[var(--mio-surface-elevated)]/90 text-[var(--mio-text)] transition-colors"
            >
              <ModelBrandIcon
                wireId={activeModel?.wireId}
                name={activeModel?.name}
                className="h-[22px] w-[22px]"
              />
            </button>

            <Popover
              open={modelPopoverOpen}
              onClose={() => setModelPopoverOpen(false)}
              align="left"
              side="top"
              widthClass="w-[min(300px,calc(100vw-48px))]"
            >
              <div className="flex flex-col gap-2.5 p-1">
                <div className="flex flex-col gap-1">
                  <div className="flex items-center gap-1.5 px-1 text-[11.5px] font-medium text-[var(--mio-text-muted)]">
                    <AppIcons.Thinking className="h-3.5 w-3.5 text-[var(--mio-accent)]" />
                    <span>思考档位</span>
                  </div>
                  <div
                    style={{
                      boxShadow: "var(--mio-shadow-inset)",
                      gridTemplateColumns: `repeat(${Math.max(1, thinkingLevels.length)}, minmax(0, 1fr))`,
                    }}
                    className="grid rounded-[10px] bg-[var(--mio-surface-container)] p-0.5"
                  >
                    {thinkingLevels.map((lvl, idx) => {
                      const active = thinkingIndex === idx;
                      return (
                        <button
                          key={`${lvl.label}-${idx}`}
                          type="button"
                          onClick={() => onSelectThinking(idx)}
                          className={`mio-tactile h-7 cursor-pointer rounded-[8px] text-[11.5px] transition-all ${
                            active
                              ? "bg-[var(--mio-surface)] font-medium text-[var(--mio-accent)] shadow-[0_1px_3px_rgba(0,0,0,0.12)]"
                              : "text-[var(--mio-text-muted)]"
                          }`}
                        >
                          {lvl.label}
                        </button>
                      );
                    })}
                  </div>
                </div>

                <div className="h-px bg-[var(--mio-border)]/70" />

                <div className="mio-scroll-hidden flex max-h-[220px] flex-col gap-0.5 overflow-y-auto">
                  <div className="px-1 pb-0.5 text-[11.5px] font-medium text-[var(--mio-text-muted)]">
                    切换模型
                  </div>
                  {modelList.length === 0 ? (
                    <EmptyState className="px-2 py-2" />
                  ) : (
                    modelList.map((m) => {
                      const selected = m.id === activeModel?.id;
                      return (
                        <button
                          key={m.id}
                          type="button"
                          onClick={() => {
                            onSelectModel(m.id);
                            setModelPopoverOpen(false);
                          }}
                          className={`mio-pressable flex w-full cursor-pointer items-center justify-between gap-2 rounded-[10px] px-2.5 py-2 text-left transition-colors ${
                            selected
                              ? "bg-[var(--mio-accent-soft)]/70 text-[var(--mio-accent-soft-fg)]"
                              : ""
                          }`}
                        >
                          <div className="flex min-w-0 items-center gap-2">
                            <ModelBrandIcon
                              wireId={m.wireId}
                              name={m.name}
                              className="h-4 w-4 shrink-0"
                            />
                            <div className="min-w-0">
                              <div className="truncate text-[12.5px] font-medium">
                                {m.name || m.wireId}
                              </div>
                              {m.providerName && (
                                <div className="truncate text-[11px] opacity-70">
                                  {m.providerName}
                                </div>
                              )}
                            </div>
                          </div>
                          {selected && (
                            <AppIcons.Copied className="h-4 w-4 shrink-0 text-[var(--mio-accent)]" />
                          )}
                        </button>
                      );
                    })
                  )}
                </div>
              </div>
            </Popover>
          </div>

          {/* 右侧：原版圆钮发送 / 停止 */}
          <div className="flex items-center">
            {generating ? (
              <button
                type="button"
                onClick={() => void onStop()}
                aria-label="停止"
                title="停止 (Esc)"
                className="mio-tactile inline-flex h-[38px] w-[38px] cursor-pointer items-center justify-center rounded-full bg-[var(--mio-danger)] text-[var(--mio-danger-fg)]"
              >
                <AppIcons.Stop className="h-[18px] w-[18px]" />
              </button>
            ) : (
              <button
                type="button"
                disabled={disabled || !draft.trim()}
                onClick={() => void submit()}
                style={{
                  boxShadow:
                    disabled || !draft.trim()
                      ? "none"
                      : "inset 0 1px 0 rgba(255,255,255,0.32), 0 4px 12px -3px color-mix(in srgb, var(--mio-accent) 60%, transparent)",
                }}
                className="mio-tactile inline-flex h-[38px] w-[38px] cursor-pointer items-center justify-center rounded-full bg-[var(--mio-accent)] text-[var(--mio-accent-fg)] disabled:cursor-default disabled:opacity-35"
                aria-label="发送"
                title="发送 (Enter)"
              >
                <AppIcons.Send className="h-5 w-5" />
              </button>
            )}
          </div>
        </div>
      </div>
    </div>
  );
}
