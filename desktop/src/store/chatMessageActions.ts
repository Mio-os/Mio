import type { StoreApi } from "zustand";
import type { MioBackendClient } from "@/api/mioClient";
import type { ChatMessage, ChatMessagePart } from "@/api/types";
import { filterSessionsByWorkspace, resolveEffectiveModelId } from "./chatModelHelpers";
import { applySnapshotPatch, makeClientId, type ChatState } from "./chatServerEvents";
import { getConfigNodeEpoch } from "./chatSessionConfigActions";
export {
  runDeletePending,
  runEnqueueMessage,
  runPromotePending,
  runStopAndSendPending,
} from "./chatPendingActions";
import {
  bumpSessionAllDomains,
  bumpSessionDomain,
  captureSessionDomainVersions,
  consumePendingSessionError,
  flattenBySession,
  getLifecycleTick,
  isRunOrReplyTerminated,
} from "./chatStreamLifecycle";
import { reconcileServerTimeline } from "./chatTimelineMerge";

type SetState = StoreApi<ChatState>["setState"];
type GetState = StoreApi<ChatState>["getState"];

/** 取消待确认的 FULL 权限升级挑战。 */
export async function runCancelPermission(
  set: SetState,
  get: GetState,
  client: MioBackendClient | null,
): Promise<void> {
  const { activeSessionId: sid, permissionChallengeId: cid } = get();
  if (!client || !sid || !cid) {
    set({ permissionChallengeId: null });
    return;
  }
  try {
    const res = await client.cancelSessionPermission(sid, cid);
    if (get().activeSessionId === sid) {
      bumpSessionDomain(sid, "permission");
      set({
        sessionPermission: res.mode,
        permissionChallengeId: res.challengeId ?? null,
      });
    }
  } catch (err) {
    set({
      bannerError: `取消权限挑战失败：${err instanceof Error ? err.message : String(err)}`,
      bannerErrorRetry: null,
    });
  }
}

/** 刷新当前父会话的子代理列表（供跨会话审批转发与后台中心共享）。 */
export async function runRefreshSubagents(
  set: SetState,
  get: GetState,
  client: MioBackendClient | null,
  parentSessionId?: string | null,
): Promise<void> {
  const state = get();
  const targetParent =
    parentSessionId ?? state.viewedSubagent?.parentSessionId ?? state.activeSessionId;
  if (!client || !targetParent) {
    set({ activeSubagents: [] });
    return;
  }
  try {
    const subs = await client.listSubagentSessions(targetParent);
    const cur = get();
    const stillMatches =
      (cur.viewedSubagent?.parentSessionId ?? cur.activeSessionId) === targetParent;
    if (stillMatches) {
      set({ activeSubagents: subs });
    }
  } catch {
    // 后台中心弹窗会展示显式错误，这里静默保留上次已知子代理清单避免打断主聊天
  }
}

/** 分支会话：克隆完整对话与配置并立即切换过去。 */
export async function runBranchSession(
  set: SetState,
  get: GetState,
  client: MioBackendClient | null,
  sessionId?: string | null,
): Promise<string | null> {
  const targetSid = sessionId ?? get().activeSessionId;
  if (!client || !targetSid) return null;
  try {
    const res = await client.branchSession(targetSid);
    const newId = res.sessionId ?? null;
    if (!newId) return null;
    const sessions = await client.listSessions();
    set({ sessions, bannerError: null, bannerErrorRetry: null });
    await get().selectSession(client, newId);
    return newId;
  } catch (err) {
    set({
      bannerError: `创建会话分支失败：${err instanceof Error ? err.message : String(err)}`,
      bannerErrorRetry: null,
    });
    return null;
  }
}

/** 编辑单条消息文本并刷新时间线。 */
export async function runEditMessage(
  set: SetState,
  get: GetState,
  client: MioBackendClient | null,
  messageId: string,
  text: string,
): Promise<boolean> {
  const sid = get().activeSessionId;
  const clean = text.trim();
  if (!client || !sid || !clean) return false;
  try {
    await client.editMessage(sid, messageId, clean);
    const tl = await client.getTimeline(sid);
    if (get().activeSessionId === sid) {
      set({ messages: tl.messages, versions: tl.versions, bannerError: null, bannerErrorRetry: null });
    }
    return true;
  } catch (err) {
    set({
      bannerError: `编辑消息失败：${err instanceof Error ? err.message : String(err)}`,
      bannerErrorRetry: null,
    });
    return false;
  }
}

