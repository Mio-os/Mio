import type { StoreApi } from "zustand";
import { BUILTIN_PRESET_ID } from "@/api/configTypes";
import type { MioBackendClient } from "@/api/mioClient";
import type {
  CompressResponse,
  SessionConfig,
  SessionPermission,
  WorkspaceConfig,
} from "@/api/types";
import type { ChatState } from "./chatServerEvents";
import {
  bumpSessionDomain,
  flattenBySession,
  isSessionDomainCurrent,
} from "./chatStreamLifecycle";
import {
  bumpTimelineFetchSeq,
  getTimelineFetchSeq,
  markFullTimelineApplied,
} from "./chatSyncGuards";
import { reconcileServerTimeline } from "./chatTimelineMerge";
import { captureEpoch } from "./epochGuard";

type SetState = StoreApi<ChatState>["setState"];
type GetState = StoreApi<ChatState>["getState"];

export type EffectiveSessionConfigInput = Pick<
  ChatState,
  "activeSessionId" | "sessions" | "globalConfig"
> & {
  activeWorkspaceId?: string | null;
  activeSubagents?: ChatState["activeSubagents"];
  viewedSubagent?: ChatState["viewedSubagent"];
  workspaceConfigs?: Record<string, WorkspaceConfig>;
  draftConfigByWorkspace?: Record<string, Partial<SessionConfig>>;
};

let configNodeEpoch = 0;
const sessionConfigQueues = new Map<string, Promise<void>>();
const compressInFlight = new Set<string>();
const assistantSeqBySession = new Map<string, number>();

export function bumpConfigNodeEpoch(): void {
  configNodeEpoch += 1;
  sessionConfigQueues.clear();
  compressInFlight.clear();
  assistantSeqBySession.clear();
}

export function getConfigNodeEpoch(): number {
  return configNodeEpoch;
}

/** 清理已删除工作区的配置与草稿缓存（供 deleteWorkspace 与 SSE workspace 失效复用）。 */
export function pruneWorkspaceCaches(
  state: Partial<Pick<ChatState, "workspaceConfigs" | "draftConfigByWorkspace" | "draftPermissionByWorkspace">>,
  keepWorkspaceIds: ReadonlySet<string>,
): Pick<ChatState, "workspaceConfigs" | "draftConfigByWorkspace" | "draftPermissionByWorkspace"> {
  const nextConfigs: Record<string, WorkspaceConfig> = {};
  for (const [k, v] of Object.entries(state.workspaceConfigs ?? {})) {
    if (keepWorkspaceIds.has(k)) nextConfigs[k] = v;
  }
  const nextDrafts: Record<string, Partial<SessionConfig>> = {};
  for (const [k, v] of Object.entries(state.draftConfigByWorkspace ?? {})) {
    if (keepWorkspaceIds.has(k)) nextDrafts[k] = v;
  }
  const nextDraftPerms: Record<string, SessionPermission> = {};
  for (const [k, v] of Object.entries(state.draftPermissionByWorkspace ?? {})) {
    if (keepWorkspaceIds.has(k)) nextDraftPerms[k] = v;
  }
  return {
    workspaceConfigs: nextConfigs,
    draftConfigByWorkspace: nextDrafts,
    draftPermissionByWorkspace: nextDraftPerms,
  };
}

