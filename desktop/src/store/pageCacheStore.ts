import { create } from "zustand";
import {
  safeStorageGet,
  safeStorageKeysWithPrefix,
  safeStorageRemove,
  safeStorageSet,
} from "./safeStorage";
import type {
  BackgroundJobSnapshot,
  NetworkLogEntry,
  SessionLogRecord,
  UsageStats,
} from "@/api/configTypes";
import type { MioBackendClient } from "@/api/mioClient";
import type { ChatSession } from "@/api/types";
import { registerNodeScopeReset } from "./nodeScopeReset";

const SWR_STORAGE_PREFIX = "mio.desktop.swr.";
const USAGE_SWR_PREFIX = "mio.desktop.swr.usage.v1:";
const USAGE_STALE_MS = 12_000;
const SESSION_INSIGHTS_STALE_MS = 6_000;
const NETWORK_STALE_MS = 6_000;
const MAX_CACHED_SESSIONS = 16;

function upsertBoundedSessionCache<T extends { updatedAt: number }>(
  map: Record<string, T>,
  sessionId: string,
  entry: T,
): Record<string, T> {
  const next: Record<string, T> = { ...map, [sessionId]: entry };
  const keys = Object.keys(next);
  if (keys.length <= MAX_CACHED_SESSIONS) return next;
  let oldestKey = keys[0];
  let oldestTs = next[oldestKey].updatedAt;
  for (let i = 1; i < keys.length; i += 1) {
    const k = keys[i];
    if (k === sessionId) continue;
    if (next[k].updatedAt < oldestTs) {
      oldestTs = next[k].updatedAt;
      oldestKey = k;
    }
  }
  if (oldestKey && oldestKey !== sessionId) {
    delete next[oldestKey];
  }
  return next;
}

export interface CachedSessionLogs {
  records: SessionLogRecord[];
  updatedAt: number;
}

export interface CachedSubagents {
  items: ChatSession[];
  updatedAt: number;
}

function readUsageSnapshot(nodeId: string): UsageStats | null {
  if (!nodeId) return null;
  try {
    const raw = safeStorageGet(`${USAGE_SWR_PREFIX}${nodeId}`);
    if (!raw) return null;
    return JSON.parse(raw) as UsageStats;
  } catch {
    return null;
  }
}

function writeUsageSnapshot(nodeId: string, stats: UsageStats) {
  if (!nodeId) return;
  safeStorageSet(`${USAGE_SWR_PREFIX}${nodeId}`, JSON.stringify(stats));
}

export function purgeNodeSwrSnapshots(nodeId: string) {
  if (!nodeId) return;
  safeStorageRemove(`${USAGE_SWR_PREFIX}${nodeId}`);
}

/** 清理全部前端 SWR 衍生快照（仅触碰 `mio.desktop.swr.*` 前缀，绝不删除 Tier-1 节点/偏好/壁纸数据）。 */
export function purgeAllSwrSnapshots(): void {
  for (const key of safeStorageKeysWithPrefix(SWR_STORAGE_PREFIX)) {
    safeStorageRemove(key);
  }
}

// 进行中的请求去重表（按 nodeId + 槽位去重，切节点立即废弃旧句柄）
const inflight = new Map<string, Promise<unknown>>();

function dedupe<T>(key: string, task: () => Promise<T>): Promise<T> {
  const existing = inflight.get(key) as Promise<T> | undefined;
  if (existing) return existing;
  const run = task().finally(() => {
    if (inflight.get(key) === run) {
      inflight.delete(key);
    }
  });
  inflight.set(key, run);
  return run;
}

export interface SessionInsightsPrefetchOptions {
  includeNet?: boolean;
  includeSubagents?: boolean;
  force?: boolean;
}

interface PageCacheState {
  /** 当前缓存归属节点 ID（严格物理与句柄双隔离，杜绝跨节点串味）。 */
  nodeId: string;
  usageStats: UsageStats | null;
  usageUpdatedAt: number;
  usageLoading: boolean;
  sessionLogs: Record<string, CachedSessionLogs>;
  subagents: Record<string, CachedSubagents>;
  backgroundJobs: BackgroundJobSnapshot[];
  backgroundJobsUpdatedAt: number;
  networkLogs: NetworkLogEntry[];
  networkLogsUpdatedAt: number;
  /** 按服务端 InvalidateScopes 递增的刷新版本号（切节点自动清零，驱动保活设置页按需重载）。 */
  scopeRevisions: Record<string, number>;

