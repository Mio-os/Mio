import { useEffect, useRef, useState, type ClipboardEvent } from "react";
import { hasNodeCapability } from "@/api/capabilities";
import type {
  ChatMessagePart,
  LiveViewInfo,
  ModelInfo,
  PendingMessageItem,
  PendingQuestionInfo,
  SessionGoalInfo,
  TodoItemInfo,
  ToolApprovalInfo,
} from "@/api/types";
import {
  AppIcons,
  ImageWithFallback,
  ModelBrandIcon,
  resolveModelBrandAsset,
  showToast,
  Surface,
} from "@/designsystem";
import { useNodeStore } from "@/store/nodeStore";
import { startVoiceRecording, type ActiveVoiceRecorder } from "@/shared";
import { ChatInteractionDock } from "./ChatInteractionDock";
import { ChatStatusStrip } from "./ChatStatusStrip";
import { ComposerAttachMenu } from "./ComposerAttachMenu";
import {
  MAX_ATTACHMENT_UPLOAD_BYTES,
  makeAttachmentId,
  prepareImageDataUrl,
  type StagedAttachment,
} from "./composerAttachments";
import { ComposerModelPopover } from "./ComposerModelPopover";
import { InAppFilesModal } from "./InAppFilesModal";
import { useAutoResizeTextarea } from "./useAutoResizeTextarea";