/** 重置某条消息之后的全部后续对话并刷新时间线。 */
export async function runResetAfterMessage(
  set: SetState,
  get: GetState,
  client: MioBackendClient | null,
  messageId: string,
): Promise<void> {
  const sid = get().activeSessionId;
  if (!client || !sid) return;
  try {
    await client.resetAfterMessage(messageId);
    const tl = await client.getTimeline(sid);
    if (get().activeSessionId === sid) {
      set({ messages: tl.messages, versions: tl.versions, bannerError: null, bannerErrorRetry: null });
    }
  } catch (err) {
    set({
      bannerError: `重置后续消息失败：${err instanceof Error ? err.message : String(err)}`,
      bannerErrorRetry: null,
    });
  }
}

/** 展开上下文压缩摘要，恢复被折叠的原始对话消息。 */
export async function runUnfoldSummary(
  set: SetState,
  get: GetState,
  client: MioBackendClient | null,
  summaryId: string,
): Promise<void> {
  const sid = get().activeSessionId;
  if (!client || !sid) return;
  try {
    await client.unfoldSummary(summaryId);
    const tl = await client.getTimeline(sid);
    if (get().activeSessionId === sid) {
      set({ messages: tl.messages, versions: tl.versions, bannerError: null, bannerErrorRetry: null });
    }
  } catch (err) {
    set({
      bannerError: `展开摘要失败：${err instanceof Error ? err.message : String(err)}`,
      bannerErrorRetry: null,
    });
  }
}

