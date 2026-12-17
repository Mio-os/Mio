import type { StoreApi } from "zustand";
import type { MioBackendClient } from "@/api/mioClient";
import type { CompressResponse, SessionConfig } from "@/api/types";
import type { ChatState } from "./chatServerEvents";
import {
  bumpSessionDomain,
  flattenBySession,
  isSessionDomainCurrent,
} from "./chatStreamLifecycle";

type SetState = StoreApi<ChatState>["setState"];
type GetState = StoreApi<ChatState>["getState"];

export type EffectiveSessionConfigInput = Pick<
  ChatState,
  "activeSessionId" | "sessions" | "globalConfig"
> & {
  activeWorkspaceId?: string | null;
};

/** 合并当前会话有效配置（继承 globalConfig 基线，仅覆盖当前会话修改的字段）。 */
export function resolveEffectiveSessionConfig(state: EffectiveSessionConfigInput): SessionConfig {
  const active = state.activeSessionId
    ? state.sessions.find((s) => s.id === state.activeSessionId)
    : null;
  return {
    ...(state.globalConfig ?? {}),
    ...(active?.config ?? {}),
    ...(state.activeWorkspaceId && !active?.config?.workspaceId
      ? { workspaceId: state.activeWorkspaceId }
      : {}),
  };
}

/**
 * 双层配置写入（1:1 对齐安卓 `SessionConfigAccess.kt`）：
 * - 已有会话：仅写入当前会话配置覆盖；
 * - 空白新对话（`activeSessionId == null`）：直接写入全局默认配置，绝不偷偷创建空会话。
 */
export async function runUpdateSessionConfig(
  set: SetState,
  get: GetState,
  client: MioBackendClient | null,
  patch: Partial<SessionConfig>,
): Promise<SessionConfig | null> {
  if (!client) return null;
  const prevGlobal = get().globalConfig;
  const prevSessions = get().sessions;
  try {
    const sid = get().activeSessionId;
    if (!sid) {
      const mergedGlobal: SessionConfig = {
        ...(prevGlobal ?? {}),
        ...patch,
      };
      set({ globalConfig: mergedGlobal, bannerError: null, bannerErrorRetry: null });
      const savedGlobal = await client.updateGlobalConfig(mergedGlobal);
      set({ globalConfig: savedGlobal });
      return savedGlobal;
    }
    const merged: SessionConfig = {
      ...resolveEffectiveSessionConfig(get()),
      ...patch,
    };
    // 乐观更新本地 sessions，避免勾选开关卡顿
    set((s) => ({
      sessions: s.sessions.map((item) =>
        item.id === sid ? { ...item, config: merged } : item,
      ),
      bannerError: null,
      bannerErrorRetry: null,
    }));
    const saved = await client.updateSessionConfig(sid, merged);
    set((s) => ({
      sessions: s.sessions.map((item) =>
        item.id === sid ? { ...item, config: saved } : item,
      ),
    }));
    return saved;
  } catch (err) {
    set({
      globalConfig: prevGlobal,
      sessions: prevSessions,
      bannerError: `保存配置失败：${err instanceof Error ? err.message : String(err)}`,
      bannerErrorRetry: null,
    });
    return null;
  }
}

export async function runResetSessionConfig(
  set: SetState,
  get: GetState,
  client: MioBackendClient | null,
): Promise<SessionConfig | null> {
  const sid = get().activeSessionId;
  if (!client || !sid) return null;
  try {
    const reset = await client.resetSessionConfig(sid);
    set((s) => ({
      sessions: s.sessions.map((item) =>
        item.id === sid ? { ...item, config: reset } : item,
      ),
      bannerError: null,
      bannerErrorRetry: null,
    }));
    return reset;
  } catch (err) {
    set({
      bannerError: `重置会话配置失败：${err instanceof Error ? err.message : String(err)}`,
      bannerErrorRetry: null,
    });
    return null;
  }
}

