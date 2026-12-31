import { normalizeActiveGoal } from "@/api/sessionGoal";
import type { SessionSnapshot } from "@/api/types";
import type { ChatState, LiveReplyOverlay } from "./chatStateTypes";
import {
  bumpSessionDomain,
  flattenBySession,
  getGlobalDomainVersion,
  isReplyTerminated,
  isSessionDomainCurrent,
  isStaleRunningSnapshot,
  type SessionDomainVersions,
} from "./chatStreamLifecycle";

export interface SnapshotApplyOptions {
  startedAtTick?: number;
  domainVersions?: SessionDomainVersions;
  /** 兼容仅传单域版本号的旧调用方（同时提供 domainVersions 时以 domainVersions 为准）。 */
  pendingVersionAtStart?: number;
}

function resolvePersistedCreatedAt(
  messages: ChatState["messages"],
  replyId?: string | null,
): number | undefined {
  if (!replyId || !Array.isArray(messages)) return undefined;
  const raw = messages.find((m) => m.id === replyId)?.createdAt;
  return typeof raw === "number" && Number.isFinite(raw) && raw > 0 ? raw : undefined;
}

function reconcileLiveReply(
  prevLive: LiveReplyOverlay | null,
  sid: string,
  snap: SessionSnapshot,
  effectiveRunning: boolean,
  persistedCreatedAt?: number,
): LiveReplyOverlay | null {
  if (effectiveRunning && snap.liveReplyId) {
    const sameReply = prevLive?.sessionId === sid && prevLive.replyId === snap.liveReplyId;
    const snapRev = snap.liveReplyRev ?? 0;
    // 同 replyId 下绝不将 liveReply.rev 倒退回更旧版本或抹掉已到达的分片
    if (sameReply && prevLive && prevLive.rev > 0 && snapRev <= prevLive.rev) {
      return prevLive;
    }
    return {
      sessionId: sid,
      replyId: snap.liveReplyId,
      parts: snap.liveReplyParts ?? (sameReply ? prevLive!.parts : []),
      rev: snapRev > 0 ? snapRev : (sameReply ? prevLive!.rev : 0),
      startedAt: (sameReply ? prevLive?.startedAt : undefined) ?? persistedCreatedAt ?? Date.now(),
      replacingMessageId: sameReply ? prevLive!.replacingMessageId : null,
    };
  }
  if (!effectiveRunning && prevLive?.sessionId === sid) {
    return null;
  }
  return prevLive;
}

/**
 * 将 `watchSession` 返回的 HTTP 快照按 5 个状态域（liveState / interactions / todos / pendingQueue / permission）
 * 独立做发包前版本比对并合并：
 * - 任一域在 HTTP 在途期间已被更新鲜 SSE 或乐观操作推进，则严格跳过该域覆写；
 * - 未冲突域正常水合（支持 F5 刷新与切会话恢复），空审批/问答键直接 `delete` 清理且保留子代理会话键；
 * - 过期 `running=true` 快照绝不复活 `generatingSessions` / `liveReply` / `approvals`。
 */
