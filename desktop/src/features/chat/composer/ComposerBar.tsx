import { useEffect, useRef, useState } from "react";
import type { ModelInfo } from "@/api/types";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { Popover } from "@/designsystem/components/Popover";
import { AppIcons } from "@/designsystem/icons/AppIcons";

export type ThinkingLevel = "off" | "low" | "medium" | "high";

interface ComposerBarProps {
  models: ModelInfo[];
  selectedModelId: string;
  thinkingLevel: ThinkingLevel;
  generating: boolean;
  disabled: boolean;
  onSelectModel: (modelId: string) => void;
  onSelectThinking: (level: ThinkingLevel) => void;
  onSend: (text: string) => Promise<void>;
  onStop: () => Promise<void>;
}

const THINKING_LEVELS: { id: ThinkingLevel; label: string }[] = [
  { id: "off", label: "关闭" },
  { id: "low", label: "低" },
  { id: "medium", label: "中" },
  { id: "high", label: "高" },
];

/**
 * 悬浮大圆角输入舱（还原安卓 Mio 模型/思考胶囊 + 彻底淘汰原生 `<select>`）。
 */
export function ComposerBar({
  models,
  selectedModelId,
  thinkingLevel,
  generating,
  disabled,
  onSelectModel,
  onSelectThinking,
  onSend,
  onStop,
}: ComposerBarProps) {
  const [draft, setDraft] = useState("");
  const [modelPopoverOpen, setModelPopoverOpen] = useState(false);
  const textareaRef = useRef<HTMLTextAreaElement>(null);

  const chatModels = models.filter((m) => m.type === "CHAT");
  const modelList = chatModels.length > 0 ? chatModels : models;
  const activeModel = modelList.find((m) => m.id === selectedModelId) ?? modelList[0] ?? null;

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
    <div className="pointer-events-none relative z-20 shrink-0 px-6 pb-5 pt-2">
      <div className="mio-glass pointer-events-auto mx-auto w-full max-w-[820px] rounded-[24px] p-3.5 transition-shadow focus-within:ring-2 focus-within:ring-[var(--mio-accent)]/25">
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
          placeholder={disabled ? "连接节点或点右上角「离线预览」开始…" : "输入消息…"}
          className="max-h-[190px] w-full resize-none border-0 bg-transparent px-1.5 text-[14.5px] leading-relaxed text-[var(--mio-text)] outline-none placeholder:text-[var(--mio-text-muted)]/75 disabled:cursor-not-allowed"
        />

        <div className="mt-2.5 flex select-none items-center justify-between gap-3">
          {/* 左侧：自绘模型 & 思考档位双功能胶囊（单击弹出毛玻璃面板） */}
          <div className="relative flex items-center gap-1.5">
            <button
              type="button"
              onClick={() => setModelPopoverOpen((v) => !v)}
              className="mio-tactile inline-flex h-8 max-w-[280px] cursor-pointer items-center gap-1.5 rounded-full border border-[var(--mio-border)]/80 bg-[var(--mio-surface-container)]/80 px-3 text-[12px] text-[var(--mio-text)] shadow-[var(--mio-highlight-top)] hover:bg-[var(--mio-surface-hover)]"
            >
              <AppIcons.Model className="h-3.5 w-3.5 shrink-0 text-[var(--mio-accent)]" />
              <span className="truncate font-medium">
                {activeModel ? activeModel.name || activeModel.wireId : "暂无模型"}
              </span>
              {thinkingLevel !== "off" && (
                <span className="shrink-0 rounded-full bg-[var(--mio-accent-soft)] px-1.5 py-0.5 text-[10.5px] font-medium text-[var(--mio-accent-soft-fg)]">
                  思考·{THINKING_LEVELS.find((l) => l.id === thinkingLevel)?.label}
                </span>
              )}
              <AppIcons.ChevronDown className="h-3 w-3 shrink-0 opacity-65" />
            </button>

            <Popover
              open={modelPopoverOpen}
              onClose={() => setModelPopoverOpen(false)}
              align="left"
              side="top"
              widthClass="w-[300px]"
            >
              <div className="flex flex-col gap-2.5 p-1">
                {/* 思考档位物理滑槽 */}
                <div className="flex flex-col gap-1">
                  <div className="flex items-center gap-1.5 px-1 text-[11.5px] font-medium text-[var(--mio-text-muted)]">
                    <AppIcons.Thinking className="h-3.5 w-3.5 text-[var(--mio-accent)]" />
                    <span>思考档位</span>
                  </div>
                  <div
                    style={{ boxShadow: "var(--mio-shadow-inset)" }}
                    className="grid grid-cols-4 rounded-[10px] bg-[var(--mio-surface-container)] p-0.5"
                  >
                    {THINKING_LEVELS.map((lvl) => {
                      const active = thinkingLevel === lvl.id;
                      return (
                        <button
                          key={lvl.id}
                          type="button"
                          onClick={() => onSelectThinking(lvl.id)}
                          className={`mio-tactile h-7 cursor-pointer rounded-[8px] text-[12px] transition-all ${
                            active
                              ? "bg-[var(--mio-surface)] font-medium text-[var(--mio-accent)] shadow-[0_1px_3px_rgba(0,0,0,0.12)]"
                              : "text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]"
                          }`}
                        >
                          {lvl.label}
                        </button>
                      );
                    })}
                  </div>
                </div>

                <div className="h-px bg-[var(--mio-border)]/70" />

                {/* 自绘模型列表 */}
                <div className="flex max-h-[220px] flex-col gap-0.5 overflow-y-auto">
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
                          className={`mio-tactile flex w-full cursor-pointer items-center justify-between gap-2 rounded-[10px] px-2.5 py-2 text-left transition-colors ${
                            selected
                              ? "bg-[var(--mio-accent-soft)]/70 text-[var(--mio-accent-soft-fg)]"
                              : "hover:bg-[var(--mio-surface-hover)]/75"
                          }`}
                        >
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

            <button
              type="button"
              disabled={disabled}
              title="附件（后续版本开放）"
              className="mio-tactile inline-flex h-8 w-8 cursor-pointer items-center justify-center rounded-full text-[var(--mio-text-muted)] transition-colors hover:bg-[var(--mio-surface-hover)] hover:text-[var(--mio-text)] disabled:opacity-40"
            >
              <AppIcons.Attach className="h-4 w-4" />
            </button>
          </div>

          {/* 右侧：立体圆润发送 / 停止实心胶囊 */}
          <div className="flex items-center gap-2">
            {generating ? (
              <button
                type="button"
                onClick={() => void onStop()}
                style={{
                  boxShadow:
                    "inset 0 1px 0 rgba(255,255,255,0.28), 0 3px 10px -2px color-mix(in srgb, var(--mio-danger) 55%, transparent)",
                }}
                className="mio-tactile inline-flex h-8 cursor-pointer items-center gap-1.5 rounded-full bg-[var(--mio-danger)] px-3.5 text-[12.5px] font-medium text-white"
              >
                <AppIcons.Stop className="h-3 w-3 fill-current" />
                <span>停止</span>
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
                className="mio-tactile inline-flex h-8 w-8 cursor-pointer items-center justify-center rounded-full bg-[var(--mio-accent)] text-[var(--mio-accent-fg)] disabled:cursor-default disabled:opacity-35"
                aria-label="发送"
                title="发送 (Enter)"
              >
                <AppIcons.Send className="h-4 w-4 stroke-[2.2]" />
              </button>
            )}
          </div>
        </div>
      </div>
    </div>
  );
}
