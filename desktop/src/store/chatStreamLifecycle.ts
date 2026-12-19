import type { SessionSnapshot } from "@/api/types";
import type { ChatState } from "./chatStateTypes";

export type SnapshotDomain =
  | "interactions"
  | "pendingQueue"
  | "todos"
  | "permission"
  | "liveState";

export interface SessionDomainVersions {
  interactions: number;
  pendingQueue: number;
  todos: number;
  permission: number;
  liveState: number;
}

const MAX_TERMINATED_ENTRIES = 256;
const MAX_DOMAIN_SESSIONS = 256;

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
let domainVersionSeq = 0;
let domainResetFloor = 0;
const domainGlobalFloor: SessionDomainVersions = {
  interactions: 0,
  pendingQueue: 0,
  todos: 0,
  permission: 0,
  liveState: 0,
};
const domainGlobalLatest: SessionDomainVersions = {
  interactions: 0,
  pendingQueue: 0,
  todos: 0,
  permission: 0,
  liveState: 0,
};
const domainVersionsBySession = new Map<string, SessionDomainVersions>();
const terminatedRuns = new Map<string, number>();
const terminatedReplies = new Map<string, number>();
const lastTerminalBySession = new Map<string, TerminalRecord>();
const pendingErrorBySession = new Map<string, PendingSessionError>();

function cleanId(id?: string | null): string | null {
  if (!id) return null;
  const trimmed = id.trim();
  return trimmed.length > 0 ? trimmed : null;
}

function recordBounded<V>(
  map: Map<string, V>,
  key: string,
  value: V,
  maxEntries = MAX_TERMINATED_ENTRIES,
): void {
  if (map.has(key)) {
    map.delete(key);
  }
  map.set(key, value);
  while (map.size > maxEntries) {
    const oldest = map.keys().next().value;
    if (oldest === undefined) break;
    map.delete(oldest);
  }
}

function scopedKey(sid: string, id: string): string {
  return `${sid}\0${id}`;
}

function getOrCreateDomainRecord(sid: string): SessionDomainVersions {
  const existing = domainVersionsBySession.get(sid);
  if (existing) {
    domainVersionsBySession.delete(sid);
    domainVersionsBySession.set(sid, existing);
    return existing;
  }
  const created: SessionDomainVersions = {
    interactions: Math.max(domainResetFloor, domainGlobalFloor.interactions),
    pendingQueue: Math.max(domainResetFloor, domainGlobalFloor.pendingQueue),
    todos: Math.max(domainResetFloor, domainGlobalFloor.todos),
    permission: Math.max(domainResetFloor, domainGlobalFloor.permission),
    liveState: Math.max(domainResetFloor, domainGlobalFloor.liveState),
  };
  domainVersionsBySession.set(sid, created);
  while (domainVersionsBySession.size > MAX_DOMAIN_SESSIONS) {
    const oldest = domainVersionsBySession.keys().next().value;
    if (oldest === undefined) break;
    domainVersionsBySession.delete(oldest);
  }
  return created;
}

export function getSessionDomainVersion(sid: string, domain: SnapshotDomain): number {
  const floor = Math.max(domainResetFloor, domainGlobalFloor[domain]);
  const perSession = domainVersionsBySession.get(sid)?.[domain] ?? 0;
  return Math.max(floor, perSession);
}

export function getGlobalDomainVersion(domain: SnapshotDomain): number {
  return Math.max(domainResetFloor, domainGlobalFloor[domain], domainGlobalLatest[domain]);
}

export function captureSessionDomainVersions(sid: string): SessionDomainVersions {
  return {
    interactions: getSessionDomainVersion(sid, "interactions"),
    pendingQueue: getSessionDomainVersion(sid, "pendingQueue"),
    todos: getSessionDomainVersion(sid, "todos"),
    permission: getSessionDomainVersion(sid, "permission"),
    liveState: getSessionDomainVersion(sid, "liveState"),
  };
}

export function bumpSessionDomain(sid: string, domain: SnapshotDomain): number {
  const next = ++domainVersionSeq;
  const rec = getOrCreateDomainRecord(sid);
  rec[domain] = next;
  domainGlobalLatest[domain] = next;
  return next;
}

export function bumpSessionAllDomains(sid: string): number {
  const next = ++domainVersionSeq;
  const rec = getOrCreateDomainRecord(sid);
  rec.interactions = next;
  rec.pendingQueue = next;
  rec.todos = next;
  rec.permission = next;
  rec.liveState = next;
  domainGlobalLatest.interactions = next;
  domainGlobalLatest.pendingQueue = next;
  domainGlobalLatest.todos = next;
  domainGlobalLatest.permission = next;
  domainGlobalLatest.liveState = next;
  return next;
}

export function bumpDomainGlobal(domain: SnapshotDomain): number {
  const next = ++domainVersionSeq;
  domainGlobalFloor[domain] = next;
  domainGlobalLatest[domain] = next;
  return next;
}

export function bumpAllDomains(): number {
  const next = ++domainVersionSeq;
  domainResetFloor = next;
  domainGlobalFloor.interactions = next;
  domainGlobalFloor.pendingQueue = next;
  domainGlobalFloor.todos = next;
  domainGlobalFloor.permission = next;
  domainGlobalFloor.liveState = next;
  domainGlobalLatest.interactions = next;
  domainGlobalLatest.pendingQueue = next;
  domainGlobalLatest.todos = next;
  domainGlobalLatest.permission = next;
  domainGlobalLatest.liveState = next;
  domainVersionsBySession.clear();
  return next;
}

export function isSessionDomainCurrent(
  sid: string,
  domain: SnapshotDomain,
  versionAtStart: number,
): boolean {
  return getSessionDomainVersion(sid, domain) === versionAtStart;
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
  bumpAllDomains();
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
  recordBounded(
    lastTerminalBySession,
    sid,
    {
      tick,
      runId: cleanRun ?? (prev?.tick === tick ? prev.runId : null),
    },
    MAX_DOMAIN_SESSIONS,
  );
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
  recordBounded(
    pendingErrorBySession,
    sid,
    {
      message: cleanMsg,
      runId: cleanRun,
      tick: Math.max(logicalTick, 1),
    },
    MAX_DOMAIN_SESSIONS,
  );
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
