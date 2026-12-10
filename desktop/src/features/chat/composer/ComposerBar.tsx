import { useEffect, useRef, useState } from "react";
import type { ModelInfo } from "@/api/types";
import { AppIcons } from "@/designsystem/icons/AppIcons";

interface ComposerBarProps {
  models: ModelInfo[];
  selectedModelId: string;
  generating: boolean;
  disabled: boolean;
  onSelectModel: (modelId: string) => void;
  onSend: (text: string) => Promise<void>;
  onStop: () => Promise<void>;
}

export function ComposerBar({
  models,
  selectedModelId,
  generating,
  disabled,
  onSelectModel,
  onSend,
  onStop,
}: ComposerBarProps) {
  const [draft, setDraft] = useState("");
  const textareaRef = useRef<HTMLTextAreaElement>(null);

  const chatModels = models.filter((m) => m.type === "CHAT");
  const modelList = chatModels.length > 0 ? chatModels : models;

  useEffect(() => {
    const el = textareaRef.current;
    if (!el) return;
    el.style.height = "auto";
    el.style.height = `${Math.min(el.scrollHeight, 180)}px`;
  }, [draft]);

  async function submit() {
    const text = draft.trim();
    if (!text || disabled) return;
    setDraft("");
    await onSend(text);
  }

  return (
    <div className="shrink-0 border-t border-[var(--mio-border)] bg-[var(--mio-bg)] px-6 py-3">
      <div className="mx-auto w-full max-w-[840px] rounded-[var(--mio-radius-lg)] border border-[var(--mio-border)] bg-[var(--mio-surface)] p-3 shadow-[0_2px_8px_rgba(0,0,0,0.03)] focus-within:border-[var(--mio-accent)]">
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
          placeholder={disabled ? "请先连接节点或开启离线预览…" : "输入消息（Enter 发送，Shift+Enter 换行）"}
          className="max-h-[180px] w-full resize-none border-0 bg-transparent text-[14px] leading-relaxed text-[var(--mio-text)] outline-none placeholder:text-[var(--mio-text-muted)] disabled:cursor-not-allowed"
        />

        <div className="mt-2 flex select-none items-center justify-between gap-3">
          <div className="flex min-w-0 items-center gap-2">
            <div className="inline-flex max-w-[260px] items-center gap-1.5 rounded-[var(--mio-radius-sm)] border border-[var(--mio-border)] bg-[var(--mio-surface-elevated)] px-2.5 py-1 text-[12px] text-[var(--mio-text)]">
              <AppIcons.Model className="h-3.5 w-3.5 shrink-0 text-[var(--mio-text-muted)]" />
              <select
                value={selectedModelId}
                disabled={modelList.length === 0}
                onChange={(e) => onSelectModel(e.target.value)}
                aria-label="选择模型"
                className="min-w-0 cursor-pointer truncate border-0 bg-transparent text-[12px] text-[var(--mio-text)] outline-none"
              >
                {modelList.length === 0 ? (
                  <option value="">暂无模型</option>
                ) : (
                  modelList.map((m) => (
                    <option key={m.id} value={m.id}>
                      {m.name || m.wireId}
                    </option>
                  ))
                )}
              </select>
            </div>
          </div>

          <div className="flex items-center gap-2">
            {generating ? (
              <button
                type="button"
                onClick={() => void onStop()}
                className="inline-flex h-8 cursor-pointer items-center gap-1.5 rounded-[var(--mio-radius-sm)] bg-[var(--mio-danger)] px-3 text-[12.5px] font-medium text-white transition-opacity hover:opacity-90"
              >
                <AppIcons.Stop className="h-3.5 w-3.5 fill-current" />
                <span>停止</span>
              </button>
            ) : (
              <button
                type="button"
                disabled={disabled || !draft.trim()}
                onClick={() => void submit()}
                className="inline-flex h-8 cursor-pointer items-center gap-1.5 rounded-[var(--mio-radius-sm)] bg-[var(--mio-accent)] px-3 text-[12.5px] font-medium text-[var(--mio-accent-fg)] transition-opacity hover:opacity-90 disabled:cursor-default disabled:opacity-40"
              >
                <AppIcons.Send className="h-3.5 w-3.5" />
                <span>发送</span>
              </button>
            )}
          </div>
        </div>
      </div>
    </div>
  );
}