export function applySnapshotPatch(
  prev: ChatState,
  sid: string,
  snap: SessionSnapshot,
  opts?: SnapshotApplyOptions,
): Partial<ChatState> {
  const staleRunning = snap.running && isStaleRunningSnapshot(sid, snap, opts?.startedAtTick);
  const effectiveRunning = snap.running && !staleRunning;
  const isCurrent = prev.activeSessionId === sid;
  const versions = opts?.domainVersions;

  const liveVersionCurrent =
    versions === undefined || isSessionDomainCurrent(sid, "liveState", versions.liveState);

  const persistedCreatedAt = resolvePersistedCreatedAt(prev.messages, snap.liveReplyId);
  const patch: Partial<ChatState> = {};

  if (liveVersionCurrent) {
    bumpSessionDomain(sid, "liveState");
    const nextGen = { ...prev.generatingSessions };
    if (effectiveRunning) nextGen[sid] = true;
    else delete nextGen[sid];
    patch.generatingSessions = nextGen;

    if (isCurrent) {
      patch.liveReply = reconcileLiveReply(
        prev.liveReply,
        sid,
        snap,
        effectiveRunning,
        persistedCreatedAt,
      );
      patch.activeRunId = effectiveRunning ? (snap.live?.runId ?? prev.activeRunId) : null;
      patch.liveView = effectiveRunning ? (snap.live ?? prev.liveView) : null;
      patch.activeGoal = staleRunning ? prev.activeGoal : normalizeActiveGoal(snap.goal);
      if (!effectiveRunning) {
        patch.liveStats = null;
      }
    }
  } else if (
    isCurrent &&
    effectiveRunning &&
    prev.generatingSessions[sid] &&
    snap.liveReplyId &&
    !isReplyTerminated(sid, snap.liveReplyId) &&
    Array.isArray(snap.liveReplyParts) &&
    snap.liveReplyParts.length > 0
  ) {
    const snapRev = snap.liveReplyRev ?? 0;
    const sameLive =
      prev.liveReply !== null &&
      prev.liveReply.sessionId === sid &&
      prev.liveReply.replyId === snap.liveReplyId;
    if (prev.liveReply === null) {
      // 若 live_state 已更新阶段但首帧分片在 activeSessionId 尚未落盘时错过，补齐缺席的 liveReply
      patch.liveReply = {
        sessionId: sid,
        replyId: snap.liveReplyId,
        parts: snap.liveReplyParts,
        rev: snapRev,
        startedAt: persistedCreatedAt ?? Date.now(),
        replacingMessageId: null,
      };
    } else if (sameLive && snapRev > prev.liveReply.rev) {
      // 若 watchSession 在途期间 live_state 推进了 liveState 版本号，允许同 replyId 严格单调向前自愈，消除永久流式冻结
      patch.liveReply = {
        sessionId: sid,
        replyId: snap.liveReplyId,
        parts: snap.liveReplyParts,
        rev: snapRev,
        startedAt: prev.liveReply.startedAt,
        replacingMessageId: prev.liveReply.replacingMessageId,
      };
    }
  }

  const interactionsVersionCurrent =
    versions === undefined || isSessionDomainCurrent(sid, "interactions", versions.interactions);
  if (isCurrent && interactionsVersionCurrent && !staleRunning) {
    bumpSessionDomain(sid, "interactions");
    const normalizedApprovals = (Array.isArray(snap.approvals) ? snap.approvals : []).map((a) => ({
      ...a,
      sessionId: a.sessionId || sid,
    }));
    const normalizedQuestions = (Array.isArray(snap.questions) ? snap.questions : []).map((q) => ({
      ...q,
      sessionId: q.sessionId || sid,
    }));
    const nextApprovalsMap = { ...prev.approvalsBySession };
    const nextQuestionsMap = { ...prev.questionsBySession };
    if (normalizedApprovals.length > 0) nextApprovalsMap[sid] = normalizedApprovals;
    else delete nextApprovalsMap[sid];
    if (normalizedQuestions.length > 0) nextQuestionsMap[sid] = normalizedQuestions;
    else delete nextQuestionsMap[sid];
    patch.approvalsBySession = nextApprovalsMap;
    patch.questionsBySession = nextQuestionsMap;
    patch.pendingApprovals = flattenBySession(sid, nextApprovalsMap);
    patch.pendingQuestions = flattenBySession(sid, nextQuestionsMap);
  }

  const todosVersionCurrent =
    versions === undefined || isSessionDomainCurrent(sid, "todos", versions.todos);
  if (isCurrent && todosVersionCurrent) {
    bumpSessionDomain(sid, "todos");
    patch.todos = Array.isArray(snap.todos) ? snap.todos : [];
  }

  const pendingVersionCurrent =
    versions !== undefined
      ? isSessionDomainCurrent(sid, "pendingQueue", versions.pendingQueue)
      : opts?.pendingVersionAtStart === undefined ||
        getGlobalDomainVersion("pendingQueue") === opts.pendingVersionAtStart;
  if (isCurrent && pendingVersionCurrent) {
    bumpSessionDomain(sid, "pendingQueue");
    patch.pendingQueue = Array.isArray(snap.pending) ? snap.pending : [];
  }

  const permissionVersionCurrent =
    versions === undefined || isSessionDomainCurrent(sid, "permission", versions.permission);
  if (isCurrent && snap.permission && permissionVersionCurrent) {
    bumpSessionDomain(sid, "permission");
    patch.sessionPermission = snap.permission.mode;
    patch.permissionChallengeId = snap.permission.challengeId ?? null;
  }

  return patch;
}
