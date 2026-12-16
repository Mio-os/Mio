import type { StoreApi } from "zustand";
import type { MioBackendClient } from "@/api/socketContract";
import { makeClientId, type ChatState } from "./chatServerEvents";
import { bumpSessionDomain } from "./chatStreamLifecycle";

type SetState = StoreApi<ChatState>["setState"];
type GetState = StoreApi<ChatState>["getState"];

export async function runRegenerateMessage(
  set: SetState,
  get: GetState,
  client: MioBackendClient | null,
  messageId: string,
): Promise<void> {
  const state = get();
  const sid = state.activeSessionId;
  if (!client || !sid || state.generatingSessions[sid]) return;
  const prevMessages = state.messages;
  const prevVersions = state.versions;
  const targetIdx = prevMessages.findIndex((m) => m.id === messageId);
  const target = targetIdx >= 0 ? prevMessages[targetIdx] : null;
  const hasUser = prevMessages.some((m) => m.role === "User");
  // 单轨语义：首条用户消息前的纯开场白禁止重生成（直接左右切换即可）。
  if (target?.role === "Assistant" && !hasUser) {
    set({ bannerError: "开场白请直接左右切换，无需重新生成" });
    return;
  }
  const truncatedMessages = targetIdx >= 0 ? prevMessages.slice(0, targetIdx + 1) : prevMessages;
  const singletonVersions: Record<string, string[]> = {};
  for (const m of truncatedMessages) singletonVersions[m.id] = [m.id];

  const replyId = makeClientId("reply");
  const rollback = (errorMsg?: string) => {
    bumpSessionDomain(sid, "liveState");
    set((s) => {
      const nextGen = { ...s.generatingSessions };
      delete nextGen[sid];
      return {
        messages: s.activeSessionId === sid ? prevMessages : s.messages,
        versions: s.activeSessionId === sid ? prevVersions : s.versions,
        generatingSessions: nextGen,
        liveReply: s.liveReply?.replyId === replyId ? null : s.liveReply,
        ...(errorMsg ? { bannerError: errorMsg } : {}),
      };
    });
  };

  try {
    bumpSessionDomain(sid, "liveState");
    set((s) => ({
      messages: truncatedMessages,
      versions: singletonVersions,
      bannerError: null,
      generatingSessions: { ...s.generatingSessions, [sid]: true },
      liveReply: {
        sessionId: sid,
        replyId,
        parts: [],
        rev: 0,
        startedAt: Date.now(),
        replacingMessageId: target?.role === "Assistant" ? messageId : null,
      },
    }));
    const runId = await client.regenerateMessage(sid, messageId, replyId);
    if (!runId) {
      rollback("未能开始重新生成（当前会话正忙或目标不可重生成）");
    }
  } catch (err) {
    rollback(err instanceof Error ? err.message : String(err));
  }
}

export async function runSelectVersion(
  set: SetState,
  get: GetState,
  client: MioBackendClient | null,
  versionId: string,
): Promise<void> {
  const state = get();
  const sid = state.activeSessionId;
  if (!client || !sid || state.generatingSessions[sid]) return;
  if (state.messages.some((m) => m.role === "User")) return;
  try {
    const ok = await client.selectVersion(sid, versionId);
    const tl = await client.getTimeline(sid);
    if (get().activeSessionId === sid) {
      set({
        messages: tl.messages,
        versions: tl.versions,
        ...(!ok ? { bannerError: "首条消息发出后开场白版本已锁定，无法继续切换" } : {}),
      });
    }
  } catch (err) {
    set({ bannerError: err instanceof Error ? err.message : String(err) });
  }
}
