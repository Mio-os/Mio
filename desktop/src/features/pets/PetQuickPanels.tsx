import { AppIcons, Button, IconButton, Surface, TextInput } from "@/designsystem";
import { useEffect, useRef, useState } from "react";
import { hasNodeCapability } from "@/api/capabilities";
import type { MioBackendClient } from "@/api/mioClient";
import { startVoiceRecording, type ActiveVoiceRecorder } from "@/shared";
import { useNodeStore } from "@/store/nodeStore";
import { safeStorageGet, safeStorageSet } from "@/store/safeStorage";
import type { PetAgentMood } from "./core/petBehaviorEngine";
import type { PetTaskSummary } from "./usePetAgentRuntime";

export interface PopupPlacementInput {
  petX: number;
  petY: number;
  petSize: number;
  popupW: number;
  popupH: number;
  viewW: number;
  viewH: number;
  prefer: "above" | "below";
  gap?: number;
  topSafePx?: number;
  bottomSafePx?: number;
}

/**
 * 计算相对于桌宠包围盒 `(petX, petY)` 的防越界弹窗坐标：
 * 自动贴边夹紧左右边界，底部/顶部空间不足时自动翻转方向，彻底消除右下角出生裁切与移动底栏遮挡。
 */
export function computePetPopupPlacement(input: PopupPlacementInput): {
  left: number;
  top: number;
  side: "above" | "below";
} {
  const margin = 12;
  const topEdge = Math.max(margin, input.topSafePx ?? 0);
  const bottomEdge = Math.max(margin, input.bottomSafePx ?? 0);
  const gap = input.gap ?? 8;
  const idealViewportLeft = input.petX + (input.petSize - input.popupW) / 2;
  const maxViewportLeft = Math.max(margin, input.viewW - input.popupW - margin);
  const clampedViewportLeft = Math.max(margin, Math.min(maxViewportLeft, idealViewportLeft));

  const belowTop = input.petY + input.petSize + gap;
  const aboveTop = input.petY - input.popupH - gap;
  const fitsBelow = belowTop + input.popupH <= input.viewH - bottomEdge;
  const fitsAbove = aboveTop >= topEdge;

  let side: "above" | "below" = input.prefer;
  if (input.prefer === "below" && !fitsBelow && fitsAbove) {
    side = "above";
  } else if (input.prefer === "above" && !fitsAbove && fitsBelow) {
    side = "below";
  }

  const rawViewportTop = side === "below" ? belowTop : aboveTop;
  const maxViewportTop = Math.max(topEdge, input.viewH - input.popupH - bottomEdge);
  const clampedViewportTop = Math.max(topEdge, Math.min(maxViewportTop, rawViewportTop));

  return {
    left: Math.round(clampedViewportLeft - input.petX),
    top: Math.round(clampedViewportTop - input.petY),
    side,
  };
}

export function computeAllPetPopupPlacements(
  petX: number,
  petY: number,
  petSize: number,
  viewW: number,
  viewH: number,
  safeInsets?: { topSafePx?: number; bottomSafePx?: number },
) {
  const base = {
    petX,
    petY,
    petSize,
    viewW,
    viewH,
    topSafePx: safeInsets?.topSafePx,
    bottomSafePx: safeInsets?.bottomSafePx,
  };
  const bubble = computePetPopupPlacement({ ...base, popupW: 224, popupH: 48, prefer: "above", gap: 6 });
  const capsule = computePetPopupPlacement({ ...base, popupW: 164, popupH: 40, prefer: "below", gap: 6 });
  const actions = computePetPopupPlacement({
    ...base,
    popupW: 236,
    popupH: 104,
    prefer: capsule.side === "below" ? "below" : "above",
    gap: 50,
  });
  // 与 CSS `w-[var(--mio-popover-w-sm)]`（260px）及 `w-[var(--mio-popover-w-md)]`（300px）严格同源防右溢
  const maxPopW = Math.max(180, viewW - 24);
  const quickInput = computePetPopupPlacement({
    ...base,
    popupW: Math.min(260, maxPopW),
    popupH: 96,
    prefer: "above",
    gap: 8,
  });
  const taskCard = computePetPopupPlacement({
    ...base,
    popupW: Math.min(300, maxPopW),
    popupH: 172,
    prefer: "above",
    gap: 8,
  });
  return { bubble, capsule, actions, quickInput, taskCard };
}

const POS_STORAGE_KEY = "mio.desktop.petPos.v1";

export function loadSavedPetPos(): { x: number; y: number } | null {
  try {
    const raw = safeStorageGet(POS_STORAGE_KEY);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as { x?: unknown; y?: unknown };
    return typeof parsed.x === "number" && typeof parsed.y === "number"
      ? { x: parsed.x, y: parsed.y }
      : null;
  } catch {
    return null;
  }
}

export function savePetPos(x: number, y: number) {
  safeStorageSet(POS_STORAGE_KEY, JSON.stringify({ x: Math.round(x), y: Math.round(y) }));
}

