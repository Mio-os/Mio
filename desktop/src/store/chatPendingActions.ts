import type { StoreApi } from "zustand";
import type { MioBackendClient } from "@/api/mioClient";
import type { ChatMessagePart, PendingMessageItem } from "@/api/types";
import type { ChatState } from "./chatStateTypes";
import { getConfigNodeEpoch } from "./chatSessionConfigActions";
import {
  bumpDomainGlobal,
  bumpSessionDomain,
  getGlobalDomainVersion,
  getSessionDomainVersion,
  isSessionDomainCurrent,
} from "./chatStreamLifecycle";
import { captureEpoch } from "./epochGuard";

type SetState = StoreApi<ChatState>["setState"];
type GetState = StoreApi<ChatState>["getState"];

/** 采样待发队列单调版本号（按会话隔离），供 HTTP 拉取（listPendingMessages / watchSession）防慢响应覆盖新 SSE。 */
export function getPendingQueueVersion(sid?: string): number {
  return sid ? getSessionDomainVersion(sid, "pendingQueue") : getGlobalDomainVersion("pendingQueue");
}

/** 推进待发队列单调版本号（SSE 权威更新、切会话、乐观修改或 HTTP 落盘时调用）。 */
export function bumpPendingQueueVersion(sid?: string): number {
  return sid ? bumpSessionDomain(sid, "pendingQueue") : bumpDomainGlobal("pendingQueue");
}

/** 校验在途请求启动时的版本是否仍为当前最新，若期间有更新鲜 SSE 或状态切换则返回 false。 */
export function isPendingQueueVersionCurrent(versionAtStart: number, sid?: string): boolean {
  return sid
    ? isSessionDomainCurrent(sid, "pendingQueue", versionAtStart)
    : getGlobalDomainVersion("pendingQueue") === versionAtStart;
}

/** 投影服务端权威 SSE `pending_queue` 事件：立刻推进版本号，使更早发出的在途 HTTP 列表/快照自然失效。 */
export function applyServerPendingQueue(
  set: SetState,
  get: GetState,
  sid: string,
  items: PendingMessageItem[],
): void {
  if (get().activeSessionId !== sid) return;
  bumpPendingQueueVersion(sid);
  set({ pendingQueue: items });
}

async function refreshPendingQueue(
  set: SetState,
  get: GetState,
  client: MioBackendClient,
  sid: string,
  clearBannerError: boolean,
  isFresh: () => boolean,
): Promise<void> {
  if (!isFresh() || get().activeSessionId !== sid) return;
  if (typeof client.listPendingMessages !== "function") {
    if (clearBannerError) set({ bannerError: null, bannerErrorRetry: null });
    return;
  }
  const listVer = bumpPendingQueueVersion(sid);
  const pending = await client.listPendingMessages(sid).catch(() => null);
  if (!isFresh() || get().activeSessionId !== sid) return;
  if (pending !== null && isPendingQueueVersionCurrent(listVer, sid)) {
    bumpPendingQueueVersion(sid);
    set(
      clearBannerError
        ? { pendingQueue: pending, bannerError: null, bannerErrorRetry: null }
        : { pendingQueue: pending },
    );
  } else if (clearBannerError) {
    set({ bannerError: null, bannerErrorRetry: null });
  }
}

/**
 * 终态防漏帧兜底：SSE `terminal` 抵达时若当前会话仍残留非空 `pendingQueue`，
 * 经版本守卫回查 `listPendingMessages(sid)`：
 * - 漏收 `pending_queue([])` 造成的幽灵胶囊立刻清零；
 * - 后端合法保留的排队项（例如 `/stop` 取消当前回合后保留的 queued Turn）原样保留。
 */
