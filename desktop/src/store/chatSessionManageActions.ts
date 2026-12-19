import type { StoreApi } from "zustand";
import type { MioBackendClient } from "@/api/mioClient";
import { filterSessionsByWorkspace } from "./chatModelHelpers";
import type { ChatState } from "./chatServerEvents";
import { getConfigNodeEpoch } from "./chatSessionConfigActions";
import { bumpSessionAllDomains, flattenBySession } from "./chatStreamLifecycle";

type SetState = StoreApi<ChatState>["setState"];
type GetState = StoreApi<ChatState>["getState"];

/** 分支会话：克隆完整对话与配置并立即切换过去（带跨节点 epoch 守卫）。 */
export async function runBranchSession(
  set: SetState,
  get: GetState,
  client: MioBackendClient | null,
  sessionId?: string | null,
): Promise<string | null> {
  const targetSid = sessionId ?? get().activeSessionId;
  if (!client || !targetSid) return null;
  const startNodeEpoch = getConfigNodeEpoch();
  try {
    const res = await client.branchSession(targetSid);
    if (getConfigNodeEpoch() !== startNodeEpoch) return null;
    const newId = res.sessionId ?? null;
    if (!newId) return null;
    const sessions = await client.listSessions();
    if (getConfigNodeEpoch() !== startNodeEpoch) return null;
    set({ sessions, bannerError: null, bannerErrorRetry: null });
    await get().selectSession(client, newId);
    return newId;
  } catch (err) {
    if (getConfigNodeEpoch() !== startNodeEpoch) return null;
    set({
      bannerError: `创建会话分支失败：${err instanceof Error ? err.message : String(err)}`,
      bannerErrorRetry: null,
    });
    return null;
  }
}

export async function runRenameSession(
  set: SetState,
  client: MioBackendClient | null,
  sessionId: string,
  title: string,
): Promise<void> {
  const cleanTitle = title.trim();
  if (!client || !cleanTitle) return;
  const startNodeEpoch = getConfigNodeEpoch();
  try {
    await client.renameSession(sessionId, cleanTitle);
    if (getConfigNodeEpoch() !== startNodeEpoch) return;
    set((s) => ({
      sessions: s.sessions.map((x) =>
        x.id === sessionId ? { ...x, title: cleanTitle } : x,
      ),
    }));
  } catch (err) {
    if (getConfigNodeEpoch() !== startNodeEpoch) return;
    set({ bannerError: err instanceof Error ? err.message : String(err), bannerErrorRetry: null });
  }
}

export async function runTogglePinSession(
  set: SetState,
  client: MioBackendClient | null,
  sessionId: string,
  pinned: boolean,
): Promise<void> {
  if (!client) return;
  const startNodeEpoch = getConfigNodeEpoch();
  try {
    await client.setPinned(sessionId, pinned);
    if (getConfigNodeEpoch() !== startNodeEpoch) return;
    const sessions = await client.listSessions();
    if (getConfigNodeEpoch() !== startNodeEpoch) return;
    set({ sessions });
  } catch (err) {
    if (getConfigNodeEpoch() !== startNodeEpoch) return;
    set({ bannerError: err instanceof Error ? err.message : String(err), bannerErrorRetry: null });
  }
}

export async function runDeleteSession(
  set: SetState,
  get: GetState,
  client: MioBackendClient | null,
  sessionId: string,
): Promise<void> {
  if (!client) return;
  const startNodeEpoch = getConfigNodeEpoch();
  try {
    await client.deleteSession(sessionId);
    if (getConfigNodeEpoch() !== startNodeEpoch) return;
    const state = get();
    const remaining = state.sessions.filter((s) => s.id !== sessionId);
    const remainingSubs = state.activeSubagents.filter((s) => s.id !== sessionId);
    const wasActive = state.activeSessionId === sessionId;
    const nextScoped = wasActive
      ? filterSessionsByWorkspace(remaining, state.workspaces, state.activeWorkspaceId)
      : [];
    const fallbackNext = nextScoped[0] ?? null;
    bumpSessionAllDomains(sessionId);
    const nextGen = { ...state.generatingSessions };
    delete nextGen[sessionId];
    const nextApprovals = { ...state.approvalsBySession };
    const nextQuestions = { ...state.questionsBySession };
    delete nextApprovals[sessionId];
    delete nextQuestions[sessionId];
    const nextActiveId = wasActive && !fallbackNext ? null : state.activeSessionId;
    set({
      sessions: remaining,
      activeSubagents: remainingSubs,
      generatingSessions: nextGen,
      approvalsBySession: wasActive && !fallbackNext ? {} : nextApprovals,
      questionsBySession: wasActive && !fallbackNext ? {} : nextQuestions,
      pendingApprovals: wasActive && !fallbackNext ? [] : flattenBySession(nextActiveId, nextApprovals),
      pendingQuestions: wasActive && !fallbackNext ? [] : flattenBySession(nextActiveId, nextQuestions),
      backgroundRevision: state.backgroundRevision + 1,
      ...(wasActive && !fallbackNext
        ? {
            activeSessionId: null,
            viewedSubagent: null,
            messages: [],
            versions: {},
            liveReply: null,
            liveView: null,
            activeRunId: null,
            activeGoal: null,
            todos: [],
            pendingQueue: [],
            liveStats: null,
            loadingTimeline: false,
            bannerError: null,
            bannerErrorRetry: null,
          }
        : {}),
    });
    if (wasActive && fallbackNext && getConfigNodeEpoch() === startNodeEpoch) {
      await get().selectSession(client, fallbackNext.id);
    }
  } catch (err) {
    if (getConfigNodeEpoch() !== startNodeEpoch) return;
    set({ bannerError: err instanceof Error ? err.message : String(err), bannerErrorRetry: null });
  }
}

