import { useEffect, useRef, useState, type ClipboardEvent } from "react";
import type {
  ChatMessagePart,
  LiveDisplayStats,
  ModelInfo,
  PendingMessageItem,
  PendingQuestionInfo,
  SessionGoalInfo,
  ThinkingLevelItem,
  TodoItemInfo,
  ToolApprovalInfo,
} from "@/api/types";
import { showToast } from "@/designsystem";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { Popover } from "@/designsystem/components/Popover";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { ModelBrandIcon } from "@/designsystem/icons/ModelBrandIcon";
import { useNodeStore } from "@/store/nodeStore";
import { startVoiceRecording, type ActiveVoiceRecorder } from "@/shared/voice/voiceRuntime";
import { ChatInteractionDock } from "./ChatInteractionDock";
import { ChatStatusStrip } from "./ChatStatusStrip";

interface StagedAttachment {
  id: string;
  kind: "image" | "document";
  name: string;
  previewUrl?: string;
  part: ChatMessagePart;
}

interface ComposerBarProps {
  activeSessionId?: string | null;
  subagentTitleMap?: Record<string, string>;
  models: ModelInfo[];
  selectedModelId: string;
  thinkingLevels: ThinkingLevelItem[];
  thinkingIndex: number;
  generating: boolean;
  disabled: boolean;
  approvals?: ToolApprovalInfo[];
  questions?: PendingQuestionInfo[];
  activeGoal?: SessionGoalInfo | null;
  todos?: TodoItemInfo[];
  pendingQueue?: PendingMessageItem[];
  liveStats?: LiveDisplayStats | null;
  onHeightChange?: (height: number) => void;
  onSelectModel: (modelId: string) => void;
  onSelectThinking: (index: number) => void;
  onSend: (text: string, extraParts?: ChatMessagePart[]) => Promise<void>;
  onEnqueue?: (parts: ChatMessagePart[]) => Promise<boolean>;
  onStopAndSendPending?: (pendingId: string) => Promise<void>;
  onPromotePending?: (pendingId: string) => Promise<void>;
  onDeletePending?: (pendingId: string) => Promise<void>;
  onStop: () => Promise<void>;
  onResolveApproval?: (
    requestId: string,
    allow: boolean,
    rememberPattern?: string | null,
  ) => Promise<void>;
  onAnswerQuestion?: (questionId: string, answer: string) => Promise<void>;
}

function readFileAsDataUrl(file: File): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(String(reader.result || ""));
    reader.onerror = () => reject(new Error("读取图片失败"));
    reader.readAsDataURL(file);
  });
}

async function prepareImageDataUrl(file: File): Promise<string> {
  const raw = await readFileAsDataUrl(file);
  if (file.size <= 1_500_000 || file.type === "image/gif") return raw;
  return new Promise((resolve) => {
    const img = new Image();
    img.onload = () => {
      const maxEdge = 1920;
      const scale = Math.min(1, maxEdge / Math.max(img.width, img.height));
      const w = Math.max(1, Math.round(img.width * scale));
      const h = Math.max(1, Math.round(img.height * scale));
      const canvas = document.createElement("canvas");
      canvas.width = w;
      canvas.height = h;
      const ctx = canvas.getContext("2d");
      if (!ctx) {
        resolve(raw);
        return;
      }
      ctx.drawImage(img, 0, 0, w, h);
      resolve(canvas.toDataURL("image/jpeg", 0.88));
    };
    img.onerror = () => resolve(raw);
    img.src = raw;
  });
}

/**
 * 悬浮大圆角输入舱：
 * - 左下保留模型品牌按钮 + 附件上传按钮（支持选图/选文件/Ctrl+V 粘贴截图）；
 * - 生成中支持继续输入排队插话（Enter / 排队钮），并在上方挂接任务进度条、排队队列与审批交互卡。
 */
