import type { StoreApi } from "zustand";
import type { MioBackendClient } from "@/api/mioClient";
import type { ChatMessage, ChatMessagePart } from "@/api/types";
import { filterSessionsByWorkspace, resolveEffectiveModelId } from "./chatModelHelpers";
import { applySnapshotPatch, makeClientId, type ChatState } from "./chatServerEvents";
import {
  consumePendingSessionError,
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
    set({
      sessionPermission: res.mode,
      permissionChallengeId: res.challengeId ?? null,
    });
  } catch (err) {
    set({ bannerError: `取消权限挑战失败：${err instanceof Error ? err.message : String(err)}` });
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
    set({ sessions, bannerError: null });
    await get().selectSession(client, newId);
    return newId;
  } catch (err) {
    set({ bannerError: `创建会话分支失败：${err instanceof Error ? err.message : String(err)}` });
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
      set({ messages: tl.messages, versions: tl.versions, bannerError: null });
    }
    return true;
  } catch (err) {
    set({ bannerError: `编辑消息失败：${err instanceof Error ? err.message : String(err)}` });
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
      set({ messages: tl.messages, versions: tl.versions, bannerError: null });
    }
  } catch (err) {
    set({ bannerError: `重置后续消息失败：${err instanceof Error ? err.message : String(err)}` });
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
      set({ messages: tl.messages, versions: tl.versions, bannerError: null });
    }
  } catch (err) {
    set({ bannerError: `展开摘要失败：${err instanceof Error ? err.message : String(err)}` });
  }
}

/** 运行中排队插话（Steer / Pending Queue）。 */
export async function runEnqueueMessage(
  set: SetState,
  get: GetState,
  client: MioBackendClient | null,
  parts: ChatMessagePart[],
): Promise<boolean> {
  const sid = get().activeSessionId;
  if (!client || !sid || parts.length === 0) return false;
  try {
    const ok = await client.enqueueMessage(sid, parts);
    const pending = await client.listPendingMessages(sid).catch(() => get().pendingQueue);
    if (get().activeSessionId === sid) {
      set({ pendingQueue: pending, bannerError: null });
    }
    return ok;
  } catch (err) {
    set({ bannerError: `排队发送失败：${err instanceof Error ? err.message : String(err)}` });
    return false;
  }
}

/** 立刻中断当前生成并发送队列中的指定消息。 */
export async function runStopAndSendPending(
  set: SetState,
  get: GetState,
  client: MioBackendClient | null,
  pendingId: string,
): Promise<void> {
  const { activeSessionId: sid, activeRunId } = get();
  if (!client || !sid) return;
  try {
    await client.stopAndSendPending(sid, activeRunId ?? "", pendingId);
    const pending = await client.listPendingMessages(sid).catch(() => []);
    if (get().activeSessionId === sid) {
      set({ pendingQueue: pending, bannerError: null });
    }
  } catch (err) {
    set({ bannerError: `插队直发失败：${err instanceof Error ? err.message : String(err)}` });
  }
}

/** 将排队消息提升至队首优先发送。 */
export async function runPromotePending(
  set: SetState,
  get: GetState,
  client: MioBackendClient | null,
  pendingId: string,
): Promise<void> {
  const sid = get().activeSessionId;
  if (!client || !sid) return;
  try {
    await client.promotePending(sid, pendingId);
    const pending = await client.listPendingMessages(sid).catch(() => get().pendingQueue);
    if (get().activeSessionId === sid) {
      set({ pendingQueue: pending });
    }
  } catch (err) {
    set({ bannerError: `置顶排队消息失败：${err instanceof Error ? err.message : String(err)}` });
  }
}