/** 统一解析当前生效会话权限：已建会话读运行态 `sessionPermission`，未落户新会话读当前工作区软配置权限草稿。 */
export function resolveEffectivePermission(
  state: Pick<ChatState, "activeSessionId" | "sessionPermission" | "activeWorkspaceId"> & {
    draftPermissionByWorkspace?: Record<string, SessionPermission>;
  },
): SessionPermission {
  if (state.activeSessionId) return state.sessionPermission;
  const wsKey = draftKeyOf(state.activeWorkspaceId);
  return state.draftPermissionByWorkspace?.[wsKey] ?? "GUARDED";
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

export function findActiveSession(state: EffectiveSessionConfigInput) {
  const sid = state.activeSessionId;
  if (!sid) return null;
  const main = state.sessions.find((s) => s.id === sid);
  if (main) return main;
  const sub = state.activeSubagents?.find((s) => s.id === sid);
  if (sub) return sub;
  if (state.viewedSubagent?.id === sid) return state.viewedSubagent;
  return null;
}

function findSessionConfigById(state: ChatState, sid: string): SessionConfig | null | undefined {
  const target =
    state.sessions.find((s) => s.id === sid) ??
    state.activeSubagents.find((s) => s.id === sid) ??
    (state.viewedSubagent?.id === sid ? state.viewedSubagent : null);
  return target?.config;
}

function patchSessionConfigInState(
  s: ChatState,
  sid: string,
  nextConfig: SessionConfig | null | undefined,
): Partial<ChatState> {
  return {
    sessions: s.sessions.map((item) =>
      item.id === sid ? { ...item, config: nextConfig } : item,
    ),
    activeSubagents: s.activeSubagents.map((item) =>
      item.id === sid ? { ...item, config: nextConfig } : item,
    ),
    viewedSubagent:
      s.viewedSubagent?.id === sid
        ? { ...s.viewedSubagent, config: nextConfig }
        : s.viewedSubagent,
  };
}

/**
 * 三层合并当前会话有效配置：
 * - 已建主会话或正在查看的子代理会话：直接读取该会话独立物化副本（兼容旧稀疏行按 global 兜底）；
 * - 未落户新会话：Workspace[ws].effective（缺省回退 globalConfig）⊕ 当前工作区临时稀疏草稿。
 */
export function resolveEffectiveSessionConfig(state: EffectiveSessionConfigInput): SessionConfig {
  const active = findActiveSession(state);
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
  const guard = captureEpoch(getConfigNodeEpoch);
  try {
    const cfg = await client.getWorkspaceConfig(ws);
    guard.apply(() => {
      set((s) =>
        s.workspaces.length === 0 || s.workspaces.some((w) => w.id === ws)
          ? { workspaceConfigs: { ...s.workspaceConfigs, [ws]: cfg } }
          : {},
      );
    });
  } catch (err) {
    guard.apply(() => {
      console.warn(`[chatSessionConfig] 刷新工作区默认配置失败(${ws}):`, err);
    });
  }
}

/**
 * 三层配置写入（1:1 对齐安卓 `SessionConfigAccess.kt`）：
 * - 已有会话/子代理：按 `sid` 串行排队，基于最新 Store 状态计算 `next` 并仅回滚目标会话的 `config`（绝不误覆盖整张 `sessions[]`）；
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
    for (const [k, rawV] of Object.entries(patch)) {
      if (k === "workspaceId") continue;
      const v = k === "presetId" && typeof rawV === "string" ? rawV.trim() || BUILTIN_PRESET_ID : rawV;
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
  const guard = captureEpoch(getConfigNodeEpoch);
  const prevTask = sessionConfigQueues.get(sid);

  const execute = async (): Promise<SessionConfig | null> => {
    if (prevTask) {
      await prevTask;
    }
    if (!guard.isFresh()) return null;
    const fresh = get();
    const prevConfig = findSessionConfigById(fresh, sid);
    const merged: SessionConfig = {
      ...resolveEffectiveSessionConfig({ ...fresh, activeSessionId: sid }),
      ...patch,
    };
    if (typeof merged.presetId === "string" && !merged.presetId.trim()) {
      merged.presetId = BUILTIN_PRESET_ID;
    }
    set((s) => ({
      ...patchSessionConfigInState(s, sid, merged),
      bannerError: null,
      bannerErrorRetry: null,
    }));
    try {
      const saved = await client.updateSessionConfig(sid, merged);
      return guard.apply(() => {
        set((s) => patchSessionConfigInState(s, sid, saved));
      })
        ? saved
        : null;
    } catch (err) {
      guard.apply(() => {
        set((s) => ({
          ...patchSessionConfigInState(s, sid, prevConfig),
          bannerError: `保存配置失败：${err instanceof Error ? err.message : String(err)}`,
          bannerErrorRetry: null,
        }));
      });
      return null;
    }
  };

  const resultPromise = execute();
  const settled = resultPromise.then(
    () => undefined,
    () => undefined,
  );
  const tracked = settled.finally(() => {
    if (sessionConfigQueues.get(sid) === tracked) {
      sessionConfigQueues.delete(sid);
    }
  });
  sessionConfigQueues.set(sid, tracked);
  return resultPromise;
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
    if (k !== "workspaceId" && v !== undefined) {
      filtered[k] = k === "presetId" && typeof v === "string" ? v.trim() || BUILTIN_PRESET_ID : v;
    }
  }
  if (Object.keys(filtered).length === 0) return false;
  const guard = captureEpoch(getConfigNodeEpoch);
  try {
    const saved = await client.updateWorkspaceConfig(wsKey, filtered);
    return guard.apply(() => {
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
    });
  } catch (err) {
    guard.apply(() => {
      set({
        bannerError: `设为工作区默认失败：${err instanceof Error ? err.message : String(err)}`,
        bannerErrorRetry: null,
      });
    });
    return false;
  }
}

export function runResetDraftToWorkspaceDefault(set: SetState, get: GetState): void {
  const wsKey = draftKeyOf(get().activeWorkspaceId);
  set((s) => {
    const nextDrafts = { ...s.draftConfigByWorkspace };
    delete nextDrafts[wsKey];
    const nextDraftPerms = { ...s.draftPermissionByWorkspace };
    delete nextDraftPerms[wsKey];
    return {
      draftConfigByWorkspace: nextDrafts,
      draftPermissionByWorkspace: nextDraftPerms,
      sessionPermission: "GUARDED",
      permissionChallengeId: null,
    };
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
  const guard = captureEpoch(getConfigNodeEpoch);
  const prevTask = sessionConfigQueues.get(sid);
  const execute = async (): Promise<SessionConfig | null> => {
    if (prevTask) {
      await prevTask;
    }
    if (!guard.isFresh()) return null;
    try {
      const reset = await client.resetSessionConfig(sid);
      return guard.apply(() => {
        set((s) => ({
          ...patchSessionConfigInState(s, sid, reset),
          bannerError: null,
          bannerErrorRetry: null,
        }));
      })
        ? reset
        : null;
    } catch (err) {
      guard.apply(() => {
        set({
          bannerError: `重置会话配置失败：${err instanceof Error ? err.message : String(err)}`,
          bannerErrorRetry: null,
        });
      });
      return null;
    }
  };
  const resultPromise = execute();
  const settled = resultPromise.then(
    () => undefined,
    () => undefined,
  );
  const tracked = settled.finally(() => {
    if (sessionConfigQueues.get(sid) === tracked) {
      sessionConfigQueues.delete(sid);
    }
  });
  sessionConfigQueues.set(sid, tracked);
  return resultPromise;
}

export async function runSetSessionAssistant(
  set: SetState,
  get: GetState,
  client: MioBackendClient | null,
  assistantId: string,
): Promise<boolean> {
  const sid = get().activeSessionId;
  if (!sid) {
    const saved = await runUpdateSessionConfig(set, get, client, { defaultAssistantId: assistantId });
    return saved !== null;
  }
  if (!client) return false;
  const guard = captureEpoch(getConfigNodeEpoch);
  const seq = (assistantSeqBySession.get(sid) ?? 0) + 1;
  assistantSeqBySession.set(sid, seq);
  const prevState = get();
  const prevAssistantId =
    prevState.sessions.find((item) => item.id === sid)?.assistantId ??
    prevState.activeSubagents.find((item) => item.id === sid)?.assistantId ??
    (prevState.viewedSubagent?.id === sid ? prevState.viewedSubagent.assistantId : "");
  const patchAssistant = (s: ChatState, nextAssistantId: string): Partial<ChatState> => ({
    sessions: s.sessions.map((item) =>
      item.id === sid ? { ...item, assistantId: nextAssistantId } : item,
    ),
    activeSubagents: s.activeSubagents.map((item) =>
      item.id === sid ? { ...item, assistantId: nextAssistantId } : item,
    ),
    viewedSubagent:
      s.viewedSubagent?.id === sid
        ? { ...s.viewedSubagent, assistantId: nextAssistantId }
        : s.viewedSubagent,
  });
  try {
    set((s) => ({
      ...patchAssistant(s, assistantId),
      bannerError: null,
      bannerErrorRetry: null,
    }));
    await client.setSessionAssistant(sid, assistantId);
    return guard.isFresh();
  } catch (err) {
    guard.apply(() => {
      set((s) => ({
        ...(assistantSeqBySession.get(sid) === seq ? patchAssistant(s, prevAssistantId) : {}),
        bannerError: `切换会话助手失败：${err instanceof Error ? err.message : String(err)}`,
        bannerErrorRetry: null,
      }));
    });
    return false;
  }
}

export async function runCompressSession(
  set: SetState,
  get: GetState,
  client: MioBackendClient | null,
): Promise<CompressResponse | null> {
  const sid = get().activeSessionId;
  if (!client || !sid || compressInFlight.has(sid)) return null;
  const guard = captureEpoch(getConfigNodeEpoch);
  compressInFlight.add(sid);
  set({ bannerError: null, bannerErrorRetry: null });
  try {
    const res = await client.compressSession(sid);
    if (!guard.isFresh()) return null;
    if (res.foldedCount > 0 || (res.chain && res.chain.length > 0)) {
      const fetchSeq = bumpTimelineFetchSeq();
      const tl = await client.getTimeline(sid);
      return guard.apply(() => {
        if (get().activeSessionId === sid && getTimelineFetchSeq() === fetchSeq) {
          let didReconcile = false;
          set((s) => {
            const rec = reconcileServerTimeline(s.messages, s.versions, tl.messages, tl.versions);
            if (!rec.reconciled) return {};
            didReconcile = true;
            return { messages: rec.messages, versions: rec.versions };
          });
          if (didReconcile) {
            markFullTimelineApplied(fetchSeq);
          }
        }
      })
        ? res
        : null;
    }
    return res;
  } catch (err) {
    guard.apply(() => {
      set({
        bannerError: `压缩上下文失败：${err instanceof Error ? err.message : String(err)}`,
        bannerErrorRetry: null,
      });
    });
    return null;
  } finally {
    if (guard.isFresh()) {
      compressInFlight.delete(sid);
    }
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
  const guard = captureEpoch(getConfigNodeEpoch);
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
    if (!guard.isFresh()) return;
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
  const guard = captureEpoch(getConfigNodeEpoch);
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
    if (!guard.isFresh()) return;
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
