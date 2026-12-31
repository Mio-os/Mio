import type { StoreApi } from "zustand";
import type { MioBackendClient } from "@/api/mioClient";
import type { ChatMessage, ModelInfo, SessionPermission } from "@/api/types";
import {
  filterSessionsByWorkspace,
  nextThinkingSelection,
  resolveEffectiveModelId,
} from "./chatModelHelpers";
import { applySnapshotPatch, type ChatState } from "./chatServerEvents";
import { findActiveSession, refreshWorkspaceConfig } from "./chatSessionConfigActions";
import {
  bumpAllDomains,
  bumpSessionAllDomains,
  bumpSessionDomain,
  captureSessionDomainVersions,
  clearPendingSessionError,
  clearSessionStreamingPatch,
  getLifecycleTick,
} from "./chatStreamLifecycle";
import {
  bumpHydrateSeq,
  bumpSelectModelSeq,
  bumpSelectSessionSeq,
  bumpSelectThinkingSeq,
  bumpTimelineFetchSeq,
  getHydrateSeq,
  getLastFullTimelineSeq,
  getSelectModelSeq,
  getSelectSessionSeq,
  getSelectThinkingSeq,
  getTimelineFetchSeq,
  markFullTimelineApplied,
  warnFallback,
} from "./chatSyncGuards";
import { mergeCommittedMessage, reconcileServerTimeline } from "./chatTimelineMerge";
import { captureEpoch } from "./epochGuard";
import { readNodeLastWorkspaceId } from "./nodeScopeReset";

type SetState = StoreApi<ChatState>["setState"];
type GetState = StoreApi<ChatState>["getState"];

export interface SessionActionContext {
  set: SetState;
  get: GetState;
  getEpoch: () => number;
  getNodeScopeId: () => string;
}

export const EMPTY_ACTIVE_SESSION_SLICE = {
  activeSessionId: null,
  activeRunId: null,
  viewedSubagent: null,
  activeSubagents: [],
  messages: [],
  versions: {},
  liveReply: null,
  liveView: null,
  liveStats: null,
  activeGoal: null,
  todos: [],
  pendingQueue: [],
  approvalsBySession: {},
  questionsBySession: {},
  pendingApprovals: [],
  pendingQuestions: [],
  loadingTimeline: false,
  bannerError: null,
  bannerErrorRetry: null,
  sessionPermission: "GUARDED" as const,
  permissionChallengeId: null,
};

export async function runHydrateFromClient(
  ctx: SessionActionContext,
  client: MioBackendClient,
): Promise<void> {
  const guard = captureEpoch(ctx.getEpoch);
  const hSeq = bumpHydrateSeq();
  const isCurrent = () => guard.isFresh() && getHydrateSeq() === hSeq;
  const [workspaces, assistants, presets, sessions, providers, models, selection, globalConfig, runs] =
    await Promise.all([
      client.listWorkspaces().catch(warnFallback("hydrate.listWorkspaces", [], isCurrent)),
      client.listAssistants().catch(warnFallback("hydrate.listAssistants", [], isCurrent)),
      typeof client.listPresets === "function"
        ? client.listPresets().catch(warnFallback("hydrate.listPresets", [], isCurrent))
        : Promise.resolve([]),
      client.listSessions(),
      client.listProviders().catch(warnFallback("hydrate.listProviders", [], isCurrent)),
      client.listModels().catch(warnFallback("hydrate.listModels", [], isCurrent)),
      client
        .getSelection()
        .catch(
          warnFallback(
            "hydrate.getSelection",
            { modelId: "", assistantId: "", sessionId: "", restoreLastSession: true },
            isCurrent,
          ),
        ),
      client.getGlobalConfig().catch(warnFallback("hydrate.getGlobalConfig", {}, isCurrent)),
      client.listRuns().catch(warnFallback("hydrate.listRuns", [], isCurrent)),
    ]);
  if (!isCurrent()) return;

  const prevState = ctx.get();
  const savedWsId = prevState.activeWorkspaceId ?? readNodeLastWorkspaceId(ctx.getNodeScopeId());
  const activeWorkspaceId =
    (savedWsId && workspaces.some((w) => w.id === savedWsId) ? savedWsId : null) ??
    workspaces[0]?.id ?? null;
  const scopedSessions = filterSessionsByWorkspace(sessions, workspaces, activeWorkspaceId);
  const keptSub = prevState.viewedSubagent;
  const keptMain = prevState.activeSessionId
    ? scopedSessions.find((s) => s.id === prevState.activeSessionId) ?? null
    : null;
  const preferredSession = keptMain ??
    (selection.restoreLastSession !== false && selection.sessionId
      ? scopedSessions.find((s) => s.id === selection.sessionId)
      : undefined) ?? scopedSessions[0] ?? null;
  const targetSession = keptSub ?? preferredSession;
  const activeGen: Record<string, boolean> = {};
  for (const r of runs) {
    const st = String(r.state || "").toUpperCase();
    if (st === "RUNNING" || st === "QUEUED") activeGen[r.sessionId] = true;
  }

  const effectiveModel = resolveEffectiveModelId(targetSession, globalConfig, selection.modelId, models);
  bumpAllDomains();
  ctx.set({
    workspaces, activeWorkspaceId, assistants, presets, sessions,
    activeSubagents: keptSub ? prevState.activeSubagents : [],
    viewedSubagent: keptSub,
    providers, models, globalConfig,
    selectedModelId: effectiveModel,
    activeSessionId: targetSession?.id ?? null,
    activeRunId: null, messages: [], versions: {},
    liveReply: null, liveView: null, liveStats: null, activeGoal: null,
    todos: [], pendingQueue: [], approvalsBySession: {}, questionsBySession: {},
    pendingApprovals: [], pendingQuestions: [], generatingSessions: activeGen,
    loadingTimeline: false, bannerError: null, bannerErrorRetry: null,
  });
  if (targetSession) {
    await ctx.get().selectSession(client, targetSession.id, keptSub);
    if (!isCurrent()) return;
  }
  void refreshWorkspaceConfig(ctx.set, client, activeWorkspaceId);
}

