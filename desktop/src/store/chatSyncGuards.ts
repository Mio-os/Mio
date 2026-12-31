/**
 * 聊天 Store 跨异步单调序号守卫（供 `chatStore.ts` 与 `chatServerEvents.ts` 共享，防止循环依赖）：
 * 统一拦截切节点、A→B→A 快速切换、旧水合与陈旧时间线回写。
 */

let timelineFetchSeq = 0;
let lastFullTimelineSeq = 0;
let selectSessionSeq = 0;
let hydrateSeq = 0;
let selectModelSeq = 0;
let selectThinkingSeq = 0;

export function bumpTimelineFetchSeq(): number {
  timelineFetchSeq += 1;
  return timelineFetchSeq;
}

export function getTimelineFetchSeq(): number {
  return timelineFetchSeq;
}

export function markFullTimelineApplied(seq: number): void {
  if (seq > lastFullTimelineSeq) {
    lastFullTimelineSeq = seq;
  }
}

export function getLastFullTimelineSeq(): number {
  return lastFullTimelineSeq;
}

export function bumpSelectSessionSeq(): number {
  selectSessionSeq += 1;
  return selectSessionSeq;
}

export function getSelectSessionSeq(): number {
  return selectSessionSeq;
}

export function bumpHydrateSeq(): number {
  hydrateSeq += 1;
  return hydrateSeq;
}

export function getHydrateSeq(): number {
  return hydrateSeq;
}

export function bumpSelectModelSeq(): number {
  selectModelSeq += 1;
  return selectModelSeq;
}

export function getSelectModelSeq(): number {
  return selectModelSeq;
}

export function bumpSelectThinkingSeq(): number {
  selectThinkingSeq += 1;
  return selectThinkingSeq;
}

export function getSelectThinkingSeq(): number {
  return selectThinkingSeq;
}

/** 切节点或全局重置时推进全部单调序号，确保所有在途旧请求返回后立即作废。 */
export function resetChatSyncGuards(): void {
  timelineFetchSeq += 1;
  lastFullTimelineSeq = timelineFetchSeq;
  selectSessionSeq += 1;
  hydrateSeq += 1;
  selectModelSeq += 1;
  selectThinkingSeq += 1;
}

/** 构造带诊断日志的可控降级 catch 回调（陈旧 epoch 下不刷噪音日志）。 */
export function warnFallback<T>(
  label: string,
  fallback: T,
  isCurrent: () => boolean,
): (err: unknown) => T {
  return (err: unknown) => {
    if (isCurrent()) {
      console.warn(`[chatStore] ${label} 失败，已降级:`, err);
    }
    return fallback;
  };
}