/** 移除排队中的指定消息。 */
export async function runDeletePending(
  set: SetState,
  get: GetState,
  client: MioBackendClient | null,
  pendingId: string,
): Promise<void> {
  const sid = get().activeSessionId;
  if (!client || !sid) return;
  const prev = get().pendingQueue;
  set({ pendingQueue: prev.filter((item) => item.id !== pendingId) });
  try {
    await client.deletePending(sid, pendingId);
  } catch (err) {
    set({
      pendingQueue: prev,
      bannerError: `取消排队消息失败：${err instanceof Error ? err.message : String(err)}`,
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
    set({ bannerError: "请先在「设置 → 服务器节点」中连接真实服务器。" });
    return;
  }

  const state = get();
  const validIds = new Set(state.models.map((m) => m.id));
  const effectiveModelId =
    state.selectedModelId && validIds.has(state.selectedModelId)
      ? state.selectedModelId
      : resolveEffectiveModelId(null, state.globalConfig, "", state.models);

  if (!effectiveModelId) {
    set({ bannerError: "尚未选择模型，请先在「设置 → 提供商 → 通用模型」中添加并选择模型。" });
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
    createdAt: Date.now(),
  };
  const prevMessages = get().messages;
  const prevVersions = get().versions;

  const pendingKey = activeSid || "__new__";
  set((s) => ({
    messages: [...prevMessages, optimisticUser],
    versions: {},
    bannerError: null,
    generatingSessions: { ...s.generatingSessions, [pendingKey]: true },
  }));

  const sendStartTick = getLifecycleTick();
  try {
    const resp = await client.sendMessage({
      sessionId: activeSid,
      workspaceId: state.activeWorkspaceId ?? undefined,
      assistantId: curSession?.assistantId ?? "",
      modelId: effectiveModelId,
      text,
      parts,
      requestId,
    });
    if (!resp.accepted) {
      set((s) => {
        const nextGen = { ...s.generatingSessions };
        delete nextGen[pendingKey];
        return {
          messages: prevMessages,
          versions: prevVersions,
          generatingSessions: nextGen,
          bannerError: resp.message || "发送被服务端拒绝",
        };
      });
      return;
    }

    const targetSid = resp.sessionId || activeSid;
    if (targetSid) {
      const alreadyTerminated = isRunOrReplyTerminated(
        targetSid,
        resp.runId,
        requestId,
        sendStartTick,
      );
      const pendingErr = consumePendingSessionError(targetSid, resp.runId, sendStartTick);
      set((s) => {
        const nextGen = { ...s.generatingSessions };
        delete nextGen["__new__"];
        if (alreadyTerminated) {
          delete nextGen[targetSid];
        } else {
          nextGen[targetSid] = true;
        }
        return {
          activeSessionId: targetSid,
          activeRunId: alreadyTerminated ? null : (resp.runId || null),
          generatingSessions: nextGen,
          ...(alreadyTerminated
            ? {
                liveReply: s.liveReply?.sessionId === targetSid ? null : s.liveReply,
                liveView: null,
                liveStats: null,
              }
            : {}),
          ...(pendingErr && !s.bannerError ? { bannerError: pendingErr } : {}),
        };
      });
      const expectedUserMsgId = `user_${requestId}`;
      const shouldFetchInitialTimeline =
        !activeSid || alreadyTerminated || get().messages.some((m) => m.id.startsWith("optimistic-"));
      const [snap, sessions, initialTl] = await Promise.all([
        client.watchSession(targetSid).catch(() => null),
        client.listSessions().catch(() => null),
        shouldFetchInitialTimeline
          ? client.getTimeline(targetSid).catch(() => null)
          : Promise.resolve(null),
      ]);
      const lateErr = consumePendingSessionError(targetSid, resp.runId, sendStartTick);
      set((s) => {
        const patch: Partial<ChatState> = {
          ...(sessions ? { sessions } : {}),
          ...(snap ? applySnapshotPatch(s, targetSid, snap, { startedAtTick: sendStartTick }) : {}),
          ...(lateErr && !s.bannerError ? { bannerError: lateErr } : {}),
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
    set({ bannerError: err instanceof Error ? err.message : String(err) });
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
    set({ bannerError: err instanceof Error ? err.message : String(err) });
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
    set({
      sessions: remaining,
      activeSubagents: remainingSubs,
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
            approvalsBySession: {},
            questionsBySession: {},
            pendingApprovals: [],
            pendingQuestions: [],
          }
        : {}),
    });
    if (wasActive && fallbackNext) {
      await get().selectSession(client, fallbackNext.id);
    }
  } catch (err) {
    set({ bannerError: err instanceof Error ? err.message : String(err) });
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
    set({ sessions, bannerError: null });
  } catch (err) {
    set({ bannerError: `批量置顶失败：${err instanceof Error ? err.message : String(err)}` });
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
    set({
      sessions: remaining,
      activeSubagents: remainingSubs,
      backgroundRevision: state.backgroundRevision + 1,
      bannerError: null,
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
            approvalsBySession: {},
            questionsBySession: {},
            pendingApprovals: [],
            pendingQuestions: [],
          }
        : {}),
    });
    if (wasActive && fallbackNext) {
      await get().selectSession(client, fallbackNext.id);
    }
  } catch (err) {
    set({ bannerError: `批量删除失败：${err instanceof Error ? err.message : String(err)}` });
  }
}