const MOOD_LABELS: Record<PetAgentMood, string> = {
  idle: "待命",
  thinking: "思考中",
  working: "执行中",
  waiting: "待确认",
  done: "已完成",
  error: "出错",
};

interface PetQuickInputPanelProps {
  client: MioBackendClient | null;
  sessionTitle: string;
  position: { left: number; top: number };
  onSend: (text: string) => Promise<string | null>;
  onClose: () => void;
}

/** 桌宠原地快捷输入浮卡（支持回车快发与 ASR 麦克风语音录入）。 */
export function PetQuickInputPanel({
  client,
  sessionTitle,
  position,
  onSend,
  onClose,
}: PetQuickInputPanelProps) {
  const serverInfo = useNodeStore((s) => s.serverInfo);
  const voiceSupported = !serverInfo || hasNodeCapability(serverInfo, "voice");
  const [text, setText] = useState("");
  const [sending, setSending] = useState(false);
  const [recording, setRecording] = useState(false);
  const [transcribing, setTranscribing] = useState(false);
  const [err, setErr] = useState<string | null>(null);
  const inputRef = useRef<HTMLInputElement>(null);
  const recorderRef = useRef<ActiveVoiceRecorder | null>(null);
  const mountedRef = useRef(true);
  const clientRef = useRef(client);
  clientRef.current = client;
  const sendSeqRef = useRef(0);

  useEffect(() => {
    mountedRef.current = true;
    inputRef.current?.focus();
    return () => {
      mountedRef.current = false;
      sendSeqRef.current += 1;
      recorderRef.current?.cancel();
      recorderRef.current = null;
    };
  }, []);

  useEffect(() => {
    sendSeqRef.current += 1;
    recorderRef.current?.cancel();
    recorderRef.current = null;
    setSending(false);
    setRecording(false);
    setTranscribing(false);
  }, [client]);

  async function submit() {
    const clean = text.trim();
    if (!clean || sending) return;
    const capturedClient = client;
    const seq = ++sendSeqRef.current;
    setSending(true);
    setErr(null);
    const errorMsg = await onSend(clean);
    if (!mountedRef.current || clientRef.current !== capturedClient || sendSeqRef.current !== seq) {
      return;
    }
    setSending(false);
    if (errorMsg) {
      setErr(errorMsg);
    } else {
      setText("");
      onClose();
    }
  }

  async function toggleMic() {
    const capturedClient = client;
    if (recording && recorderRef.current) {
      const rec = recorderRef.current;
      recorderRef.current = null;
      setRecording(false);
      setTranscribing(true);
      setErr(null);
      try {
        const recognized = await rec.stopAndTranscribe();
        if (!mountedRef.current || clientRef.current !== capturedClient) return;
        if (recognized.trim()) {
          setText((prev) => (prev ? `${prev} ${recognized.trim()}` : recognized.trim()));
          inputRef.current?.focus();
        }
      } catch (e) {
        if (mountedRef.current && clientRef.current === capturedClient) {
          setErr(e instanceof Error ? e.message : String(e));
        }
      } finally {
        if (mountedRef.current && clientRef.current === capturedClient) {
          setTranscribing(false);
        }
      }
      return;
    }
    if (!capturedClient) {
      setErr("请先连接节点后再使用语音输入");
      return;
    }
    setErr(null);
    try {
      const rec = await startVoiceRecording(capturedClient);
      if (!mountedRef.current || clientRef.current !== capturedClient) {
        rec.cancel();
        return;
      }
      recorderRef.current = rec;
      setRecording(true);
    } catch (e) {
      if (mountedRef.current && clientRef.current === capturedClient) {
        setErr(e instanceof Error ? e.message : String(e));
      }
    }
  }

  return (
    <Surface
      style={{ left: position.left, top: position.top }}
      slot="float" className="pointer-events-auto absolute w-[var(--mio-popover-w-sm)] rounded-mio-lg p-2.5"
    >
      <div className="mb-1.5 flex items-center justify-between gap-2 px-0.5">
        <span className="truncate text-mio-xs text-[var(--mio-text-muted)]">
          发送至 · {sessionTitle}
        </span>
        <IconButton label="关闭快捷输入" size="sm" onClick={onClose}>
          <AppIcons.Close className="h-3.5 w-3.5" />
        </IconButton>
      </div>

      <div className="flex items-center gap-1.5">
        <TextInput
          ref={inputRef}
          type="text"
          value={text}
          onChange={(e) => setText(e.target.value)}
          onKeyDown={(e) => {
            if (e.key === "Enter" && !e.shiftKey) {
              e.preventDefault();
              void submit();
            } else if (e.key === "Escape") {
              e.preventDefault();
              e.stopPropagation();
              onClose();
            }
          }}
          placeholder={transcribing ? "语音识别中…" : "给伙伴派个任务…"}
          disabled={sending || transcribing}
          className="h-8 min-w-0 flex-1 rounded-mio-pill px-3 text-mio-sm"
        />

        {voiceSupported && (
          <IconButton
            label={recording ? "结束录音并转写" : "语音输入"}
            size="sm"
            shape="circle"
            danger={recording}
            disabled={sending || transcribing}
            onClick={() => void toggleMic()}
          >
            {transcribing ? (
              <AppIcons.Loading className="h-3.5 w-3.5 animate-spin" />
            ) : recording ? (
              <AppIcons.MicOff className="h-3.5 w-3.5" />
            ) : (
              <AppIcons.Mic className="h-3.5 w-3.5" />
            )}
          </IconButton>
        )}

        <Button
          variant="primary"
          pill
          aria-label="发送快捷任务"
          disabled={sending || transcribing || !text.trim()}
          onClick={() => void submit()}
          className="h-8 w-8 p-0 [--mio-btn-primary-dot-display:none]"
        >
          {sending ? (
            <AppIcons.Loading className="h-3.5 w-3.5 animate-spin" />
          ) : (
            <AppIcons.Send className="h-3.5 w-3.5" />
          )}
        </Button>
      </div>

      {err && <div className="mt-1.5 px-1 text-mio-xs text-[var(--mio-danger)]">{err}</div>}
    </Surface>
  );
}

