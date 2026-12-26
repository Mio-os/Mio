import type { ChatMessagePart, LiveViewInfo } from "@/api/types";
import type { ProcessPart } from "./ProcessFoldRow";

export type RenderSegment =
  | { kind: "process"; parts: ProcessPart[] }
  | { kind: "body"; part: ChatMessagePart };

export function groupParts(parts: ChatMessagePart[]): RenderSegment[] {
  const segments: RenderSegment[] = [];
  for (const part of parts) {
    if (part.type === "native_state") continue;
    if (part.type === "thinking" || part.type === "tool" || part.type === "hook") {
      const prev = segments[segments.length - 1];
      if (prev && prev.kind === "process") {
        prev.parts.push(part);
      } else {
        segments.push({ kind: "process", parts: [part] });
      }
    } else {
      segments.push({ kind: "body", part });
    }
  }
  return segments;
}

export function extractCopyableText(parts: ChatMessagePart[]): string {
  const chunks: string[] = [];
  for (const p of parts) {
    if (p.type === "text" && p.content) chunks.push(p.content);
    else if (p.type === "summary" && p.content) chunks.push(p.content);
    else if (p.type === "a2ui" && p.raw) chunks.push(p.raw);
  }
  return chunks.join("\n\n");
}

export function extractEditableText(parts: ChatMessagePart[]): string {
  return parts
    .filter((p): p is Extract<ChatMessagePart, { type: "text" }> => p.type === "text")
    .map((p) => p.content)
    .join("\n\n");
}

export function formatDateTime(ts?: number): string | null {
  if (!ts) return null;
  const d = new Date(ts);
  const mm = String(d.getMonth() + 1).padStart(2, "0");
  const dd = String(d.getDate()).padStart(2, "0");
  const hh = String(d.getHours()).padStart(2, "0");
  const mi = String(d.getMinutes()).padStart(2, "0");
  return `${mm}/${dd} ${hh}:${mi}`;
}

function resolveLiveViewStatus(
  liveView?: LiveViewInfo | null,
): { tone: "accent" | "muted" | "danger"; label: string } | null {
  if (liveView?.retry) {
    const { attempt, maxAttempts, reason } = liveView.retry;
    const head = maxAttempts > 0 ? `正在重试 ${attempt}/${maxAttempts}` : "正在重试";
    return { tone: "danger", label: reason ? `${head} · ${reason}` : head };
  }
  const phase = (liveView?.phase ?? "").toUpperCase();
  if (phase === "DOOM_LOOP_TRIPPED") {
    return { tone: "danger", label: "检测到重复无效调用，已自动熔断" };
  }
  if (phase === "COMPACTING") {
    return { tone: "muted", label: "正在压缩上下文…" };
  }
  if (liveView?.awaitingConfirmation) {
    return { tone: "accent", label: "等待审批确认…" };
  }
  return null;
}

export function isCriticalLiveViewStatus(liveView?: LiveViewInfo | null): boolean {
  return resolveLiveViewStatus(liveView) !== null;
}

export function resolveTurnStreamingTailStatus(
  hasVisibleBody: boolean,
  hasRunningStep: boolean,
  liveView?: LiveViewInfo | null,
): { tone: "accent" | "muted" | "danger"; label: string } {
  const liveStatus = resolveLiveViewStatus(liveView);
  if (liveStatus) return liveStatus;
  if (hasRunningStep) {
    return { tone: "muted", label: "正在处理…" };
  }
  const phase = (liveView?.phase ?? "").toUpperCase();
  if (!hasVisibleBody || phase === "WAITING") {
    return { tone: "accent", label: "等待模型响应…" };
  }
  return { tone: "muted", label: "正在输出…" };
}

export function resolveStreamingTailStatus(
  segments: RenderSegment[],
  liveView?: LiveViewInfo | null,
): { tone: "accent" | "muted" | "danger"; label: string } {
  const liveStatus = resolveLiveViewStatus(liveView);
  if (liveStatus) return liveStatus;
  const phase = (liveView?.phase ?? "").toUpperCase();
  const hasRunningStep = segments.some(
    (seg) =>
      seg.kind === "process" &&
      seg.parts.some(
        (p) =>
          (p.type === "tool" && p.running) ||
          (p.type === "hook" && p.running) ||
          (p.type === "thinking" && !p.finishedAt),
      ),
  );
  if (hasRunningStep) {
    return { tone: "muted", label: "正在处理…" };
  }
  const lastSeg = segments[segments.length - 1];
  if (segments.length === 0 || phase === "WAITING" || lastSeg?.kind === "process") {
    return { tone: "accent", label: "等待模型响应…" };
  }
  return { tone: "muted", label: "正在输出…" };
}
