import type { SessionSnapshot } from "@/api/types";
import { bumpPendingQueueVersion, isPendingQueueVersionCurrent } from "./chatPendingActions";
import type { ChatState } from "./chatStateTypes";

const MAX_TERMINATED_ENTRIES = 256;

interface TerminalRecord {
  tick: number;
  runId: string | null;
}

interface PendingSessionError {
  message: string;
  runId: string | null;
  tick: number;
}

let logicalTick = 0;
const terminatedRuns = new Map<string, number>();
const terminatedReplies = new Map<string, number>();
const lastTerminalBySession = new Map<string, TerminalRecord>();
const pendingErrorBySession = new Map<string, PendingSessionError>();

function cleanId(id?: string | null): string | null {
  if (!id) return null;
  const trimmed = id.trim();
  return trimmed.length > 0 ? trimmed : null;
}

function recordBounded(map: Map<string, number>, key: string, tick: number): void {
  if (map.has(key)) {
    map.delete(key);
  }
  map.set(key, tick);
  while (map.size > MAX_TERMINATED_ENTRIES) {
    const oldest = map.keys().next().value;
    if (oldest === undefined) break;
    map.delete(oldest);
  }
}

function scopedKey(sid: string, id: string): string {
  return `${sid}\0${id}`;
}

export function getLifecycleTick(): number {
  return logicalTick;
}

export function bumpLifecycleTick(): number {
  logicalTick += 1;
  return logicalTick;
}

export function resetStreamLifecycle(): void {
  logicalTick = 0;
  terminatedRuns.clear();
  terminatedReplies.clear();
  lastTerminalBySession.clear();
  pendingErrorBySession.clear();
}

export function markRunTerminated(
  sid: string,
  runId?: string | null,
  replyId?: string | null,
): number {
  const tick = bumpLifecycleTick();
  const cleanRun = cleanId(runId);
  const cleanReply = cleanId(replyId);
  if (cleanRun) {
    recordBounded(terminatedRuns, scopedKey(sid, cleanRun), tick);
  }
  if (cleanReply) {
    recordBounded(terminatedReplies, scopedKey(sid, cleanReply), tick);
  }
  const prev = lastTerminalBySession.get(sid);
  lastTerminalBySession.set(sid, {
    tick,
    runId: cleanRun ?? (prev?.tick === tick ? prev.runId : null),
  });
  return tick;
}

export function markReplyTerminated(sid: string, replyId?: string | null): number {
  const tick = bumpLifecycleTick();
  const cleanReply = cleanId(replyId);
  if (cleanReply) {
    recordBounded(terminatedReplies, scopedKey(sid, cleanReply), tick);
  }
  return tick;
}

export function isRunTerminated(sid: string, runId?: string | null): boolean {
  const cleanRun = cleanId(runId);
  return cleanRun !== null && terminatedRuns.has(scopedKey(sid, cleanRun));
}

export function isReplyTerminated(sid: string, replyId?: string | null): boolean {
  const cleanReply = cleanId(replyId);
  return cleanReply !== null && terminatedReplies.has(scopedKey(sid, cleanReply));
}

export function isRunOrReplyTerminated(
  sid: string,
  runId?: string | null,
  replyId?: string | null,
  sinceTick?: number,
): boolean {
  if (isRunTerminated(sid, runId) || isReplyTerminated(sid, replyId)) {
    return true;
  }
  if (sinceTick !== undefined) {
    const last = lastTerminalBySession.get(sid);
    const cleanRun = cleanId(runId);
    if (last && last.tick > sinceTick && (!cleanRun || last.runId === null || last.runId === cleanRun)) {
      return true;
    }
  }
  return false;
}

export function isStaleRunningSnapshot(
  sid: string,
  snap: SessionSnapshot,
  startedAtTick?: number,
): boolean {
  if (!snap.running) return false;
  const snapRunId = cleanId(snap.live?.runId);
  const snapReplyId = cleanId(snap.liveReplyId ?? snap.live?.replyId);
  if (isRunTerminated(sid, snapRunId) || isReplyTerminated(sid, snapReplyId)) {
    return true;
  }
  if (startedAtTick !== undefined) {
    const last = lastTerminalBySession.get(sid);
    if (
      last &&
      last.tick > startedAtTick &&
      (!snapRunId || last.runId === null || last.runId === snapRunId)
    ) {
      return true;
    }
  }
  return false;
}

export function recordPendingSessionError(
  sid: string,
  message: string,
  runId?: string | null,
): void {
  const cleanMsg = message.trim();
  if (!cleanMsg) return;
  const cleanRun = cleanId(runId);
  const existing = pendingErrorBySession.get(sid);
  if (existing && cleanRun && existing.runId === cleanRun && existing.message) {
    return;
  }
  pendingErrorBySession.set(sid, {
    message: cleanMsg,
    runId: cleanRun,
    tick: Math.max(logicalTick, 1),
  });
}

export function clearPendingSessionError(sid: string): void {
  pendingErrorBySession.delete(sid);
}

export function consumePendingSessionError(
  sid: string,
  runId?: string | null,
  sinceTick?: number,
): string | null {
  const entry = pendingErrorBySession.get(sid);
  if (!entry) return null;
  if (sinceTick !== undefined && entry.tick <= sinceTick) {
    return null;
  }
  const cleanRun = cleanId(runId);
  if (entry.runId && cleanRun && entry.runId !== cleanRun) {
    return null;
  }
  pendingErrorBySession.delete(sid);
  return entry.message;
}