interface PetTaskSummaryCardProps {
  summary: PetTaskSummary;
  position: { left: number; top: number };
  onOpenChat: () => void;
  onStopTask: () => void;
  onClose: () => void;
}

/** 桌宠原地任务与工具轨迹浮卡（点击状态/结果气泡弹出，支持先看摘要再按需跳对话）。 */
export function PetTaskSummaryCard({
  summary,
  position,
  onOpenChat,
  onStopTask,
  onClose,
}: PetTaskSummaryCardProps) {
  const moodBadgeCls =
    summary.mood === "error"
      ? "bg-[var(--mio-danger-soft)] text-[var(--mio-danger)]"
      : summary.mood === "waiting"
        ? "border-mio-hairline border-[var(--mio-accent)]/45 bg-[var(--mio-accent-soft)] text-[var(--mio-accent-soft-fg)]"
        : "bg-[var(--mio-accent-soft)] text-[var(--mio-accent-soft-fg)]";

  return (
    <Surface
      style={{ left: position.left, top: position.top }}
      slot="float" className="pointer-events-auto absolute w-[var(--mio-popover-w-md)] rounded-mio-lg p-3"
    >
      <div className="flex items-center justify-between gap-2">
        <div className="flex min-w-0 items-center gap-1.5">
          <span className={`shrink-0 rounded-mio-pill px-2 py-0.5 text-mio-2xs font-medium ${moodBadgeCls}`}>
            {MOOD_LABELS[summary.mood]}
          </span>
          <span className="truncate text-mio-sm font-medium text-[var(--mio-text)]">
            {summary.sessionTitle}
          </span>
        </div>
        <IconButton label="关闭任务浮卡" size="sm" onClick={onClose}>
          <AppIcons.Close className="h-3.5 w-3.5" />
        </IconButton>
      </div>

      <div className="mt-2 text-mio-sm leading-relaxed text-[var(--mio-text)]">
        {summary.latestReply || summary.statusText}
      </div>

      {summary.toolSteps.length > 0 && (
        <div className="mt-2 flex flex-wrap gap-1">
          {summary.toolSteps.map((tool, i) => (
            <span
              key={`${tool}-${i}`}
              className="rounded-mio-pill bg-[var(--mio-surface-container)] px-2 py-0.5 font-mono text-mio-2xs text-[var(--mio-text-muted)]"
            >
              {tool}
            </span>
          ))}
        </div>
      )}

      {(summary.pendingApprovalCount > 0 || summary.pendingQuestionCount > 0) && (
        <div className="mt-2 rounded-mio-sm border-mio-hairline border-[var(--mio-accent)]/35 bg-[var(--mio-accent-soft)] px-2.5 py-1.5 text-mio-xs text-[var(--mio-accent-soft-fg)]">
          {summary.pendingApprovalCount > 0
            ? `有 ${summary.pendingApprovalCount} 项工具审批待你处理`
            : `有 ${summary.pendingQuestionCount} 个提问待你回复`}
        </div>
      )}

      <div className="mt-2.5 flex items-center justify-end gap-1.5">
        {summary.isRunning && (
          <Button
            variant="danger"
            size="xs"
            pill
            onClick={onStopTask}
            className="gap-1"
          >
            <AppIcons.Stop className="h-3 w-3" />
            <span>停止</span>
          </Button>
        )}
        <Button
          variant="primary"
          size="xs"
          pill
          onClick={() => {
            onClose();
            onOpenChat();
          }}
          className="gap-1"
        >
          <AppIcons.Work className="h-3 w-3" />
          <span>打开对话</span>
        </Button>
      </div>
    </Surface>
  );
}
