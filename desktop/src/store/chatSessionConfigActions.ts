import type { StoreApi } from "zustand";
import type { MioBackendClient } from "@/api/mioClient";
import type { CompressResponse, SessionConfig, WorkspaceConfig } from "@/api/types";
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
  workspaceConfigs?: Record<string, WorkspaceConfig>;
  draftConfigByWorkspace?: Record<string, Partial<SessionConfig>>;
};

let configNodeEpoch = 0;

export function bumpConfigNodeEpoch(): void {
  configNodeEpoch += 1;
}

export function getConfigNodeEpoch(): number {
  return configNodeEpoch;
}

/** 清理已删除工作区的配置与草稿缓存（供 deleteWorkspace 与 SSE workspace 失效复用）。 */
export function pruneWorkspaceCaches(
  state: Partial<Pick<ChatState, "workspaceConfigs" | "draftConfigByWorkspace">>,
  keepWorkspaceIds: ReadonlySet<string>,
): Pick<ChatState, "workspaceConfigs" | "draftConfigByWorkspace"> {
  const nextConfigs: Record<string, WorkspaceConfig> = {};
  for (const [k, v] of Object.entries(state.workspaceConfigs ?? {})) {
    if (keepWorkspaceIds.has(k)) nextConfigs[k] = v;
  }
  const nextDrafts: Record<string, Partial<SessionConfig>> = {};
  for (const [k, v] of Object.entries(state.draftConfigByWorkspace ?? {})) {
    if (keepWorkspaceIds.has(k)) nextDrafts[k] = v;
  }
  return { workspaceConfigs: nextConfigs, draftConfigByWorkspace: nextDrafts };
}

function draftKeyOf(activeWorkspaceId?: string | null): string {
  return activeWorkspaceId?.trim() || "default";
}

function sameConfigValue(a: unknown, b: unknown): boolean {
  if (a === b) return true;
  if (Array.isArray(a) && Array.isArray(b)) {
    return a.length === b.length && a.every((item, idx) => item === b[idx]);
  }
  return false;
}

/**
 * 三层合并当前会话有效配置：
 * - 已建会话：直接读取该会话独立物化副本（兼容旧稀疏行按 global 兜底）；
 * - 未落户新会话：Workspace[ws].effective（缺省回退 globalConfig）⊕ 当前工作区临时稀疏草稿。
 */
export function resolveEffectiveSessionConfig(state: EffectiveSessionConfigInput): SessionConfig {
  const active = state.activeSessionId
    ? state.sessions.find((s) => s.id === state.activeSessionId)
    : null;
  if (active) {
    return {
      ...(state.globalConfig ?? {}),
      ...(active.config ?? {}),
      ...(state.activeWorkspaceId && !active.config?.workspaceId
        ? { workspaceId: state.activeWorkspaceId }
        : {}),
    };
  }
  const wsKey = draftKeyOf(state.activeWorkspaceId);
  const wsEffective = state.workspaceConfigs?.[wsKey]?.effective ?? {};
  const draft = state.draftConfigByWorkspace?.[wsKey] ?? {};
  return {
    ...(state.globalConfig ?? {}),
    ...wsEffective,
    ...draft,
    ...(state.activeWorkspaceId ? { workspaceId: state.activeWorkspaceId } : {}),
  };
}

/** 刷新指定工作区的默认配置视图（`GET /workspaces/{id}/config`）。 */
export async function refreshWorkspaceConfig(
  set: SetState,
  client: MioBackendClient | null,
  workspaceId: string | null | undefined,
): Promise<void> {
  const ws = workspaceId?.trim();
  if (!client || !ws || typeof client.getWorkspaceConfig !== "function") return;
  const epoch = configNodeEpoch;
  try {
    const cfg = await client.getWorkspaceConfig(ws);
    if (epoch !== configNodeEpoch) return;
    set((s) => ({ workspaceConfigs: { ...s.workspaceConfigs, [ws]: cfg } }));
  } catch (err) {
    if (epoch === configNodeEpoch) {
      console.warn(`[chatSessionConfig] 刷新工作区默认配置失败(${ws}):`, err);
    }
  }
}

