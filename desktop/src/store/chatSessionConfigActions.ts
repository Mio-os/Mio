import type { StoreApi } from "zustand";
import type { MioBackendClient } from "@/api/mioClient";
import type { CompressResponse, SessionConfig } from "@/api/types";
import type { ChatState } from "./chatServerEvents";

type SetState = StoreApi<ChatState>["setState"];
type GetState = StoreApi<ChatState>["getState"];

/**
 * 若当前尚无活动会话（全新空白工作区），先在当前工作区下创建一个会话，
 * 避免聊天配置盒误写全局配置、确保配置 100% 落在「当前会话/工作区」层级。
 */
async function ensureActiveSessionId(
  set: SetState,
  get: GetState,
  client: MioBackendClient,
): Promise<string | null> {
  const state = get();
  if (state.activeSessionId) return state.activeSessionId;
  const created = await client.createSession(
    state.activeWorkspaceId ?? undefined,
    state.selectedModelId || "",
  );
  const sessions = await client.listSessions();
  set({
    sessions: sessions.some((s) => s.id === created.id) ? sessions : [created, ...sessions],
    activeSessionId: created.id,
  });
  return created.id;
}

/** 合并当前会话有效配置（继承 globalConfig 基线，仅覆盖当前会话修改的字段）。 */
export function resolveEffectiveSessionConfig(state: ChatState): SessionConfig {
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

export async function runUpdateSessionConfig(
  set: SetState,
  get: GetState,
  client: MioBackendClient | null,
  patch: Partial<SessionConfig>,
): Promise<SessionConfig | null> {
  if (!client) return null;
  try {
    const sid = await ensureActiveSessionId(set, get, client);
    if (!sid) return null;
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
      bannerError: `保存会话配置失败：${err instanceof Error ? err.message : String(err)}`,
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
    }));
    return reset;
  } catch (err) {
    set({
      bannerError: `重置会话配置失败：${err instanceof Error ? err.message : String(err)}`,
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
  try {
    const sid = await ensureActiveSessionId(set, get, client);
    if (!sid) return;
    set((s) => ({
      sessions: s.sessions.map((item) =>
        item.id === sid ? { ...item, assistantId } : item,
      ),
      bannerError: null,
    }));
    await client.setSessionAssistant(sid, assistantId);
  } catch (err) {
    set({
      bannerError: `切换会话助手失败：${err instanceof Error ? err.message : String(err)}`,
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
  const prevApprovals = state.pendingApprovals;
  const prevBySession = state.approvalsBySession;
  const nextBySession = {
    ...prevBySession,
    [sid]: (prevBySession[sid] ?? []).filter((a) => a.id !== requestId),
  };
  set({
    approvalsBySession: nextBySession,
    pendingApprovals: prevApprovals.filter((a) => a.id !== requestId),
  });
  try {
    await client.resolveApproval(requestId, sid, allow, rememberPattern);
  } catch (err) {
    set({
      approvalsBySession: prevBySession,
      pendingApprovals: prevApprovals,
      bannerError: err instanceof Error ? err.message : String(err),
    });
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
  const prevQuestions = state.pendingQuestions;
  const prevBySession = state.questionsBySession;
  const nextBySession = {
    ...prevBySession,
    [sid]: (prevBySession[sid] ?? []).filter((q) => q.id !== questionId),
  };
  set({
    questionsBySession: nextBySession,
    pendingQuestions: prevQuestions.filter((q) => q.id !== questionId),
  });
  try {
    await client.answerQuestion(questionId, sid, answer.trim());
  } catch (err) {
    set({
      questionsBySession: prevBySession,
      pendingQuestions: prevQuestions,
      bannerError: err instanceof Error ? err.message : String(err),
    });
  }
}
