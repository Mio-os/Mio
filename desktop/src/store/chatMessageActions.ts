import type { StoreApi } from "zustand";
import type { MioBackendClient } from "@/api/mioClient";
import type { ChatMessage, ChatMessagePart } from "@/api/types";
import { resolveEffectiveModelId } from "./chatModelHelpers";
import { applySnapshotPatch, makeClientId, type ChatState } from "./chatServerEvents";
import { findActiveSession, getConfigNodeEpoch } from "./chatSessionConfigActions";
export {
  runDeletePending,
  runEnqueueMessage,
  runPromotePending,
  runStopAndSendPending,
} from "./chatPendingActions";
export {
  runBatchDeleteSessions,
  runBatchPinSessions,
  runBranchSession,
  runDeleteSession,
  runRenameSession,
  runTogglePinSession,
} from "./chatSessionManageActions";
import {
  bumpSessionDomain,
  captureSessionDomainVersions,
  consumePendingSessionError,
  getLifecycleTick,
  isRunOrReplyTerminated,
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
  const guard = captureEpoch(getConfigNodeEpoch);
  try {
    const res = await client.cancelSessionPermission(sid, cid);
    guard.apply(() => {
      if (get().activeSessionId === sid) {
        bumpSessionDomain(sid, "permission");
        set({
          sessionPermission: res.mode,
          permissionChallengeId: res.challengeId ?? null,
        });
      }
    });
  } catch (err) {
    guard.apply(() => {
      set({
        bannerError: `取消权限挑战失败：${err instanceof Error ? err.message : String(err)}`,
        bannerErrorRetry: null,
      });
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
  const guard = captureEpoch(getConfigNodeEpoch);
  try {
    const subs = await client.listSubagentSessions(targetParent);
    guard.apply(() => {
      const cur = get();
      const stillMatches =
        (cur.viewedSubagent?.parentSessionId ?? cur.activeSessionId) === targetParent;
      if (stillMatches) {
        const nextViewed = cur.viewedSubagent
          ? (subs.find((sub) => sub.id === cur.viewedSubagent!.id) ?? cur.viewedSubagent)
          : null;
        set({ activeSubagents: subs, viewedSubagent: nextViewed });
      }
    });
  } catch {
    // 后台中心弹窗会展示显式错误，这里静默保留上次已知子代理清单避免打断主聊天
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
  const guard = captureEpoch(getConfigNodeEpoch);
  try {
    await client.editMessage(sid, messageId, clean);
    if (!guard.isFresh()) return false;
    const fetchSeq = bumpTimelineFetchSeq();
    const tl = await client.getTimeline(sid);
    return guard.apply(() => {
      if (get().activeSessionId === sid && getTimelineFetchSeq() === fetchSeq) {
        set({ messages: tl.messages, versions: tl.versions, bannerError: null, bannerErrorRetry: null });
        markFullTimelineApplied(fetchSeq);
      }
    });
  } catch (err) {
    guard.apply(() => {
      set({
        bannerError: `编辑消息失败：${err instanceof Error ? err.message : String(err)}`,
        bannerErrorRetry: null,
      });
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
  const guard = captureEpoch(getConfigNodeEpoch);
  try {
    await client.resetAfterMessage(messageId);
    if (!guard.isFresh()) return;
    const fetchSeq = bumpTimelineFetchSeq();
    const tl = await client.getTimeline(sid);
    guard.apply(() => {
      if (get().activeSessionId === sid && getTimelineFetchSeq() === fetchSeq) {
        set({ messages: tl.messages, versions: tl.versions, bannerError: null, bannerErrorRetry: null });
        markFullTimelineApplied(fetchSeq);
      }
    });
  } catch (err) {
    guard.apply(() => {
      set({
        bannerError: `重置后续消息失败：${err instanceof Error ? err.message : String(err)}`,
        bannerErrorRetry: null,
      });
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
  const guard = captureEpoch(getConfigNodeEpoch);
  try {
    await client.unfoldSummary(summaryId);
    if (!guard.isFresh()) return;
    const fetchSeq = bumpTimelineFetchSeq();
    const tl = await client.getTimeline(sid);
    guard.apply(() => {
      if (get().activeSessionId === sid && getTimelineFetchSeq() === fetchSeq) {
        set({ messages: tl.messages, versions: tl.versions, bannerError: null, bannerErrorRetry: null });
        markFullTimelineApplied(fetchSeq);
      }
    });
  } catch (err) {
    guard.apply(() => {
      set({
        bannerError: `展开摘要失败：${err instanceof Error ? err.message : String(err)}`,
        bannerErrorRetry: null,
      });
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
): Promise<boolean> {
  const text = rawText.trim();
  const parts: ChatMessagePart[] = [...extraParts];
  if (text) parts.push({ type: "text", content: text });
  if (parts.length === 0) return false;
  if (!client) {
    set({ bannerError: "请先在「设置 → 服务器节点」中连接真实服务器。", bannerErrorRetry: null });
    return false;
  }

  const guard = captureEpoch(getConfigNodeEpoch);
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
    return false;
  }

  const activeSid = state.activeSessionId;
  const curSession = findActiveSession(state);

  if (activeSid && curSession?.modelId !== effectiveModelId) {
    try {
      await Promise.all([
        client.chooseModel(activeSid, curSession?.assistantId ?? "", effectiveModelId),
        client.updateSelection({ modelId: effectiveModelId }),
      ]);
      if (!guard.isFresh()) return false;
      set((s) => ({
        selectedModelId: s.activeSessionId === activeSid ? effectiveModelId : s.selectedModelId,
        sessions: s.sessions.map((item) =>
          item.id === activeSid ? { ...item, modelId: effectiveModelId } : item,
        ),
        activeSubagents: s.activeSubagents.map((item) =>
          item.id === activeSid ? { ...item, modelId: effectiveModelId } : item,
        ),
        viewedSubagent:
          s.viewedSubagent?.id === activeSid
            ? { ...s.viewedSubagent, modelId: effectiveModelId }
            : s.viewedSubagent,
      }));
    } catch (err) {
      guard.apply(() => {
        set({
          bannerError: `同步模型到服务端失败：${err instanceof Error ? err.message : String(err)}`,
          bannerErrorRetry: null,
        });
      });
      return false;
    }
  } else if (state.selectedModelId !== effectiveModelId) {
    set({ selectedModelId: effectiveModelId });
    client.updateSelection({ modelId: effectiveModelId }).catch(() => {
      // 同步选中模型偏好失败不阻断发消息主链路
    });
  }

  if (!guard.isFresh()) return false;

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
  const activeWsKey = state.activeWorkspaceId?.trim() || "default";
  let prevMessages: ChatMessage[] = [];
  let prevVersions: Record<string, string[]> = {};
  let appendedOptimistic = false;

  const pendingKey = activeSid || "__new__";
  set((s) => {
    const stillSame =
      s.activeSessionId === activeSid &&
      (s.activeWorkspaceId?.trim() || "default") === activeWsKey;
    if (stillSame) {
      prevMessages = s.messages;
      prevVersions = s.versions;
      appendedOptimistic = true;
    }
    return {
      ...(stillSame
        ? {
            messages: [...s.messages, optimisticUser],
            versions: {},
            bannerError: null,
            bannerErrorRetry: null,
          }
        : {}),
      generatingSessions: { ...s.generatingSessions, [pendingKey]: true },
    };
  });

  const sendStartTick = getLifecycleTick();
  const pendingDraft = !activeSid ? state.draftConfigByWorkspace[activeWsKey] : undefined;
  const draftToSend = pendingDraft && Object.keys(pendingDraft).length > 0 ? pendingDraft : undefined;
  const pendingPerm = !activeSid ? state.draftPermissionByWorkspace[activeWsKey] : undefined;
  const permToSend = pendingPerm && pendingPerm !== "GUARDED" ? pendingPerm : undefined;
  try {
    const resp = await client.sendMessage({
      sessionId: activeSid,
      workspaceId: activeWsKey,
      draftConfig: draftToSend,
      permissionMode: permToSend,
      assistantId: curSession?.assistantId ?? "",
      modelId: effectiveModelId,
      text,
      parts,
      requestId,
    });
    if (!guard.isFresh()) return false;
    if (!resp.accepted) {
      set((s) => {
        const nextGen = { ...s.generatingSessions };
        delete nextGen[pendingKey];
        const stillSame =
          s.activeSessionId === activeSid &&
          (s.activeWorkspaceId?.trim() || "default") === activeWsKey;
        return {
          ...(appendedOptimistic && stillSame ? { messages: prevMessages, versions: prevVersions } : {}),
          generatingSessions: nextGen,
          bannerError: resp.message || "发送被服务端拒绝",
          bannerErrorRetry: null,
        };
      });
      return false;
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
        const nextDraftPerms = !activeSid
          ? Object.fromEntries(
              Object.entries(s.draftPermissionByWorkspace).filter(([k]) => k !== activeWsKey),
            )
          : s.draftPermissionByWorkspace;
        const stillSame =
          s.activeSessionId === activeSid &&
          (s.activeWorkspaceId?.trim() || "default") === activeWsKey;
        return {
          ...(stillSame
            ? {
                activeSessionId: targetSid,
                activeRunId: alreadyTerminated ? null : (resp.runId || null),
                ...(!activeSid
                  ? { sessionPermission: pendingPerm ?? "GUARDED", permissionChallengeId: null }
                  : {}),
              }
            : {}),
          generatingSessions: nextGen,
          draftConfigByWorkspace: nextDrafts,
          draftPermissionByWorkspace: nextDraftPerms,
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
      const initialTlSeq = shouldFetchInitialTimeline ? bumpTimelineFetchSeq() : null;
      const domainVersions = captureSessionDomainVersions(targetSid);
      const [snap, sessions, initialTl] = await Promise.all([
        client.watchSession(targetSid).catch(() => null),
        client.listSessions().catch(() => null),
        shouldFetchInitialTimeline
          ? client.getTimeline(targetSid).catch(() => null)
          : Promise.resolve(null),
      ]);
      if (!guard.isFresh()) return false;
      const lateErr = consumePendingSessionError(targetSid, resp.runId, sendStartTick);
      let didInitialReconcile = false;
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
        if (
          initialTl &&
          initialTlSeq !== null &&
          s.activeSessionId === targetSid &&
          getTimelineFetchSeq() === initialTlSeq
        ) {
          const reconciled = reconcileServerTimeline(
            s.messages,
            s.versions,
            initialTl.messages,
            initialTl.versions,
            expectedUserMsgId,
          );
          if (reconciled.reconciled) {
            didInitialReconcile = true;
            patch.messages = reconciled.messages;
            patch.versions = reconciled.versions;
          }
        }
        return patch;
      });
      if (didInitialReconcile && initialTlSeq !== null) {
        markFullTimelineApplied(initialTlSeq);
      }
      const runEnded =
        alreadyTerminated ||
        !get().generatingSessions[targetSid] ||
        (snap !== null && !snap.running);
      if (
        get().activeSessionId === targetSid &&
        (runEnded || get().messages.some((m) => m.id.startsWith("optimistic-")))
      ) {
        const fetchSeq = bumpTimelineFetchSeq();
        const tl = await client.getTimeline(targetSid).catch(() => null);
        guard.apply(() => {
          if (tl && get().activeSessionId === targetSid && getTimelineFetchSeq() === fetchSeq) {
            let didReconcile = false;
            set((s) => {
              const reconciled = reconcileServerTimeline(
                s.messages,
                s.versions,
                tl.messages,
                tl.versions,
                expectedUserMsgId,
              );
              didReconcile = reconciled.reconciled;
              return reconciled.reconciled
                ? { messages: reconciled.messages, versions: reconciled.versions }
                : {};
            });
            if (didReconcile) markFullTimelineApplied(fetchSeq);
          }
        });
      }
    }
    return true;
  } catch (err) {
    guard.apply(() => {
      set((s) => {
        const nextGen = { ...s.generatingSessions };
        delete nextGen[pendingKey];
        const stillSame =
          s.activeSessionId === activeSid &&
          (s.activeWorkspaceId?.trim() || "default") === activeWsKey;
        return {
          ...(appendedOptimistic && stillSame ? { messages: prevMessages, versions: prevVersions } : {}),
          generatingSessions: nextGen,
          bannerError: err instanceof Error ? err.message : String(err),
          bannerErrorRetry: null,
        };
      });
    });
    return false;
  }
}