export function flattenBySession<T extends { id: string }>(
  activeSessionId: string | null,
  bySession: Record<string, T[]>,
): T[] {
  const seen = new Set<string>();
  const out: T[] = [];
  const pushList = (list?: T[]) => {
    if (!list) return;
    for (const item of list) {
      if (!seen.has(item.id)) {
        seen.add(item.id);
        out.push(item);
      }
    }
  };
  if (activeSessionId) pushList(bySession[activeSessionId]);
  for (const [sid, list] of Object.entries(bySession)) {
    if (sid !== activeSessionId) pushList(list);
  }
  return out;
}

export function clearSessionInteractions(state: ChatState, sid: string): Partial<ChatState> {
  if (!state.approvalsBySession[sid] && !state.questionsBySession[sid]) return {};
  const nextApprovals = { ...state.approvalsBySession };
  const nextQuestions = { ...state.questionsBySession };
  delete nextApprovals[sid];
  delete nextQuestions[sid];
  return {
    approvalsBySession: nextApprovals,
    questionsBySession: nextQuestions,
    pendingApprovals: flattenBySession(state.activeSessionId, nextApprovals),
    pendingQuestions: flattenBySession(state.activeSessionId, nextQuestions),
  };
}

export function clearSessionStreamingPatch(state: ChatState, sid: string): Partial<ChatState> {
  const nextGen = { ...state.generatingSessions };
  delete nextGen[sid];
  const isCurrent = state.activeSessionId === sid;
  return {
    generatingSessions: nextGen,
    liveReply: state.liveReply?.sessionId === sid ? null : state.liveReply,
    ...clearSessionInteractions(state, sid),
    ...(isCurrent
      ? {
          activeRunId: null,
          liveView: null,
          liveStats: null,
        }
      : {}),
  };
}

export function applySnapshotPatch(
  prev: ChatState,
  sid: string,
  snap: SessionSnapshot,
  opts?: { startedAtTick?: number; pendingVersionAtStart?: number },
): Partial<ChatState> {
  const effectiveRunning = snap.running && !isStaleRunningSnapshot(sid, snap, opts?.startedAtTick);
  const nextGen = { ...prev.generatingSessions };
  if (effectiveRunning) nextGen[sid] = true;
  else delete nextGen[sid];

  const isCurrent = prev.activeSessionId === sid;
  let nextLive = prev.liveReply;
  if (isCurrent) {
    if (effectiveRunning && snap.liveReplyId) {
      const keepReplacing =
        prev.liveReply?.sessionId === sid && prev.liveReply.replyId === snap.liveReplyId
          ? prev.liveReply.replacingMessageId
          : null;
      nextLive = {
        sessionId: sid,
        replyId: snap.liveReplyId,
        parts: snap.liveReplyParts ?? prev.liveReply?.parts ?? [],
        rev: snap.liveReplyRev ?? prev.liveReply?.rev ?? 0,
        startedAt: prev.liveReply?.startedAt ?? Date.now(),
        replacingMessageId: keepReplacing,
      };
    } else if (!effectiveRunning && prev.liveReply?.sessionId === sid) {
      nextLive = null;
    }
  }

  const normalizedApprovals = (Array.isArray(snap.approvals) ? snap.approvals : []).map((a) => ({
    ...a,
    sessionId: a.sessionId || sid,
  }));
  const normalizedQuestions = (Array.isArray(snap.questions) ? snap.questions : []).map((q) => ({
    ...q,
    sessionId: q.sessionId || sid,
  }));

  const nextApprovalsMap = isCurrent
    ? { ...prev.approvalsBySession, [sid]: normalizedApprovals }
    : prev.approvalsBySession;
  const nextQuestionsMap = isCurrent
    ? { ...prev.questionsBySession, [sid]: normalizedQuestions }
    : prev.questionsBySession;

  const shouldApplyPending =
    isCurrent &&
    (opts?.pendingVersionAtStart === undefined ||
      isPendingQueueVersionCurrent(opts.pendingVersionAtStart));
  if (shouldApplyPending) {
    bumpPendingQueueVersion();
  }

  return {
    generatingSessions: nextGen,
    liveReply: nextLive,
    ...(isCurrent
      ? {
          activeRunId: effectiveRunning ? (snap.live?.runId ?? prev.activeRunId) : null,
          liveView: effectiveRunning ? (snap.live ?? prev.liveView) : null,
          activeGoal: snap.goal ?? null,
          todos: Array.isArray(snap.todos) ? snap.todos : [],
          ...(shouldApplyPending
            ? { pendingQueue: Array.isArray(snap.pending) ? snap.pending : [] }
            : {}),
          approvalsBySession: nextApprovalsMap,
          questionsBySession: nextQuestionsMap,
          pendingApprovals: flattenBySession(sid, nextApprovalsMap),
          pendingQuestions: flattenBySession(sid, nextQuestionsMap),
          ...(!effectiveRunning ? { liveStats: null } : {}),
        }
      : {}),
    ...(isCurrent && snap.permission
      ? {
          sessionPermission: snap.permission.mode,
          permissionChallengeId: snap.permission.challengeId ?? null,
        }
      : {}),
  };
}