/** 批量置顶或取消置顶多个会话（带跨节点 epoch 守卫）。 */
export async function runBatchPinSessions(
  set: SetState,
  client: MioBackendClient | null,
  ids: string[],
  pinned: boolean,
): Promise<void> {
  if (!client || ids.length === 0) return;
  const startNodeEpoch = getConfigNodeEpoch();
  try {
    await client.batchPinSessions(ids, pinned);
    if (getConfigNodeEpoch() !== startNodeEpoch) return;
    const sessions = await client.listSessions();
    if (getConfigNodeEpoch() !== startNodeEpoch) return;
    set({ sessions, bannerError: null, bannerErrorRetry: null });
  } catch (err) {
    if (getConfigNodeEpoch() !== startNodeEpoch) return;
    set({
      bannerError: `批量置顶失败：${err instanceof Error ? err.message : String(err)}`,
      bannerErrorRetry: null,
    });
  }
}

/** 批量删除多个会话；若当前正在浏览的会话在删除清单中则清空时间线（带跨节点 epoch 守卫）。 */
export async function runBatchDeleteSessions(
  set: SetState,
  get: GetState,
  client: MioBackendClient | null,
  ids: string[],
): Promise<void> {
  if (!client || ids.length === 0) return;
  const startNodeEpoch = getConfigNodeEpoch();
  try {
    await client.batchDeleteSessions(ids);
    if (getConfigNodeEpoch() !== startNodeEpoch) return;
    const state = get();
    const idSet = new Set(ids);
    const remaining = state.sessions.filter((s) => !idSet.has(s.id));
    const remainingSubs = state.activeSubagents.filter((s) => !idSet.has(s.id));
    const curSid = state.activeSessionId;
    const wasActive = Boolean(curSid && idSet.has(curSid));
    const fallbackNext = wasActive
      ? filterSessionsByWorkspace(remaining, state.workspaces, state.activeWorkspaceId)[0] ?? null
      : null;
    const nextGen = { ...state.generatingSessions };
    const nextApprovals = { ...state.approvalsBySession };
    const nextQuestions = { ...state.questionsBySession };
    for (const delId of ids) {
      bumpSessionAllDomains(delId);
      delete nextGen[delId];
      delete nextApprovals[delId];
      delete nextQuestions[delId];
    }
    const nextActiveId = wasActive && !fallbackNext ? null : state.activeSessionId;
    set({
      sessions: remaining,
      activeSubagents: remainingSubs,
      generatingSessions: nextGen,
      approvalsBySession: wasActive && !fallbackNext ? {} : nextApprovals,
      questionsBySession: wasActive && !fallbackNext ? {} : nextQuestions,
      pendingApprovals: wasActive && !fallbackNext ? [] : flattenBySession(nextActiveId, nextApprovals),
      pendingQuestions: wasActive && !fallbackNext ? [] : flattenBySession(nextActiveId, nextQuestions),
      backgroundRevision: state.backgroundRevision + 1,
      bannerError: null,
      bannerErrorRetry: null,
      ...(wasActive && !fallbackNext
        ? {
            activeSessionId: null,
            viewedSubagent: null,
            messages: [],
            versions: {},
            liveReply: null,
            liveView: null,
            activeRunId: null,
            activeGoal: null,
            todos: [],
            pendingQueue: [],
            liveStats: null,
            loadingTimeline: false,
          }
        : {}),
    });
    if (wasActive && fallbackNext && getConfigNodeEpoch() === startNodeEpoch) {
      await get().selectSession(client, fallbackNext.id);
    }
  } catch (err) {
    if (getConfigNodeEpoch() !== startNodeEpoch) return;
    set({
      bannerError: `批量删除失败：${err instanceof Error ? err.message : String(err)}`,
      bannerErrorRetry: null,
    });
  }
}