export function reconcilePendingQueueOnTerminal(
  set: SetState,
  get: GetState,
  client: MioBackendClient | null,
  sid: string,
  isStale: () => boolean,
): void {
  if (!client || typeof client.listPendingMessages !== "function") return;
  const cur = get();
  if (cur.activeSessionId !== sid || cur.pendingQueue.length === 0) return;
  const versionAtStart = getPendingQueueVersion(sid);
  client
    .listPendingMessages(sid)
    .then((items) => {
      if (
        isStale() ||
        get().activeSessionId !== sid ||
        !isPendingQueueVersionCurrent(versionAtStart, sid)
      ) {
        return;
      }
      bumpPendingQueueVersion(sid);
      set({ pendingQueue: Array.isArray(items) ? items : [] });
    })
    .catch((err) => {
      if (!isStale()) {
        console.warn("[chatPendingActions] 终态对齐待发队列失败:", err);
      }
    });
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
  const guard = captureEpoch(getConfigNodeEpoch);
  try {
    const ok = await client.enqueueMessage(sid, parts);
    await refreshPendingQueue(set, get, client, sid, ok, guard.isFresh);
    if (!ok) {
      guard.apply(() => {
        if (get().activeSessionId === sid) {
          set({
            bannerError: "排队发送失败：当前轮次已结束或队列暂不可用，请重试",
            bannerErrorRetry: null,
          });
        }
      });
    }
    return ok;
  } catch (err) {
    guard.apply(() => {
      if (get().activeSessionId === sid) {
        set({
          bannerError: `排队发送失败：${err instanceof Error ? err.message : String(err)}`,
          bannerErrorRetry: null,
        });
      }
    });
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
  const guard = captureEpoch(getConfigNodeEpoch);
  try {
    const ok = await client.stopAndSendPending(sid, activeRunId ?? "", pendingId);
    await refreshPendingQueue(set, get, client, sid, ok, guard.isFresh);
    if (!ok) {
      guard.apply(() => {
        if (get().activeSessionId === sid) {
          set({
            bannerError: "插队直发失败：当前轮次已变更或消息已移出队列",
            bannerErrorRetry: null,
          });
        }
      });
    }
  } catch (err) {
    guard.apply(() => {
      if (get().activeSessionId === sid) {
        set({
          bannerError: `插队直发失败：${err instanceof Error ? err.message : String(err)}`,
          bannerErrorRetry: null,
        });
      }
    });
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
  const guard = captureEpoch(getConfigNodeEpoch);
  try {
    const ok = await client.promotePending(sid, pendingId);
    await refreshPendingQueue(set, get, client, sid, false, guard.isFresh);
    if (!ok) {
      guard.apply(() => {
        if (get().activeSessionId === sid) {
          set({
            bannerError: "置顶排队消息失败：消息已移出队列",
            bannerErrorRetry: null,
          });
        }
      });
    }
  } catch (err) {
    guard.apply(() => {
      if (get().activeSessionId === sid) {
        set({
          bannerError: `置顶排队消息失败：${err instanceof Error ? err.message : String(err)}`,
          bannerErrorRetry: null,
        });
      }
    });
  }
}

/** 移除排队中的指定消息（仅在同节点、会话未切换且期间无更新鲜队列变更时才允许异常回滚）。 */
export async function runDeletePending(
  set: SetState,
  get: GetState,
  client: MioBackendClient | null,
  pendingId: string,
): Promise<void> {
  const sid = get().activeSessionId;
  if (!client || !sid) return;
  const guard = captureEpoch(getConfigNodeEpoch);
  const prev = get().pendingQueue;
  const optimisticVer = bumpPendingQueueVersion(sid);
  set({ pendingQueue: prev.filter((item) => item.id !== pendingId) });
  try {
    const ok = await client.deletePending(sid, pendingId);
    if (!ok) {
      await refreshPendingQueue(set, get, client, sid, false, guard.isFresh);
    }
  } catch (err) {
    const errMsg = `取消排队消息失败：${err instanceof Error ? err.message : String(err)}`;
    guard.apply(() => {
      if (get().activeSessionId !== sid) return;
      if (isPendingQueueVersionCurrent(optimisticVer, sid)) {
        bumpPendingQueueVersion(sid);
        set({ pendingQueue: prev, bannerError: errMsg, bannerErrorRetry: null });
      } else {
        set({ bannerError: errMsg, bannerErrorRetry: null });
      }
    });
  }
}