function patchSessionModelInState(
  s: ChatState,
  sid: string | null,
  modelId: string | null | undefined,
): Partial<ChatState> {
  if (!sid) return {};
  return {
    sessions: s.sessions.map((item) => (item.id === sid ? { ...item, modelId } : item)),
    activeSubagents: s.activeSubagents.map((item) => (item.id === sid ? { ...item, modelId } : item)),
    viewedSubagent:
      s.viewedSubagent?.id === sid ? { ...s.viewedSubagent, modelId } : s.viewedSubagent,
  };
}

export async function runSelectModel(
  ctx: SessionActionContext,
  client: MioBackendClient | null,
  modelId: string,
): Promise<void> {
  const cleanId = modelId.trim();
  if (!cleanId) return;
  if (!client) {
    ctx.set({
      bannerError: "当前未连接到服务器节点，无法切换模型",
      bannerErrorRetry: null,
    });
    return;
  }
  const guard = captureEpoch(ctx.getEpoch);
  const modelSeq = bumpSelectModelSeq();
  const state = ctx.get();
  const sid = state.activeSessionId;
  const curSession = findActiveSession(state);
  const assistantId = curSession?.assistantId ?? "";
  const prevModelId = state.selectedModelId;
  const prevSessionModelId = curSession?.modelId;
  const prevGlobalChatModelId = state.globalConfig?.chatModelId;

  ctx.set((s) => ({
    selectedModelId: cleanId,
    ...patchSessionModelInState(s, sid, cleanId),
    globalConfig:
      !sid && s.globalConfig ? { ...s.globalConfig, chatModelId: cleanId } : s.globalConfig,
    bannerError: null,
    bannerErrorRetry: null,
  }));

  try {
    await Promise.all([
      client.chooseModel(sid, assistantId, cleanId),
      client.updateSelection({ modelId: cleanId }),
    ]);
  } catch (err) {
    guard.apply(() =>
      ctx.set((s) => ({
        ...(getSelectModelSeq() === modelSeq
          ? {
              selectedModelId: s.activeSessionId === sid ? prevModelId : s.selectedModelId,
              ...patchSessionModelInState(s, sid, prevSessionModelId),
              globalConfig:
                !sid && s.globalConfig
                  ? { ...s.globalConfig, chatModelId: prevGlobalChatModelId }
                  : s.globalConfig,
            }
          : {}),
        bannerError: `切换模型失败：${err instanceof Error ? err.message : String(err)}`,
        bannerErrorRetry: null,
      })),
    );
  }
}