  /** 切换或初始化节点句柄：清空旧节点内存态，并 0ms 同步水合新节点磁盘 SWR 底稿。 */
  switchNode: (nodeId: string) => void;
  /** 静默预热或刷新主页用量统计（SWR：先展示旧底稿，后台刷新并落盘）。 */
  ensureUsageStats: (
    client: MioBackendClient | null,
    nodeId: string,
    force?: boolean,
  ) => Promise<UsageStats | null>;
  /** 实况 / 轨迹 / 统计共享会话洞察缓存：同会话日志只拉一次、支持悬停预取与强制刷新。 */
  ensureSessionInsights: (
    client: MioBackendClient | null,
    nodeId: string,
    sessionId: string | null,
    options?: SessionInsightsPrefetchOptions,
  ) => Promise<{
    logs: SessionLogRecord[];
    subagents: ChatSession[];
    jobs: BackgroundJobSnapshot[];
    netLogs: NetworkLogEntry[];
  }>;
  /** 收到 SSE 事件后标记当前会话日志过期，保证下次读取拿到最新记录。 */
  markSessionLogsStale: (sessionId?: string | null) => void;
  /** 收到用量变化信号后标记统计过期（不清空旧画面，避免闪回 0）。 */
  markUsageStale: () => void;
  /** 收到 SSE invalidate 后递增对应域版本号（供保活设置/业务子页订阅自刷）。 */
  bumpScope: (scope: string) => void;
}

