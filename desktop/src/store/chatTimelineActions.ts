import type { StoreApi } from "zustand";
import type { MioBackendClient } from "@/api/socketContract";
import type { ChatMessage } from "@/api/types";
import { makeClientId, type BannerErrorRetry, type ChatState } from "./chatServerEvents";
import { getConfigNodeEpoch } from "./chatSessionConfigActions";
import { bumpSessionDomain } from "./chatStreamLifecycle";
import {
  bumpTimelineFetchSeq,
  getTimelineFetchSeq,
  markFullTimelineApplied,
} from "./chatSyncGuards";

type SetState = StoreApi<ChatState>["setState"];
type GetState = StoreApi<ChatState>["getState"];

export interface BannerRetryResolutionInput {
  connected: boolean;
  hasClient: boolean;
  activeSessionId: string | null;
  bannerError: string | null;
  bannerErrorRetry: BannerErrorRetry | null;
  isGenerating: boolean;
  messages: ChatMessage[];
}

/**
 * 推导顶部错误横幅的「重试」目标消息 ID：
 * 仅当当前横幅确属本会话的回合生成失败（非运维/配置/拒收错误），且已连接、空闲、存在非乐观态且非摘要的尾部可重生成消息时才允许重试。
 */
export function resolveBannerRetryMessageId({
  connected,
  hasClient,
  activeSessionId,
  bannerError,
  bannerErrorRetry,
  isGenerating,
  messages,
}: BannerRetryResolutionInput): string | null {
  if (!connected || !hasClient || !activeSessionId || isGenerating) return null;
  if (!bannerError || !bannerErrorRetry) return null;
  if (bannerErrorRetry.sessionId !== activeSessionId) return null;
  if (bannerErrorRetry.error !== bannerError) return null;
  if (messages.length === 0) return null;
  if (!messages.some((m) => m.role === "User")) return null;

  const tail = messages[messages.length - 1];
  if (!tail || tail.id.startsWith("optimistic-")) return null;
  if (tail.parts.some((p) => p.type === "summary")) return null;
  if (tail.role !== "User" && tail.role !== "Assistant") return null;
  return tail.id;
}