/**
 * 三层配置写入（1:1 对齐安卓 `SessionConfigAccess.kt`）：
 * - 已有会话：仅写入当前会话独立快照；
 * - 空白新对话（`activeSessionId == null`）：仅写入当前工作区临时稀疏草稿，绝不静默改写全局默认！
 */
export async function runUpdateSessionConfig(
  set: SetState,
  get: GetState,
  client: MioBackendClient | null,
  patch: Partial<SessionConfig>,
): Promise<SessionConfig | null> {
  const state = get();
  const sid = state.activeSessionId;
  if (!sid) {
    const wsKey = draftKeyOf(state.activeWorkspaceId);
    const loadedWsEffective = state.workspaceConfigs[wsKey]?.effective;
    const prevDraft = state.draftConfigByWorkspace[wsKey] ?? {};
    const nextDraft: Record<string, unknown> = { ...prevDraft };
    for (const [k, v] of Object.entries(patch)) {
      if (k === "workspaceId") continue;
      if (loadedWsEffective && sameConfigValue(v, (loadedWsEffective as Record<string, unknown>)[k])) {
        delete nextDraft[k];
      } else {
        nextDraft[k] = v;
      }
    }
    set((s) => ({
      draftConfigByWorkspace: {
        ...s.draftConfigByWorkspace,
        [wsKey]: nextDraft as Partial<SessionConfig>,
      },
      bannerError: null,
      bannerErrorRetry: null,
    }));
    return resolveEffectiveSessionConfig(get());
  }
  if (!client) return null;
  const prevSessions = state.sessions;
  try {
    const merged: SessionConfig = {
      ...resolveEffectiveSessionConfig(get()),
      ...patch,
    };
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
      sessions: prevSessions,
      bannerError: `保存配置失败：${err instanceof Error ? err.message : String(err)}`,
      bannerErrorRetry: null,
    });
    return null;
  }
}

/** 一键将当前空白新对话的草稿覆写提升为「当前工作区默认配置」（绝不碰 GLOBAL 或其他工作区）。 */
export async function runPromoteDraftToWorkspaceDefault(
  set: SetState,
  get: GetState,
  client: MioBackendClient | null,
): Promise<boolean> {
  const state = get();
  if (!client || state.activeSessionId) return false;
  const wsKey = draftKeyOf(state.activeWorkspaceId);
  const rawDraft = state.draftConfigByWorkspace[wsKey] ?? {};
  const filtered: Record<string, unknown> = {};
  for (const [k, v] of Object.entries(rawDraft)) {
    if (k !== "workspaceId" && v !== undefined) filtered[k] = v;
  }
  if (Object.keys(filtered).length === 0) return false;
  const epoch = configNodeEpoch;
  try {
    const saved = await client.updateWorkspaceConfig(wsKey, filtered);
    if (epoch !== configNodeEpoch) return false;
    set((s) => {
      const nextDrafts = { ...s.draftConfigByWorkspace };
      delete nextDrafts[wsKey];
      return {
        workspaceConfigs: { ...s.workspaceConfigs, [wsKey]: saved },
        draftConfigByWorkspace: nextDrafts,
        bannerError: null,
        bannerErrorRetry: null,
      };
    });
    return true;
  } catch (err) {
    if (epoch !== configNodeEpoch) return false;
    set({
      bannerError: `设为工作区默认失败：${err instanceof Error ? err.message : String(err)}`,
      bannerErrorRetry: null,
    });
    return false;
  }
}

export function runResetDraftToWorkspaceDefault(set: SetState, get: GetState): void {
  const wsKey = draftKeyOf(get().activeWorkspaceId);
  set((s) => {
    const nextDrafts = { ...s.draftConfigByWorkspace };
    delete nextDrafts[wsKey];
    return { draftConfigByWorkspace: nextDrafts };
  });
}

export async function runResetSessionConfig(
  set: SetState,
  get: GetState,
  client: MioBackendClient | null,
): Promise<SessionConfig | null> {
  const sid = get().activeSessionId;
  if (!sid) {
    runResetDraftToWorkspaceDefault(set, get);
    return resolveEffectiveSessionConfig(get());
  }
  if (!client) return null;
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
  const sid = get().activeSessionId;
  if (!sid) {
    await runUpdateSessionConfig(set, get, client, { defaultAssistantId: assistantId });
    return;
  }
  if (!client) return;
  const prevSessions = get().sessions;
  try {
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