export function ComposerBar({
  activeSessionId = null,
  subagentTitleMap = {},
  models,
  selectedModelId,
  thinkingLevels,
  thinkingIndex,
  generating,
  disabled,
  approvals = [],
  questions = [],
  activeGoal = null,
  todos = [],
  pendingQueue = [],
  liveStats = null,
  onHeightChange,
  onSelectModel,
  onSelectThinking,
  onSend,
  onEnqueue,
  onStopAndSendPending,
  onPromotePending,
  onDeletePending,
  onStop,
  onResolveApproval,
  onAnswerQuestion,
}: ComposerBarProps) {
  const client = useNodeStore((s) => s.client);
  const [draft, setDraft] = useState("");
  const [attachments, setAttachments] = useState<StagedAttachment[]>([]);
  const [uploadingCount, setUploadingCount] = useState(0);
  const [recording, setRecording] = useState(false);
  const [transcribing, setTranscribing] = useState(false);
  const [modelPopoverOpen, setModelPopoverOpen] = useState(false);
  const recorderRef = useRef<ActiveVoiceRecorder | null>(null);
  const textareaRef = useRef<HTMLTextAreaElement>(null);
  const fileInputRef = useRef<HTMLInputElement>(null);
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
  const activeModel = modelList.find((m) => m.id === selectedModelId) ?? null;

  useEffect(() => {
    const el = textareaRef.current;
    if (!el) return;
    el.style.height = "auto";
    el.style.height = `${Math.min(el.scrollHeight, 190)}px`;
  }, [draft]);

  async function addFiles(files: File[]) {
    if (files.length === 0) return;
    setUploadingCount((c) => c + files.length);
    for (const file of files) {
      try {
        const id = `att-${Date.now()}-${Math.random().toString(36).slice(2, 7)}`;
        if (file.type.startsWith("image/")) {
          const dataUrl = await prepareImageDataUrl(file);
          setAttachments((prev) => [
            ...prev,
            {
              id,
              kind: "image",
              name: file.name || "图片.png",
              previewUrl: dataUrl,
              part: { type: "image", url: dataUrl },
            },
          ]);
        } else {
          if (!client) {
            showToast("请先连接服务器后再上传文档附件", "error");
            continue;
          }
          const stored = await client.uploadAttachmentDocument(file, file.name);
          setAttachments((prev) => [
            ...prev,
            {
              id,
              kind: "document",
              name: stored.name || file.name,
              part: { type: "document", url: stored.url, fileName: stored.name || file.name },
            },
          ]);
        }
      } catch (err) {
        showToast(
          `添加附件失败：${err instanceof Error ? err.message : String(err)}`,
          "error",
        );
      } finally {
        setUploadingCount((c) => Math.max(0, c - 1));
      }
    }
  }

  function handlePaste(e: ClipboardEvent<HTMLTextAreaElement>) {
    const items = Array.from(e.clipboardData?.items ?? []);
    const pastedFiles = items
      .filter((it) => it.kind === "file")
      .map((it) => it.getAsFile())
      .filter((f): f is File => Boolean(f));
    if (pastedFiles.length > 0) {
      e.preventDefault();
      void addFiles(pastedFiles);
    }
  }

  useEffect(() => {
    return () => {
      recorderRef.current?.cancel();
      recorderRef.current = null;
    };
  }, []);

  async function toggleVoiceInput() {
    if (!client || transcribing) return;
    if (recording && recorderRef.current) {
      const rec = recorderRef.current;
      recorderRef.current = null;
      setRecording(false);
      setTranscribing(true);
      try {
        const text = await rec.stopAndTranscribe();
        if (text.trim()) {
          setDraft((prev) => (prev.trim() ? `${prev.trim()} ${text.trim()}` : text.trim()));
        } else {
          showToast("未识别到语音内容", "info");
        }
      } catch (err) {
        showToast(err instanceof Error ? err.message : String(err), "error");
      } finally {
        setTranscribing(false);
      }
      return;
    }
    try {
      const rec = await startVoiceRecording(client);
      recorderRef.current = rec;
      setRecording(true);
    } catch (err) {
      showToast(err instanceof Error ? err.message : String(err), "error");
    }
  }

  const hasContent = Boolean(draft.trim()) || attachments.length > 0;

  async function submit() {
    if (!hasContent || disabled || uploadingCount > 0) return;
    const text = draft.trim();
    const extraParts = attachments.map((a) => a.part);
    if (generating) {
      if (!onEnqueue || !activeSessionId) return;
      const parts: ChatMessagePart[] = [...extraParts];
      if (text) parts.push({ type: "text", content: text });
      setDraft("");
      setAttachments([]);
      const ok = await onEnqueue(parts);
      if (ok) showToast("已加入排队队列", "info");
      return;
    }
    setDraft("");
    setAttachments([]);
    await onSend(text, extraParts);
  }

  return (
    <div
      ref={wrapperRef}
      className="pointer-events-none absolute inset-x-0 bottom-0 z-20 px-4 pb-4 pt-2 sm:px-6 sm:pb-5"
    >
      {onStopAndSendPending && onPromotePending && onDeletePending && (
        <ChatStatusStrip
          generating={generating}
          activeGoal={activeGoal}
          todos={todos}
          pendingQueue={pendingQueue}
          liveStats={liveStats}
          onStopAndSendPending={onStopAndSendPending}
          onPromotePending={onPromotePending}
          onDeletePending={onDeletePending}
        />
      )}

      {onResolveApproval && onAnswerQuestion && (
        <ChatInteractionDock
          activeSessionId={activeSessionId}
          subagentTitleMap={subagentTitleMap}
          approvals={approvals}
          questions={questions}
          onResolveApproval={onResolveApproval}
          onAnswerQuestion={onAnswerQuestion}
        />
      )}

      <div className="mio-slot-float pointer-events-auto mx-auto w-full max-w-[var(--mio-chat-column)] rounded-[24px] p-3.5 transition-shadow focus-within:ring-2 focus-within:ring-[var(--mio-accent)]/25">
        {(attachments.length > 0 || uploadingCount > 0) && (
          <div className="mb-2 flex flex-wrap items-center gap-2 px-1">
            {attachments.map((att) => (
              <div
                key={att.id}
                className="mio-slot-inset flex items-center gap-1.5 rounded-[12px] py-1 pl-1.5 pr-2 text-[12px]"
              >
                {att.kind === "image" && att.previewUrl ? (
                  <img
                    src={att.previewUrl}
                    alt={att.name}
                    className="h-7 w-7 rounded-[8px] object-cover"
                  />
                ) : (
                  <span className="inline-flex h-7 w-7 items-center justify-center rounded-[8px] bg-[var(--mio-accent-soft)]/70 text-[var(--mio-accent)]">
                    <AppIcons.Code className="h-4 w-4" />
                  </span>
                )}
                <span className="max-w-[140px] truncate text-[var(--mio-text)]">{att.name}</span>
                <button
                  type="button"
                  aria-label={`移除 ${att.name}`}
                  onClick={() => setAttachments((prev) => prev.filter((x) => x.id !== att.id))}
                  className="mio-tactile ml-0.5 inline-flex h-5 w-5 cursor-pointer items-center justify-center rounded-full text-[var(--mio-text-muted)]"
                >
                  <AppIcons.Close className="h-3 w-3" />
                </button>
              </div>
            ))}
            {uploadingCount > 0 && (
              <span className="inline-flex items-center gap-1.5 text-[11.5px] text-[var(--mio-text-muted)]">
                <AppIcons.Loading className="h-3.5 w-3.5 animate-spin text-[var(--mio-accent)]" />
                <span>处理附件中…</span>
              </span>
            )}
          </div>
        )}

        <textarea
          ref={textareaRef}
          rows={1}
          value={draft}
          disabled={disabled}
          onChange={(e) => setDraft(e.target.value)}
          onPaste={handlePaste}
          onKeyDown={(e) => {
            if (e.key === "Enter" && !e.shiftKey && !e.nativeEvent.isComposing) {
              e.preventDefault();
              void submit();
            }
          }}
          placeholder={generating ? "生成中，输入可排队插话…" : "输入消息…（支持粘贴图片）"}
          className="max-h-[190px] w-full resize-none border-0 bg-transparent px-1.5 text-[14.5px] leading-relaxed text-[var(--mio-text)] outline-none placeholder:text-[var(--mio-text-muted)]/75 disabled:cursor-not-allowed"
        />

        <input
          ref={fileInputRef}
          type="file"
          multiple
          className="hidden"
          onChange={(e) => {
            const list = Array.from(e.target.files ?? []);
            e.target.value = "";
            void addFiles(list);
          }}
        />

        <div className="mt-2.5 flex select-none items-center justify-between gap-3">
          <div className="relative flex items-center gap-1.5">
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

            <button
              type="button"
              disabled={disabled}
              onClick={(e) => {
                e.currentTarget.blur();
                fileInputRef.current?.click();
              }}
              aria-label="添加图片或文档附件"
              title="添加图片、MP4 或文档附件"
              className="mio-tactile inline-flex h-[38px] w-[38px] cursor-pointer items-center justify-center rounded-full bg-[var(--mio-surface-elevated)]/90 text-[var(--mio-text-muted)] transition-colors disabled:opacity-40"
            >
              <AppIcons.Attach className="h-[19px] w-[19px]" />
            </button>

            <button
              type="button"
              disabled={disabled || transcribing}
              onClick={() => void toggleVoiceInput()}
              aria-label={recording ? "停止录音并转写" : "语音输入（ASR）"}
              title={recording ? "点击停止并转写文字" : transcribing ? "正在识别语音…" : "语音输入"}
              className={`mio-tactile inline-flex h-[38px] w-[38px] cursor-pointer items-center justify-center rounded-full transition-colors disabled:opacity-40 ${
                recording
                  ? "animate-pulse bg-[var(--mio-danger)] text-[var(--mio-danger-fg)]"
                  : "bg-[var(--mio-surface-elevated)]/90 text-[var(--mio-text-muted)]"
              }`}
            >
              {transcribing ? (
                <AppIcons.Loading className="h-[18px] w-[18px] animate-spin text-[var(--mio-accent)]" />
              ) : recording ? (
                <AppIcons.MicOff className="h-[18px] w-[18px]" />
              ) : (
                <AppIcons.Mic className="h-[18px] w-[18px]" />
              )}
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

          <div className="flex items-center gap-2">
            {generating && hasContent && onEnqueue && activeSessionId && (
              <button
                type="button"
                disabled={disabled || uploadingCount > 0}
                onClick={() => void submit()}
                title="加入排队队列，当前轮结束后自动发送 (Enter)"
                className="mio-tactile inline-flex h-[34px] cursor-pointer items-center gap-1 rounded-full bg-[var(--mio-accent-soft)]/90 px-3 text-[12px] font-medium text-[var(--mio-accent-soft-fg)] disabled:opacity-40"
              >
                <AppIcons.Send className="h-3.5 w-3.5" />
                <span>排队</span>
              </button>
            )}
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
                disabled={disabled || !hasContent || uploadingCount > 0}
                onClick={() => void submit()}
                style={{
                  boxShadow:
                    disabled || !hasContent || uploadingCount > 0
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