export async function runSelectThinkingLevel(
  ctx: SessionActionContext,
  client: MioBackendClient | null,
  index: number,
): Promise<boolean> {
  if (!client) {
    ctx.set({
      bannerError: "当前未连接到服务器节点，无法更新思考档位",
      bannerErrorRetry: null,
    });
    return false;
  }
  const guard = captureEpoch(ctx.getEpoch);
  const thinkSeq = bumpSelectThinkingSeq();
  const state = ctx.get();
  const model = state.models.find((m) => m.id === state.selectedModelId);
  if (!model) {
    ctx.set({
      bannerError: "尚未选择模型，无法更新思考档位",
      bannerErrorRetry: null,
    });
    return false;
  }
  const prevModel = model;
  const nextThinking = nextThinkingSelection(model, state.providers, index);
  const updated: ModelInfo = { ...model, thinking: nextThinking };
  ctx.set((s) => ({
    models: s.models.map((m) => (m.id === updated.id ? updated : m)),
    bannerError: null,
    bannerErrorRetry: null,
  }));
  try {
    const saved = await client.upsertModel(updated);
    return guard.apply(() => {
      if (getSelectThinkingSeq() === thinkSeq) {
        ctx.set((s) => ({
          models: s.models.map((m) => (m.id === saved.id ? saved : m)),
        }));
      }
    });
  } catch (err) {
    guard.apply(() =>
      ctx.set((s) => ({
        ...(getSelectThinkingSeq() === thinkSeq
          ? { models: s.models.map((m) => (m.id === prevModel.id ? prevModel : m)) }
          : {}),
        bannerError: `更新思考档位失败：${err instanceof Error ? err.message : String(err)}`,
        bannerErrorRetry: null,
      })),
    );
    return false;
  }
}

export const DRAFT_FULL_PERMISSION_CHALLENGE = "__draft_full__";

export async function runSelectPermission(
  ctx: SessionActionContext,
  client: MioBackendClient | null,
  mode: SessionPermission,
): Promise<void> {
  const state = ctx.get();
  const sid = state.activeSessionId;
  if (!sid) {
    const wsKey = state.activeWorkspaceId?.trim() || "default";
    const cur = state.draftPermissionByWorkspace[wsKey] ?? "GUARDED";
    if (mode === "FULL" && cur !== "FULL") {
      ctx.set({ permissionChallengeId: DRAFT_FULL_PERMISSION_CHALLENGE });
      return;
    }
    ctx.set((s) => {
      const nextPerms = { ...s.draftPermissionByWorkspace };
      if (mode === "GUARDED") delete nextPerms[wsKey];
      else nextPerms[wsKey] = mode;
      return {
        draftPermissionByWorkspace: nextPerms,
        sessionPermission: mode,
        permissionChallengeId: null,
      };
    });
    return;
  }
  if (!client) {
    ctx.set({
      bannerError: "当前未连接到服务器节点，无法修改已有会话的权限模式",
      bannerErrorRetry: null,
    });
    return;
  }
  const guard = captureEpoch(ctx.getEpoch);
  try {
    const res = await client.requestSessionPermission(sid, mode);
    guard.apply(() => {
      if (ctx.get().activeSessionId === sid) {
        bumpSessionDomain(sid, "permission");
        ctx.set({ sessionPermission: res.mode, permissionChallengeId: res.challengeId ?? null });
      }
    });
  } catch (err) {
    guard.apply(() =>
      ctx.set({ bannerError: `切换权限失败：${err instanceof Error ? err.message : String(err)}`, bannerErrorRetry: null }),
    );
  }
}

export async function runConfirmPermission(
  ctx: SessionActionContext,
  client: MioBackendClient | null,
): Promise<void> {
  const { activeSessionId: sid, permissionChallengeId: cid, activeWorkspaceId } = ctx.get();
  if (!sid && cid === DRAFT_FULL_PERMISSION_CHALLENGE) {
    const wsKey = activeWorkspaceId?.trim() || "default";
    ctx.set((s) => ({
      draftPermissionByWorkspace: { ...s.draftPermissionByWorkspace, [wsKey]: "FULL" },
      sessionPermission: "FULL",
      permissionChallengeId: null,
    }));
    return;
  }
  if (!sid || !cid) return;
  if (!client) {
    ctx.set({
      bannerError: "当前未连接到服务器节点，无法确认已有会话的权限模式",
      bannerErrorRetry: null,
    });
    return;
  }
  const guard = captureEpoch(ctx.getEpoch);
  try {
    const res = await client.confirmSessionPermission(sid, cid);
    guard.apply(() => {
      if (ctx.get().activeSessionId === sid) {
        bumpSessionDomain(sid, "permission");
        ctx.set({ sessionPermission: res.mode, permissionChallengeId: res.challengeId ?? null });
      }
    });
  } catch (err) {
    guard.apply(() =>
      ctx.set({ bannerError: `确认权限失败：${err instanceof Error ? err.message : String(err)}`, bannerErrorRetry: null }),
    );
  }
}