/** 发送用户消息（支持文本 + 图片/文档多模态分片），并在需要时自动同步选中模型与懒建会话。 */
export async function runSendMessage(
  set: SetState,
  get: GetState,
  client: MioBackendClient | null,
  rawText: string,
  extraParts: ChatMessagePart[] = [],
): Promise<void> {
  const text = rawText.trim();
  const parts: ChatMessagePart[] = [...extraParts];
  if (text) parts.push({ type: "text", content: text });
  if (parts.length === 0) return;
  if (!client) {
    set({ bannerError: "请先在「设置 → 服务器节点」中连接真实服务器。", bannerErrorRetry: null });
    return;
  }

  const state = get();
  const validIds = new Set(state.models.map((m) => m.id));
  const effectiveModelId =
    state.selectedModelId && validIds.has(state.selectedModelId)
      ? state.selectedModelId
      : resolveEffectiveModelId(null, state.globalConfig, "", state.models);

  if (!effectiveModelId) {
    set({
      bannerError: "尚未选择模型，请先在「设置 → 提供商 → 通用模型」中添加并选择模型。",
      bannerErrorRetry: null,
    });
    return;
  }

  const activeSid = state.activeSessionId;
  const curSession = activeSid ? state.sessions.find((s) => s.id === activeSid) : null;

  if (activeSid && curSession?.modelId !== effectiveModelId) {
    try {
      await Promise.all([
        client.chooseModel(activeSid, curSession?.assistantId ?? "", effectiveModelId),
        client.updateSelection({ modelId: effectiveModelId }),
      ]);
      set((s) => ({
        selectedModelId: effectiveModelId,
        sessions: s.sessions.map((item) =>
          item.id === activeSid ? { ...item, modelId: effectiveModelId } : item,
        ),
      }));
    } catch (err) {
      set({
        bannerError: `同步模型到服务端失败：${err instanceof Error ? err.message : String(err)}`,
        bannerErrorRetry: null,
      });
      return;
    }
  } else if (state.selectedModelId !== effectiveModelId) {
    set({ selectedModelId: effectiveModelId });
    client.updateSelection({ modelId: effectiveModelId }).catch(() => {});
  }

  const requestId = makeClientId("req");
  const optimisticUser: ChatMessage = {
    id: makeClientId("optimistic"),
    role: "User",
    parts,
    slotOrder: 0,
    versionIndex: 0,
    isSelected: true,
    source: "user",
    createdAt: Date.now(),
  };
  const prevMessages = get().messages;
  const prevVersions = get().versions;

  const pendingKey = activeSid || "__new__";
  set((s) => ({
    messages: [...prevMessages, optimisticUser],
    versions: {},
    bannerError: null,
    bannerErrorRetry: null,
    generatingSessions: { ...s.generatingSessions, [pendingKey]: true },
  }));

  const sendStartTick = getLifecycleTick();
  const startNodeEpoch = getConfigNodeEpoch();
  const activeWsKey = state.activeWorkspaceId?.trim() || "default";
  const pendingDraft = !activeSid ? state.draftConfigByWorkspace[activeWsKey] : undefined;
  const draftToSend = pendingDraft && Object.keys(pendingDraft).length > 0 ? pendingDraft : undefined;
  try {
    const resp = await client.sendMessage({
      sessionId: activeSid,
      workspaceId: activeWsKey,
      draftConfig: draftToSend,
      assistantId: curSession?.assistantId ?? "",
      modelId: effectiveModelId,
      text,
      parts,
      requestId,
    });
    if (getConfigNodeEpoch() !== startNodeEpoch) return;
    if (!resp.accepted) {
      set((s) => {
        const nextGen = { ...s.generatingSessions };
        delete nextGen[pendingKey];
        const stillSame = s.activeSessionId === activeSid && (s.activeWorkspaceId?.trim() || "default") === activeWsKey;
        return {
          ...(stillSame ? { messages: prevMessages, versions: prevVersions } : {}),
          generatingSessions: nextGen,
          bannerError: resp.message || "发送被服务端拒绝",
          bannerErrorRetry: null,
        };
      });
      return;
    }

    const targetSid = resp.sessionId || activeSid;
    if (targetSid) {
      const alreadyTerminated = isRunOrReplyTerminated(targetSid, resp.runId, requestId, sendStartTick);
      const pendingErr = consumePendingSessionError(targetSid, resp.runId, sendStartTick);
      set((s) => {
        const nextGen = { ...s.generatingSessions };
        delete nextGen["__new__"];
        if (alreadyTerminated) delete nextGen[targetSid];
        else nextGen[targetSid] = true;
        const nextDrafts = !activeSid
          ? Object.fromEntries(Object.entries(s.draftConfigByWorkspace).filter(([k]) => k !== activeWsKey))
          : s.draftConfigByWorkspace;
        const stillSame = s.activeSessionId === activeSid && (s.activeWorkspaceId?.trim() || "default") === activeWsKey;
        return {
          ...(stillSame ? { activeSessionId: targetSid, activeRunId: alreadyTerminated ? null : (resp.runId || null) } : {}),
          generatingSessions: nextGen,
          draftConfigByWorkspace: nextDrafts,
          ...(stillSame && alreadyTerminated
            ? { liveReply: s.liveReply?.sessionId === targetSid ? null : s.liveReply, liveView: null, liveStats: null }
            : {}),
          ...(pendingErr && !s.bannerError
            ? { bannerError: pendingErr, bannerErrorRetry: { sessionId: targetSid, error: pendingErr } }
            : {}),
        };
      });
      const expectedUserMsgId = `user_${requestId}`;
      const shouldFetchInitialTimeline =
        !activeSid || alreadyTerminated || get().messages.some((m) => m.id.startsWith("optimistic-"));
      const domainVersions = captureSessionDomainVersions(targetSid);
      const [snap, sessions, initialTl] = await Promise.all([
        client.watchSession(targetSid).catch(() => null),
        client.listSessions().catch(() => null),
        shouldFetchInitialTimeline
          ? client.getTimeline(targetSid).catch(() => null)
          : Promise.resolve(null),
      ]);
      if (getConfigNodeEpoch() !== startNodeEpoch) return;
      const lateErr = consumePendingSessionError(targetSid, resp.runId, sendStartTick);
      set((s) => {
        const patch: Partial<ChatState> = {
          ...(sessions ? { sessions } : {}),
          ...(snap
            ? applySnapshotPatch(s, targetSid, snap, {
                startedAtTick: sendStartTick,
                domainVersions,
              })
            : {}),
          ...(lateErr && !s.bannerError
            ? {
                bannerError: lateErr,
                bannerErrorRetry: { sessionId: targetSid, error: lateErr },
              }
            : {}),
        };
        if (initialTl && s.activeSessionId === targetSid) {
          const reconciled = reconcileServerTimeline(
            s.messages,
            s.versions,
            initialTl.messages,
            initialTl.versions,
            expectedUserMsgId,
          );
          if (reconciled.reconciled) {
            patch.messages = reconciled.messages;
            patch.versions = reconciled.versions;
          }
        }
        return patch;
      });
      const runEnded =
        alreadyTerminated ||
        !get().generatingSessions[targetSid] ||
        (snap !== null && !snap.running);
      if (
        get().activeSessionId === targetSid &&
        (runEnded || get().messages.some((m) => m.id.startsWith("optimistic-")))
      ) {
        const tl = await client.getTimeline(targetSid).catch(() => null);
        if (tl && get().activeSessionId === targetSid) {
          set((s) => {
            const reconciled = reconcileServerTimeline(
              s.messages,
              s.versions,
              tl.messages,
              tl.versions,
              expectedUserMsgId,
            );
            return reconciled.reconciled
              ? { messages: reconciled.messages, versions: reconciled.versions }
              : {};
          });
        }
      }
    }
  } catch (err) {
    set((s) => {
      const nextGen = { ...s.generatingSessions };
      delete nextGen[pendingKey];
      return {
        messages: prevMessages,
        versions: prevVersions,
        generatingSessions: nextGen,
        bannerError: err instanceof Error ? err.message : String(err),
        bannerErrorRetry: null,
      };
    });
  }
}