export async function runRegenerateMessage(
  set: SetState,
  get: GetState,
  client: MioBackendClient | null,
  messageId: string,
): Promise<void> {
  const state = get();
  const sid = state.activeSessionId;
  if (!client || !sid || state.generatingSessions[sid]) return;
  if (!messageId || messageId.startsWith("optimistic-")) return;
  const prevMessages = state.messages;
  const prevVersions = state.versions;
  const targetIdx = prevMessages.findIndex((m) => m.id === messageId);
  const target = targetIdx >= 0 ? prevMessages[targetIdx] : null;
  if (target?.parts.some((p) => p.type === "summary")) return;
  const hasUser = prevMessages.some((m) => m.role === "User");
  // 单轨语义：首条用户消息前的纯开场白禁止重生成（直接左右切换即可）。
  if (target?.role === "Assistant" && !hasUser) {
    set({ bannerError: "开场白请直接左右切换，无需重新生成", bannerErrorRetry: null });
    return;
  }
  const truncatedMessages = targetIdx >= 0 ? prevMessages.slice(0, targetIdx + 1) : prevMessages;
  const singletonVersions: Record<string, string[]> = {};
  for (const m of truncatedMessages) singletonVersions[m.id] = [m.id];

  const startNodeEpoch = getConfigNodeEpoch();
  const replyId = makeClientId("reply");
  const rollback = (errorMsg?: string) => {
    if (getConfigNodeEpoch() !== startNodeEpoch) return;
    bumpSessionDomain(sid, "liveState");
    set((s) => {
      const nextGen = { ...s.generatingSessions };
      delete nextGen[sid];
      return {
        messages: s.activeSessionId === sid ? prevMessages : s.messages,
        versions: s.activeSessionId === sid ? prevVersions : s.versions,
        generatingSessions: nextGen,
        liveReply: s.liveReply?.replyId === replyId ? null : s.liveReply,
        ...(errorMsg
          ? {
              bannerError: errorMsg,
              bannerErrorRetry:
                s.activeSessionId === sid ? { sessionId: sid, error: errorMsg } : null,
            }
          : {}),
      };
    });
  };

  try {
    bumpSessionDomain(sid, "liveState");
    set((s) => ({
      messages: truncatedMessages,
      versions: singletonVersions,
      bannerError: null,
      bannerErrorRetry: null,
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
    if (getConfigNodeEpoch() !== startNodeEpoch) return;
    if (!runId) {
      rollback("未能开始重新生成（当前会话正忙或目标不可重生成）");
    }
  } catch (err) {
    rollback(err instanceof Error ? err.message : String(err));
  }
}

export async function runDeleteMessage(
  set: SetState,
  get: GetState,
  client: MioBackendClient | null,
  messageId: string,
): Promise<void> {
  const sid = get().activeSessionId;
  if (!client || !sid) return;
  const startNodeEpoch = getConfigNodeEpoch();
  try {
    await client.deleteMessage(sid, messageId);
    if (getConfigNodeEpoch() !== startNodeEpoch) return;
    const fetchSeq = bumpTimelineFetchSeq();
    const tl = await client.getTimeline(sid);
    if (getConfigNodeEpoch() !== startNodeEpoch) return;
    if (get().activeSessionId === sid && getTimelineFetchSeq() === fetchSeq) {
      set({ messages: tl.messages, versions: tl.versions, bannerErrorRetry: null });
      markFullTimelineApplied(fetchSeq);
    }
  } catch (err) {
    if (getConfigNodeEpoch() !== startNodeEpoch) return;
    set({
      bannerError: err instanceof Error ? err.message : String(err),
      bannerErrorRetry: null,
    });
  }
}

export async function runDeleteTurnMessages(
  set: SetState,
  get: GetState,
  client: MioBackendClient | null,
  messageIds: string[],
): Promise<void> {
  const sid = get().activeSessionId;
  if (!client || !sid) return;
  const seen = new Set<string>();
  const targetIds: string[] = [];
  for (const rawId of messageIds) {
    if (!rawId || rawId.startsWith("optimistic-") || seen.has(rawId)) continue;
    seen.add(rawId);
    targetIds.push(rawId);
  }
  if (targetIds.length === 0) return;

  const startNodeEpoch = getConfigNodeEpoch();
  const isCurrent = () => getConfigNodeEpoch() === startNodeEpoch && get().activeSessionId === sid;
  let deleteError: string | null = null;
  for (let i = targetIds.length - 1; i >= 0; i--) {
    try {
      await client.deleteMessage(sid, targetIds[i]);
      if (!isCurrent()) return;
    } catch (err) {
      if (!isCurrent()) return;
      deleteError = err instanceof Error ? err.message : String(err);
      break;
    }
  }

  if (!isCurrent()) return;
  if (deleteError !== null) {
    set({ bannerError: deleteError, bannerErrorRetry: null });
  }
  try {
    const fetchSeq = bumpTimelineFetchSeq();
    const tl = await client.getTimeline(sid);
    if (!isCurrent() || getTimelineFetchSeq() !== fetchSeq) return;
    set({
      messages: tl.messages,
      versions: tl.versions,
      bannerErrorRetry: null,
      ...(deleteError !== null ? { bannerError: deleteError } : {}),
    });
    markFullTimelineApplied(fetchSeq);
  } catch (syncErr) {
    if (!isCurrent()) return;
    set({
      bannerError: deleteError ?? (syncErr instanceof Error ? syncErr.message : String(syncErr)),
      bannerErrorRetry: null,
    });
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
  const startNodeEpoch = getConfigNodeEpoch();
  try {
    const ok = await client.selectVersion(sid, versionId);
    if (getConfigNodeEpoch() !== startNodeEpoch) return;
    const fetchSeq = bumpTimelineFetchSeq();
    const tl = await client.getTimeline(sid);
    if (getConfigNodeEpoch() !== startNodeEpoch) return;
    if (get().activeSessionId === sid && getTimelineFetchSeq() === fetchSeq) {
      set({
        messages: tl.messages,
        versions: tl.versions,
        ...(!ok
          ? { bannerError: "首条消息发出后开场白版本已锁定，无法继续切换", bannerErrorRetry: null }
          : {}),
      });
      markFullTimelineApplied(fetchSeq);
    }
  } catch (err) {
    if (getConfigNodeEpoch() !== startNodeEpoch) return;
    set({
      bannerError: err instanceof Error ? err.message : String(err),
      bannerErrorRetry: null,
    });
  }
}