export const usePageCacheStore = create<PageCacheState>((set, get) => ({
  nodeId: "",
  usageStats: null,
  usageUpdatedAt: 0,
  usageLoading: false,
  sessionLogs: {},
  subagents: {},
  backgroundJobs: [],
  backgroundJobsUpdatedAt: 0,
  networkLogs: [],
  networkLogsUpdatedAt: 0,
  scopeRevisions: {},

  switchNode(nodeId) {
    const cur = get();
    const alreadyClean = !nodeId
      ? cur.nodeId === "" &&
        cur.usageStats === null &&
        cur.backgroundJobs.length === 0 &&
        cur.networkLogs.length === 0 &&
        Object.keys(cur.sessionLogs).length === 0 &&
        Object.keys(cur.subagents).length === 0 &&
        Object.keys(cur.scopeRevisions).length === 0
      : cur.nodeId === nodeId && cur.usageStats !== null;
    if (alreadyClean) {
      return;
    }
    inflight.clear();
    set({
      nodeId,
      usageStats: readUsageSnapshot(nodeId),
      usageUpdatedAt: 0,
      usageLoading: false,
      sessionLogs: {},
      subagents: {},
      backgroundJobs: [],
      backgroundJobsUpdatedAt: 0,
      networkLogs: [],
      networkLogsUpdatedAt: 0,
      scopeRevisions: {},
    });
  },

  async ensureUsageStats(client, nodeId, force = false) {
    if (!nodeId) return null;
    if (get().nodeId !== nodeId) {
      get().switchNode(nodeId);
    }
    const now = Date.now();
    const cur = get();
    if (!force && cur.usageStats && now - cur.usageUpdatedAt < USAGE_STALE_MS) {
      return cur.usageStats;
    }
    if (!client) {
      if (cur.usageLoading) set({ usageLoading: false });
      return cur.usageStats;
    }
    return dedupe(`usage:${nodeId}`, async () => {
      if (get().usageStats === null) {
        set({ usageLoading: true });
      }
      try {
        const fresh = await client.getUsageStats();
        if (get().nodeId !== nodeId) return get().usageStats;
        if (!fresh) {
          set({ usageLoading: false });
          return get().usageStats;
        }
        writeUsageSnapshot(nodeId, fresh);
        set({ usageStats: fresh, usageUpdatedAt: Date.now(), usageLoading: false });
        return fresh;
      } catch {
        if (get().nodeId === nodeId) {
          set({ usageLoading: false });
        }
        return get().usageStats;
      }
    });
  },

  async ensureSessionInsights(client, nodeId, sessionId, options = {}) {
    const { includeNet = false, includeSubagents = false, force = false } = options;
    if (nodeId && get().nodeId !== nodeId) {
      get().switchNode(nodeId);
    }
    const cur = get();
    const cachedLogs = sessionId ? cur.sessionLogs[sessionId] : undefined;
    const cachedSubs = sessionId ? cur.subagents[sessionId] : undefined;
    if (!client) {
      return {
        logs: cachedLogs?.records ?? [],
        subagents: cachedSubs?.items ?? [],
        jobs: cur.backgroundJobs,
        netLogs: cur.networkLogs,
      };
    }

    const now = Date.now();
    const tasks: Promise<unknown>[] = [];

    const needLogs =
      Boolean(sessionId) &&
      (force || !cachedLogs || now - cachedLogs.updatedAt > SESSION_INSIGHTS_STALE_MS);
    if (needLogs && sessionId) {
      tasks.push(
        dedupe(`logs:${nodeId}:${sessionId}`, async () => {
          const records = await client.readSessionLogs(sessionId).catch(() => null);
          if (records === null || get().nodeId !== nodeId) return;
          set((s) => ({
            sessionLogs: upsertBoundedSessionCache(s.sessionLogs, sessionId, {
              records,
              updatedAt: Date.now(),
            }),
          }));
        }),
      );
    }

    const needSubs =
      includeSubagents &&
      Boolean(sessionId) &&
      (force || !cachedSubs || now - cachedSubs.updatedAt > SESSION_INSIGHTS_STALE_MS);
    if (needSubs && sessionId) {
      tasks.push(
        dedupe(`subs:${nodeId}:${sessionId}`, async () => {
          const items = await client.listSubagentSessions(sessionId).catch(() => null);
          if (items === null || get().nodeId !== nodeId) return;
          set((s) => ({
            subagents: upsertBoundedSessionCache(s.subagents, sessionId, {
              items,
              updatedAt: Date.now(),
            }),
          }));
        }),
      );
    }

    const needJobs =
      includeSubagents &&
      (force || now - cur.backgroundJobsUpdatedAt > SESSION_INSIGHTS_STALE_MS);
    if (needJobs) {
      tasks.push(
        dedupe(`jobs:${nodeId}`, async () => {
          const items = await client.listBackgroundJobs().catch(() => null);
          if (items === null || get().nodeId !== nodeId) return;
          set({ backgroundJobs: items, backgroundJobsUpdatedAt: Date.now() });
        }),
      );
    }

    const needNet =
      includeNet && (force || now - cur.networkLogsUpdatedAt > NETWORK_STALE_MS);
    if (needNet) {
      tasks.push(
        dedupe(`net:${nodeId}`, async () => {
          const items = await client.listNetworkLogs().catch(() => null);
          if (items === null || get().nodeId !== nodeId) return;
          set({ networkLogs: items, networkLogsUpdatedAt: Date.now() });
        }),
      );
    }

    if (tasks.length > 0) {
      await Promise.all(tasks);
    }

    const latest = get();
    return {
      logs: sessionId ? latest.sessionLogs[sessionId]?.records ?? [] : [],
      subagents: sessionId ? latest.subagents[sessionId]?.items ?? [] : [],
      jobs: latest.backgroundJobs,
      netLogs: latest.networkLogs,
    };
  },

  markSessionLogsStale(sessionId) {
    if (!sessionId) {
      set({ backgroundJobsUpdatedAt: 0, networkLogsUpdatedAt: 0 });
      return;
    }
    set((s) => {
      const nextLogs = { ...s.sessionLogs };
      if (nextLogs[sessionId]) {
        nextLogs[sessionId] = { ...nextLogs[sessionId], updatedAt: 0 };
      }
      const nextSubs = { ...s.subagents };
      if (nextSubs[sessionId]) {
        nextSubs[sessionId] = { ...nextSubs[sessionId], updatedAt: 0 };
      }
      return {
        sessionLogs: nextLogs,
        subagents: nextSubs,
        backgroundJobsUpdatedAt: 0,
        networkLogsUpdatedAt: 0,
      };
    });
  },

  markUsageStale() {
    set({ usageUpdatedAt: 0 });
  },

  bumpScope(scope) {
    if (!scope) return;
    set((s) => ({
      scopeRevisions: {
        ...s.scopeRevisions,
        [scope]: (s.scopeRevisions[scope] ?? 0) + 1,
      },
    }));
  },
}));

registerNodeScopeReset((nextNodeId, options) => {
  const hydrate = options?.hydratePageCache ?? Boolean(nextNodeId);
  usePageCacheStore.getState().switchNode(hydrate ? nextNodeId : "");
});

/** 订阅一个或多个服务端 InvalidateScopes（含 `all`）的聚合版本号，用于保活设置/业务子页收到 SSE 后无感刷新。 */
export function useScopeRevision(...scopes: string[]): number {
  return usePageCacheStore((s) => {
    let total = s.scopeRevisions.all ?? 0;
    for (const scope of scopes) {
      total += s.scopeRevisions[scope] ?? 0;
    }
    return total;
  });
}