function resolveSelectSessionTimeline(
  s: ChatState,
  timeline: { messages: ChatMessage[]; versions: Record<string, string[]> },
  timelineUnchanged: boolean,
  newerFullApplied: boolean,
  hadExistingMessages: boolean,
): { messages: ChatMessage[]; versions: Record<string, string[]>; appliedFull: boolean } {
  if (newerFullApplied) {
    return { messages: s.messages, versions: s.versions, appliedFull: false };
  }
  const hasOptimistic = s.messages.some((m) => m.id.startsWith("optimistic-"));
  if (timelineUnchanged) {
    if (!hasOptimistic) {
      return { messages: timeline.messages, versions: timeline.versions, appliedFull: true };
    }
    const rec = reconcileServerTimeline(s.messages, s.versions, timeline.messages, timeline.versions);
    return rec.reconciled
      ? { messages: rec.messages, versions: rec.versions, appliedFull: true }
      : { messages: s.messages, versions: s.versions, appliedFull: false };
  }
  // 同会话重载期间若已有 SSE 增量更新（如原地编辑 m1_v1 -> m1_v2），保留较新本地时间线，绝不回退为旧快照
  if (hadExistingMessages) {
    return { messages: s.messages, versions: s.versions, appliedFull: false };
  }
  let curMsgs = timeline.messages;
  let curVers = timeline.versions;
  for (const liveMsg of s.messages) {
    if (liveMsg.id.startsWith("optimistic-")) continue;
    const merged = mergeCommittedMessage(curMsgs, curVers, liveMsg);
    curMsgs = merged.messages;
    curVers = merged.versions;
  }
  if (!hasOptimistic) {
    return { messages: curMsgs, versions: curVers, appliedFull: false };
  }
  const rec = reconcileServerTimeline(s.messages, s.versions, curMsgs, curVers);
  return rec.reconciled
    ? { messages: rec.messages, versions: rec.versions, appliedFull: false }
    : { messages: s.messages, versions: s.versions, appliedFull: false };
}

