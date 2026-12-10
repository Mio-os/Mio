import type { ChatMessage, ChatMessagePart, ServerEvent, SessionTimeline } from "./types";

/** 离线预览插座的模拟 PartPatch 流式推帧器。 */
export function runPreviewMockStream(params: {
  sessionId: string;
  replyId: string;
  prompt: string;
  modelId: string;
  timelines: Map<string, SessionTimeline>;
  emit: (ev: ServerEvent) => void;
  onFinish: () => void;
}): number {
  const { sessionId, replyId, prompt, modelId, timelines, emit, onFinish } = params;
  emit({ type: "display_started", sessionId, replyId });

  const createdAt = Date.now();
  const thinkChunks = ["收到输入，正在构造流式分片……\n", `摘要：「${prompt.slice(0, 24)}」`];
  const bodyText = `已收到消息：**${prompt}**\n\n通过单总插座 \`display_parts_delta\` 逐片推送。`;
  const bodyChunks = bodyText.match(/.{1,12}/gs) ?? [bodyText];

  let step = 0;
  let rev = 0;
  const accParts: ChatMessagePart[] = [];

  const timer = window.setInterval(() => {
    const nextRev = rev + 1;
    if (step === 0) {
      const part: ChatMessagePart = {
        type: "thinking",
        content: thinkChunks[0],
        createdAt,
        finishedAt: null,
      };
      accParts.push(part);
      emit({
        type: "display_parts_delta",
        sessionId,
        replyId,
        baseRev: rev,
        rev: nextRev,
        ops: [{ type: "append_part", part }],
      });
    } else if (step < thinkChunks.length) {
      const delta = thinkChunks[step];
      const t = accParts[0];
      if (t.type === "thinking") t.content += delta;
      emit({
        type: "display_parts_delta",
        sessionId,
        replyId,
        baseRev: rev,
        rev: nextRev,
        ops: [{ type: "append_thinking", index: 0, delta, finishedAt: Date.now() }],
      });
    } else {
      const bodyIdx = step - thinkChunks.length;
      if (bodyIdx === 0) {
        const textPart: ChatMessagePart = { type: "text", content: bodyChunks[0] };
        accParts.push(textPart);
        emit({
          type: "display_parts_delta",
          sessionId,
          replyId,
          baseRev: rev,
          rev: nextRev,
          ops: [{ type: "append_part", part: textPart }],
        });
      } else if (bodyIdx < bodyChunks.length) {
        const delta = bodyChunks[bodyIdx];
        const p = accParts[1];
        if (p.type === "text") p.content += delta;
        emit({
          type: "display_parts_delta",
          sessionId,
          replyId,
          baseRev: rev,
          rev: nextRev,
          ops: [{ type: "append_text", index: 1, delta }],
        });
      } else {
        window.clearInterval(timer);
        onFinish();
        const finalMsg: ChatMessage = {
          id: replyId,
          role: "Assistant",
          modelId,
          parts: accParts.map((p) =>
            p.type === "thinking" ? { ...p, finishedAt: p.finishedAt ?? Date.now() } : p,
          ),
          createdAt,
          finishedAt: Date.now(),
        };
        const tl = timelines.get(sessionId);
        if (tl) {
          tl.messages.push(finalMsg);
          tl.versions[replyId] = [replyId];
        }
        emit({
          type: "invalidate",
          scope: "messages",
          id: sessionId,
          replyId,
          message: finalMsg,
          versions: [replyId],
        });
        emit({ type: "display_ended", sessionId, replyId });
        return;
      }
    }
    rev = nextRev;
    step += 1;
  }, 45);

  return timer;
}