export async function runSetSessionAssistant(
  set: SetState,
  get: GetState,
  client: MioBackendClient | null,
  assistantId: string,
): Promise<void> {
  if (!client) return;
  const prevGlobal = get().globalConfig;
  const prevSessions = get().sessions;
  try {
    const sid = get().activeSessionId;
    if (!sid) {
      const mergedGlobal: SessionConfig = {
        ...(prevGlobal ?? {}),
        defaultAssistantId: assistantId,
      };
      set({ globalConfig: mergedGlobal, bannerError: null, bannerErrorRetry: null });
      const savedGlobal = await client.updateGlobalConfig(mergedGlobal);
      set({ globalConfig: savedGlobal });
      return;
    }
    set((s) => ({
      sessions: s.sessions.map((item) =>
        item.id === sid ? { ...item, assistantId } : item,
      ),
      bannerError: null,
      bannerErrorRetry: null,
    }));
    await client.setSessionAssistant(sid, assistantId);
  } catch (err) {
    set({
      globalConfig: prevGlobal,
      sessions: prevSessions,
      bannerError: `切换会话助手失败：${err instanceof Error ? err.message : String(err)}`,
      bannerErrorRetry: null,
    });
  }
}

export async function runCompressSession(
  set: SetState,
  get: GetState,
  client: MioBackendClient | null,
): Promise<CompressResponse | null> {
  const sid = get().activeSessionId;
  if (!client || !sid) return null;
  try {
    const res = await client.compressSession(sid);
    if (res.foldedCount > 0 || (res.chain && res.chain.length > 0)) {
      const tl = await client.getTimeline(sid);
      if (get().activeSessionId === sid) {
        set({ messages: tl.messages, versions: tl.versions });
      }
    }
    return res;
  } catch (err) {
    set({
      bannerError: `压缩上下文失败：${err instanceof Error ? err.message : String(err)}`,
      bannerErrorRetry: null,
    });
    return null;
  }
}

export async function runResolveApproval(
  set: SetState,
  get: GetState,
  client: MioBackendClient | null,
  requestId: string,
  allow: boolean,
  rememberPattern?: string | null,
): Promise<void> {
  const state = get();
  const target = state.pendingApprovals.find((a) => a.id === requestId);
  const sid = target?.sessionId || state.activeSessionId;
  if (!client || !sid) return;
  const activeAtStart = state.activeSessionId;
  const prevApprovals = state.pendingApprovals;
  const prevBySession = state.approvalsBySession;
  const remaining = (prevBySession[sid] ?? []).filter((a) => a.id !== requestId);
  const nextBySession = { ...prevBySession };
  if (remaining.length > 0) nextBySession[sid] = remaining;
  else delete nextBySession[sid];
  const optimisticVer = bumpSessionDomain(sid, "interactions");
  set({
    approvalsBySession: nextBySession,
    pendingApprovals: flattenBySession(activeAtStart, nextBySession),
  });
  try {
    await client.resolveApproval(requestId, sid, allow, rememberPattern);
  } catch (err) {
    const errMsg = err instanceof Error ? err.message : String(err);
    if (get().activeSessionId !== activeAtStart) return;
    if (isSessionDomainCurrent(sid, "interactions", optimisticVer)) {
      bumpSessionDomain(sid, "interactions");
      set({
        approvalsBySession: prevBySession,
        pendingApprovals: prevApprovals,
        bannerError: errMsg,
        bannerErrorRetry: null,
      });
    } else {
      set({ bannerError: errMsg, bannerErrorRetry: null });
    }
  }
}

export async function runAnswerQuestion(
  set: SetState,
  get: GetState,
  client: MioBackendClient | null,
  questionId: string,
  answer: string,
): Promise<void> {
  const state = get();
  const target = state.pendingQuestions.find((q) => q.id === questionId);
  const sid = target?.sessionId || state.activeSessionId;
  if (!client || !sid || !answer.trim()) return;
  const activeAtStart = state.activeSessionId;
  const prevQuestions = state.pendingQuestions;
  const prevBySession = state.questionsBySession;
  const remaining = (prevBySession[sid] ?? []).filter((q) => q.id !== questionId);
  const nextBySession = { ...prevBySession };
  if (remaining.length > 0) nextBySession[sid] = remaining;
  else delete nextBySession[sid];
  const optimisticVer = bumpSessionDomain(sid, "interactions");
  set({
    questionsBySession: nextBySession,
    pendingQuestions: flattenBySession(activeAtStart, nextBySession),
  });
  try {
    await client.answerQuestion(questionId, sid, answer.trim());
  } catch (err) {
    const errMsg = err instanceof Error ? err.message : String(err);
    if (get().activeSessionId !== activeAtStart) return;
    if (isSessionDomainCurrent(sid, "interactions", optimisticVer)) {
      bumpSessionDomain(sid, "interactions");
      set({
        questionsBySession: prevBySession,
        pendingQuestions: prevQuestions,
        bannerError: errMsg,
        bannerErrorRetry: null,
      });
    } else {
      set({ bannerError: errMsg, bannerErrorRetry: null });
    }
  }
}