export async function runSelectSession(
  ctx: SessionActionContext,
  client: MioBackendClient | null,
  sessionId: string | null,
  subagentMeta: ChatState["viewedSubagent"] = null,
): Promise<void> {
  const guard = captureEpoch(ctx.getEpoch);
  const selSeq = bumpSelectSessionSeq();
  const tlSeq = bumpTimelineFetchSeq();
  const isCurrentSel = () => guard.isFresh() && getSelectSessionSeq() === selSeq;
  const prevId = ctx.get().activeSessionId;
  if (client && prevId && prevId !== sessionId) {
    client
      .unwatchSession(prevId)
      .catch(warnFallback("selectSession.unwatchSession", undefined, guard.isFresh));
  }
  if (!sessionId) {
    if (prevId) bumpSessionAllDomains(prevId);
    bumpAllDomains();
    ctx.set({ ...EMPTY_ACTIVE_SESSION_SLICE });
    return;
  }
  const state = ctx.get();
  const targetMain = state.sessions.find((s) => s.id === sessionId) ?? null;
  const matchedSub =
    subagentMeta ??
    (!targetMain ? (state.activeSubagents.find((s) => s.id === sessionId) ?? null) : null);
  const targetSession = targetMain ?? matchedSub;
  const nextModelId = resolveEffectiveModelId(
    targetSession,
    state.globalConfig,
    state.selectedModelId,
    state.models,
  );
  const hadExistingMessages = prevId === sessionId && state.messages.length > 0;
  if (prevId && prevId !== sessionId) bumpSessionAllDomains(prevId);
  bumpSessionAllDomains(sessionId);
  ctx.set({
    activeSessionId: sessionId,
    activeRunId: null,
    viewedSubagent: targetMain ? null : matchedSub,
    selectedModelId: nextModelId,
    messages: prevId === sessionId ? state.messages : [],
    versions: prevId === sessionId ? state.versions : {},
    loadingTimeline: true,
    bannerError: null,
    bannerErrorRetry: null,
    liveReply: state.liveReply?.sessionId === sessionId ? state.liveReply : null,
    liveView: null,
    liveStats: null,
    activeGoal: null,
    todos: [],
    pendingQueue: [],
    approvalsBySession: {},
    questionsBySession: {},
    pendingApprovals: [],
    pendingQuestions: [],
    permissionChallengeId: null,
  });
  if (!client) {
    ctx.set({ loadingTimeline: false });
    return;
  }
  try {
    clearPendingSessionError(sessionId);
    if (targetMain) {
      client
        .updateSelection({ sessionId })
        .catch(warnFallback("selectSession.updateSelection", undefined, guard.isFresh));
    }
    const parentForSubs = matchedSub?.parentSessionId || sessionId;
    const snapStartTick = getLifecycleTick();
    const domainVersions = captureSessionDomainVersions(sessionId);
    const [snap, timeline, subs] = await Promise.all([
      client.watchSession(sessionId).catch(warnFallback("selectSession.watchSession", null, isCurrentSel)),
      client.getTimeline(sessionId),
      client
        .listSubagentSessions(parentForSubs)
        .catch(warnFallback("selectSession.listSubagentSessions", [], isCurrentSel)),
    ]);
    if (!isCurrentSel() || ctx.get().activeSessionId !== sessionId) return;
    const timelineUnchanged = getTimelineFetchSeq() === tlSeq;
    const newerFullApplied = !timelineUnchanged && getLastFullTimelineSeq() > tlSeq;
    let appliedFull = false;
    ctx.set((s) => {
      const resolved = resolveSelectSessionTimeline(
        s,
        timeline,
        timelineUnchanged,
        newerFullApplied,
        hadExistingMessages,
      );
      appliedFull = resolved.appliedFull;
      return {
        messages: resolved.messages,
        versions: resolved.versions,
        activeSubagents: subs,
        loadingTimeline: false,
        ...(snap
          ? applySnapshotPatch({ ...s, messages: resolved.messages }, sessionId, snap, {
              startedAtTick: snapStartTick,
              domainVersions,
            })
          : {}),
      };
    });
    if (appliedFull) {
      markFullTimelineApplied(tlSeq);
    }
  } catch (err) {
    if (!isCurrentSel() || ctx.get().activeSessionId !== sessionId) return;
    ctx.set({
      loadingTimeline: false,
      bannerError: err instanceof Error ? err.message : String(err),
      bannerErrorRetry: null,
    });
  }
}

export async function runStopSession(
  ctx: SessionActionContext,
  client: MioBackendClient | null,
  sessionId: string,
): Promise<boolean> {
  if (!client || !sessionId) return false;
  const guard = captureEpoch(ctx.getEpoch);
  try {
    const stopped = await client.stopSession(sessionId);
    if (!guard.isFresh()) return false;
    if (!stopped) {
      bumpSessionDomain(sessionId, "liveState");
      bumpSessionDomain(sessionId, "interactions");
      ctx.set((s) => ({
        ...clearSessionStreamingPatch(s, sessionId),
        ...(s.activeSessionId === sessionId ? { activeGoal: null } : {}),
      }));
      if (ctx.get().activeSessionId === sessionId && typeof client.getTimeline === "function") {
        const fetchSeq = bumpTimelineFetchSeq();
        const tl = await client
          .getTimeline(sessionId)
          .catch(warnFallback("stopSession.getTimeline", null, guard.isFresh));
        guard.apply(() => {
          if (tl && ctx.get().activeSessionId === sessionId && getTimelineFetchSeq() === fetchSeq) {
            let didReconcile = false;
            ctx.set((s) => {
              const rec = reconcileServerTimeline(s.messages, s.versions, tl.messages, tl.versions);
              didReconcile = rec.reconciled;
              return rec.reconciled ? { messages: rec.messages, versions: rec.versions } : {};
            });
            if (didReconcile) markFullTimelineApplied(fetchSeq);
          }
        });
      }
    }
    return true;
  } catch (err) {
    guard.apply(() =>
      ctx.set({ bannerError: err instanceof Error ? err.message : String(err), bannerErrorRetry: null }),
    );
    return false;
  }
}

export async function runStopCurrent(
  ctx: SessionActionContext,
  client: MioBackendClient | null,
): Promise<void> {
  const sid = ctx.get().activeSessionId;
  if (!sid) return;
  await runStopSession(ctx, client, sid);
}