export async function runRenameSession(
  set: SetState,
  client: MioBackendClient | null,
  sessionId: string,
  title: string,
): Promise<void> {
  if (!client || !title.trim()) return;
  try {
    await client.renameSession(sessionId, title.trim());
    set((s) => ({
      sessions: s.sessions.map((x) =>
        x.id === sessionId ? { ...x, title: title.trim() } : x,
      ),
    }));
  } catch (err) {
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
  try {
    await client.setPinned(sessionId, pinned);
    const sessions = await client.listSessions();
    set({ sessions });
  } catch (err) {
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
  try {
    await client.deleteSession(sessionId);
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
    if (wasActive && fallbackNext) {
      await get().selectSession(client, fallbackNext.id);
    }
  } catch (err) {
    set({ bannerError: err instanceof Error ? err.message : String(err), bannerErrorRetry: null });
  }
}

/** 批量置顶或取消置顶多个会话。 */
export async function runBatchPinSessions(
  set: SetState,
  client: MioBackendClient | null,
  ids: string[],
  pinned: boolean,
): Promise<void> {
  if (!client || ids.length === 0) return;
  try {
    await client.batchPinSessions(ids, pinned);
    const sessions = await client.listSessions();
    set({ sessions, bannerError: null, bannerErrorRetry: null });
  } catch (err) {
    set({
      bannerError: `批量置顶失败：${err instanceof Error ? err.message : String(err)}`,
      bannerErrorRetry: null,
    });
  }
}

/** 批量删除多个会话；若当前正在浏览的会话在删除清单中则清空时间线。 */
export async function runBatchDeleteSessions(
  set: SetState,
  get: GetState,
  client: MioBackendClient | null,
  ids: string[],
): Promise<void> {
  if (!client || ids.length === 0) return;
  try {
    await client.batchDeleteSessions(ids);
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
    if (wasActive && fallbackNext) {
      await get().selectSession(client, fallbackNext.id);
    }
  } catch (err) {
    set({
      bannerError: `批量删除失败：${err instanceof Error ? err.message : String(err)}`,
      bannerErrorRetry: null,
    });
  }
}