interface ComposerBarProps {
  activeSessionId?: string | null;
  visible?: boolean;
  subagentTitleMap?: Record<string, string>;
  models: ModelInfo[];
  selectedModelId: string;
  generating: boolean;
  hasLiveParts?: boolean;
  liveView?: LiveViewInfo | null;
  disabled: boolean;
  approvals?: ToolApprovalInfo[];
  questions?: PendingQuestionInfo[];
  activeGoal?: SessionGoalInfo | null;
  todos?: TodoItemInfo[];
  pendingQueue?: PendingMessageItem[];
  onHeightChange?: (height: number) => void;
  onSelectModel: (modelId: string) => void;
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

/**
 * 悬浮大圆角输入舱：
 * - 左下保留模型品牌与思考档位按钮；
 * - 右下紧贴发送/停止左侧排布语音录入（ASR）与 `+` 附件菜单（图库 / 文件 / 应用内，1:1 对齐安卓）；
 * - 生成中支持继续输入排队插话，并在上方挂接任务进度条、排队队列与审批交互卡。
 */
export function ComposerBar({
  activeSessionId = null,
  visible = true,
  subagentTitleMap = {},
  models,
  selectedModelId,
  generating,
  hasLiveParts = false,
  liveView = null,
  disabled,
  approvals = [],
  questions = [],
  activeGoal = null,
  todos = [],
  pendingQueue = [],
  onHeightChange,
  onSelectModel,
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
  const serverInfo = useNodeStore((s) => s.serverInfo);
  const activeNodeId = useNodeStore((s) => s.activeNodeId);
  const voiceSupported = !serverInfo || hasNodeCapability(serverInfo, "voice");
  const [draft, setDraft] = useState("");
  const [attachments, setAttachments] = useState<StagedAttachment[]>([]);
  const [uploadingCount, setUploadingCount] = useState(0);
  const [recording, setRecording] = useState(false);
  const [transcribing, setTranscribing] = useState(false);
  const [modelPopoverOpen, setModelPopoverOpen] = useState(false);
  const [attachMenuOpen, setAttachMenuOpen] = useState(false);
  const [inAppModalOpen, setInAppModalOpen] = useState(false);
  const recorderRef = useRef<ActiveVoiceRecorder | null>(null);
  const textareaRef = useRef<HTMLTextAreaElement>(null);
  const imageInputRef = useRef<HTMLInputElement>(null);
  const fileInputRef = useRef<HTMLInputElement>(null);
  const wrapperRef = useRef<HTMLDivElement>(null);
  const prevNodeIdRef = useRef(activeNodeId);

  // 切换服务器节点时清空草稿、已暂存附件与录音句柄，杜绝跨节点误发旧节点附件引用
  useEffect(() => {
    if (prevNodeIdRef.current === activeNodeId) return;
    prevNodeIdRef.current = activeNodeId;
    recorderRef.current?.cancel();
    recorderRef.current = null;
    setRecording(false);
    setTranscribing(false);
    setDraft("");
    setAttachments([]);
    setUploadingCount(0);
    setModelPopoverOpen(false);
    setAttachMenuOpen(false);
    setInAppModalOpen(false);
  }, [activeNodeId]);

  useEffect(() => {
    if (visible) return;
    setModelPopoverOpen(false);
    setAttachMenuOpen(false);
    setInAppModalOpen(false);
  }, [visible]);

  useEffect(() => {
    const el = wrapperRef.current;
    if (!el || !onHeightChange) return;
    let lastH = 0;
    const notify = () => {
      const h = Math.ceil(el.getBoundingClientRect().height);
      if (h > 0 && h !== lastH) {
        lastH = h;
        onHeightChange(h);
      }
    };
    notify();
    if (typeof ResizeObserver === "undefined") return;
    let rafId = 0;
    const ro = new ResizeObserver(() => {
      if (rafId) return;
      rafId = window.requestAnimationFrame(() => {
        rafId = 0;
        notify();
      });
    });
    ro.observe(el);
    return () => {
      if (rafId) window.cancelAnimationFrame(rafId);
      ro.disconnect();
    };
  }, [onHeightChange]);

  const chatModels = models.filter((m) => m.type === "CHAT");
  const modelList = chatModels.length > 0 ? chatModels : models;
  const activeModel = modelList.find((m) => m.id === selectedModelId) ?? null;
  const hasModelBrandAsset = Boolean(resolveModelBrandAsset(activeModel?.wireId, activeModel?.name));

  useAutoResizeTextarea(textareaRef, draft, 190);

  async function addFiles(files: File[]) {
    if (files.length === 0) return;
    const capturedNodeId = activeNodeId;
    const capturedClient = client;
    setUploadingCount((c) => c + files.length);
    for (const file of files) {
      if (prevNodeIdRef.current !== capturedNodeId) break;
      try {
        const id = makeAttachmentId();
        if (file.type.startsWith("image/")) {
          const dataUrl = await prepareImageDataUrl(file);
          if (prevNodeIdRef.current !== capturedNodeId) break;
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
          if (!capturedClient) {
            showToast("请先连接服务器后再上传文档附件", "error");
            continue;
          }
          if (file.size > MAX_ATTACHMENT_UPLOAD_BYTES) {
            showToast(`「${file.name || "附件"}」超过 40 MB 上限`, "error");
            continue;
          }
          const stored = await capturedClient.uploadAttachmentDocument(file, file.name);
          if (prevNodeIdRef.current !== capturedNodeId) break;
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
        if (prevNodeIdRef.current === capturedNodeId) {
          showToast(
            `添加附件失败：${err instanceof Error ? err.message : String(err)}`,
            "error",
          );
        }
      } finally {
        if (prevNodeIdRef.current === capturedNodeId) {
          setUploadingCount((c) => Math.max(0, c - 1));
        }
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
      return;
    }
    // 1:1 对齐安卓 LargePaste.kt：单次粘贴超 50,000 字符自动转存为待发文档附件
    const pastedText = e.clipboardData?.getData("text/plain") ?? "";
    if (pastedText.length > 50_000) {
      e.preventDefault();
      const stamp = new Date().toISOString().replace(/[:.]/g, "-").slice(0, 19);
      const docFile = new File([pastedText], `pasted-${stamp}.txt`, { type: "text/plain" });
      showToast("超长粘贴已自动转为文档附件", "info");
      void addFiles([docFile]);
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
    const capturedNodeId = activeNodeId;
    if (recording && recorderRef.current) {
      const rec = recorderRef.current;
      recorderRef.current = null;
      setRecording(false);
      setTranscribing(true);
      try {
        const text = await rec.stopAndTranscribe();
        if (prevNodeIdRef.current !== capturedNodeId) return;
        if (text.trim()) {
          setDraft((prev) => (prev.trim() ? `${prev.trim()} ${text.trim()}` : text.trim()));
        } else {
          showToast("未识别到语音内容", "info");
        }
      } catch (err) {
        if (prevNodeIdRef.current === capturedNodeId) {
          showToast(err instanceof Error ? err.message : String(err), "error");
        }
      } finally {
        if (prevNodeIdRef.current === capturedNodeId) setTranscribing(false);
      }
      return;
    }
    try {
      const rec = await startVoiceRecording(client);
      if (prevNodeIdRef.current !== capturedNodeId) {
        rec.cancel();
        return;
      }
      recorderRef.current = rec;
      setRecording(true);
    } catch (err) {
      if (prevNodeIdRef.current === capturedNodeId) {
        showToast(err instanceof Error ? err.message : String(err), "error");
      }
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
          visible={visible}
          generating={generating}
          hasLiveParts={hasLiveParts}
          liveView={liveView}
          activeGoal={activeGoal}
          todos={todos}
          pendingQueue={pendingQueue}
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

      <Surface
        data-chat-composer="true"
        slot="float"
        className="pointer-events-auto mx-auto w-full max-w-[var(--mio-chat-column)] rounded-mio-xl p-3.5 transition-shadow focus-within:ring-2 focus-within:ring-[var(--mio-accent)]/25"
      >
        {(attachments.length > 0 || uploadingCount > 0) && (
          <div className="mb-2 flex flex-wrap items-center gap-2 px-1">
            {attachments.map((att) => (
              <Surface
                key={att.id}
                slot="inset" className="flex items-center gap-1.5 rounded-mio-md py-1 pl-1.5 pr-2 text-mio-sm"
              >
                {att.kind === "image" ? (
                  <ImageWithFallback
                    src={att.previewUrl}
                    alt={att.name}
                    className="h-7 w-7 rounded-mio-sm object-cover"
                    fallback={
                      <span
                        role="img"
                        aria-label="图片预览失败"
                        title="图片加载或解码失败"
                        className="inline-flex h-7 w-7 shrink-0 items-center justify-center rounded-mio-sm border border-[var(--mio-border)]/70 bg-[var(--mio-surface-container)] text-[var(--mio-text-muted)]"
                      >
                        <AppIcons.Image className="h-3.5 w-3.5 opacity-60" />
                      </span>
                    }
                  />
                ) : (
                  <span className="inline-flex h-7 w-7 items-center justify-center rounded-mio-sm bg-[var(--mio-accent-soft)]/70 text-[var(--mio-accent)]">
                    <AppIcons.Code className="h-4 w-4" />
                  </span>
                )}
                <span className="max-w-[140px] truncate text-[var(--mio-text)]">{att.name}</span>
                <button
                  type="button"
                  aria-label={`移除 ${att.name}`}
                  onClick={() => setAttachments((prev) => prev.filter((x) => x.id !== att.id))}
                  className="mio-tactile ml-0.5 inline-flex h-6 w-6 cursor-pointer items-center justify-center rounded-full text-[var(--mio-text-muted)]"
                >
                  <AppIcons.Close className="h-3.5 w-3.5" />
                </button>
              </Surface>
            ))}
            {uploadingCount > 0 && (
              <span className="inline-flex items-center gap-1.5 text-mio-xs text-[var(--mio-text-muted)]">
                <AppIcons.Loading className="h-3.5 w-3.5 animate-spin text-[var(--mio-accent)]" />
                <span>处理附件中…</span>
              </span>
            )}
          </div>
        )}

        <textarea
          ref={textareaRef}
          data-chat-composer="true"
          rows={1}
          value={draft}
          disabled={disabled}
          enterKeyHint={
            typeof window !== "undefined" &&
            typeof window.matchMedia === "function" &&
            window.matchMedia("(pointer: coarse)").matches
              ? "enter"
              : "send"
          }
          onChange={(e) => setDraft(e.target.value)}
          onPaste={handlePaste}
          onKeyDown={(e) => {
            const isTouchSoftKeyboard =
              typeof window !== "undefined" &&
              typeof window.matchMedia === "function" &&
              window.matchMedia("(pointer: coarse)").matches;
            if (e.key === "Enter" && !e.shiftKey && !e.nativeEvent.isComposing) {
              if (isTouchSoftKeyboard) return;
              e.preventDefault();
              void submit();
            }
          }}
          placeholder={
            generating
              ? "生成中，输入可排队插话…"
              : typeof window !== "undefined" &&
                  typeof window.matchMedia === "function" &&
                  window.matchMedia("(pointer: coarse)").matches
                ? "输入消息…"
                : "输入消息…（支持粘贴图片）"
          }
          className="mio-chat-composer-input max-h-[190px] min-h-[24px] w-full resize-none border-0 bg-transparent px-1.5 text-mio-md leading-relaxed text-[var(--mio-text)] outline-none placeholder:text-[var(--mio-text-muted)]/75 disabled:cursor-not-allowed"
        />

        <input
          ref={imageInputRef}
          type="file"
          accept="image/*"
          multiple
          className="hidden"
          onChange={(e) => {
            const list = Array.from(e.target.files ?? []);
            e.target.value = "";
            void addFiles(list);
          }}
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
          {/* 左侧：干净的模型切换入口（未选模型回退提供商模型矢量图标，已选则优先裸显品牌 SVG、无图标时单层浅色圆形首字） */}
          <div className="relative flex items-center gap-1.5">
            <button
              type="button"
              onClick={() => setModelPopoverOpen((v) => !v)}
              data-model-trigger-mode={
                !activeModel
                  ? "unselected-icon"
                  : hasModelBrandAsset
                    ? "bare-brand"
                    : "single-fallback"
              }
              aria-label={activeModel ? `切换模型（${activeModel.name || activeModel.wireId}）` : "选择模型"}
              title={activeModel ? activeModel.name || activeModel.wireId : "选择模型"}
              className={`mio-tactile inline-flex h-mio-control-md w-mio-control-md cursor-pointer items-center justify-center rounded-full transition-colors ${
                !activeModel || hasModelBrandAsset
                  ? "mio-icon-btn text-[var(--mio-text)]"
                  : "bg-[var(--mio-accent-soft)]/85 text-[var(--mio-accent-soft-fg)]"
              }`}
            >
              {!activeModel ? (
                <AppIcons.Model className="h-[22px] w-[22px]" />
              ) : (
                <ModelBrandIcon
                  wireId={activeModel.wireId}
                  name={activeModel.name}
                  bareFallback
                  className={hasModelBrandAsset ? "h-[24px] w-[24px]" : "h-[22px] w-[22px]"}
                />
              )}
            </button>

            <ComposerModelPopover
              open={modelPopoverOpen}
              onClose={() => setModelPopoverOpen(false)}
              modelList={modelList}
              activeModel={activeModel}
              onSelectModel={onSelectModel}
            />
          </div>

          {/* 右侧：语音 + 加号（图库/文件/应用内） + 排队 + 发送/停止 */}
          <div className="flex items-center gap-1.5">
            {generating && hasContent && onEnqueue && activeSessionId && (
              <button
                type="button"
                disabled={disabled || uploadingCount > 0}
                onClick={() => void submit()}
                title="加入排队队列，当前轮结束后自动发送 (Enter)"
                className="mio-tactile inline-flex h-[34px] cursor-pointer items-center gap-1 rounded-full bg-[var(--mio-accent-soft)]/90 px-3 text-mio-sm font-medium text-[var(--mio-accent-soft-fg)] disabled:opacity-40"
              >
                <AppIcons.Send className="h-3.5 w-3.5" />
                <span>排队</span>
              </button>
            )}

            {voiceSupported && (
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
                  <AppIcons.Loading className="h-mio-icon-md w-mio-icon-md animate-spin text-[var(--mio-accent)]" />
                ) : recording ? (
                  <AppIcons.MicOff className="h-mio-icon-md w-mio-icon-md" />
                ) : (
                  <AppIcons.Mic className="h-mio-icon-md w-mio-icon-md" />
                )}
              </button>
            )}

            <ComposerAttachMenu
              disabled={disabled}
              open={attachMenuOpen}
              onToggle={() => setAttachMenuOpen((v) => !v)}
              onClose={() => setAttachMenuOpen(false)}
              onPickImage={() => imageInputRef.current?.click()}
              onPickFile={() => fileInputRef.current?.click()}
              onOpenInApp={() => setInAppModalOpen(true)}
            />
            {generating ? (
              <button
                type="button"
                onClick={() => void onStop()}
                aria-label="停止"
                title="停止 (Esc)"
                className="mio-tactile inline-flex h-[38px] w-[38px] cursor-pointer items-center justify-center rounded-full bg-[var(--mio-danger)] text-[var(--mio-danger-fg)]"
              >
                <AppIcons.Stop className="h-mio-icon-md w-mio-icon-md" />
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
                      : "var(--mio-shadow-accent-btn)",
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
      </Surface>
      <InAppFilesModal
        open={inAppModalOpen}
        onClose={() => setInAppModalOpen(false)}
        onConfirm={(picked) => setAttachments((prev) => [...prev, ...picked])}
      />
    </div>
  );
}
