import type { ChatMessage } from "@/api/types";

export interface CommittedMergeResult {
  messages: ChatMessage[];
  versions: Record<string, string[]>;
  siblingIds: Set<string>;
}

/**
 * 将服务端提交落库的消息合并回当前会话时间线（单轨 Agent 线性语义）：
 * - 若正在单轨重试旧消息（replacingMessageId 命中），原位替换并截断其后的过期下游消息；
 * - 若同 id / replyId 已存在，原地更新，不破坏历史顺序；
 * - 用户消息落库时清理 `optimistic-*` 乐观占位气泡，并立刻收口全部多版本映射为单元素（锁死开场白切换器）。
 */
export function mergeCommittedMessage(
  messages: ChatMessage[],
  versions: Record<string, string[]>,
  committed: ChatMessage,
  replyId?: string | null,
  evVersions?: string[] | null,
  replacingMessageId?: string | null,
): CommittedMergeResult {
  const siblingIds = new Set<string>();
  if (Array.isArray(evVersions)) {
    for (const vid of evVersions) {
      if (vid) siblingIds.add(vid);
    }
  }
  const existingGroup = versions[committed.id];
  if (Array.isArray(existingGroup)) {
    for (const vid of existingGroup) {
      if (vid) siblingIds.add(vid);
    }
  }
  if (replacingMessageId) {
    siblingIds.add(replacingMessageId);
  }

  const matchesTarget = (m: ChatMessage): boolean =>
    m.id === committed.id ||
    (Boolean(replyId) && m.id === replyId) ||
    (siblingIds.size > 0 && siblingIds.has(m.id));

  const replaceIdx = messages.findIndex(matchesTarget);
  const truncatingRegen = Boolean(replacingMessageId) && replaceIdx >= 0;
  const nextMessages: ChatMessage[] = [];
  let inserted = false;

  for (let i = 0; i < messages.length; i++) {
    const m = messages[i];
    if (committed.role === "User" && m.id.startsWith("optimistic-")) {
      continue;
    }
    if (matchesTarget(m)) {
      if (!inserted && i === replaceIdx) {
        nextMessages.push(committed);
        inserted = true;
        if (truncatingRegen) break;
      }
      continue;
    }
    nextMessages.push(m);
  }
  if (!inserted) {
    nextMessages.push(committed);
  }

  const hasUser = nextMessages.some((m) => m.role === "User");
  let nextVersions: Record<string, string[]>;
  if (hasUser) {
    nextVersions = {};
    for (const m of nextMessages) {
      nextVersions[m.id] = [m.id];
    }
  } else {
    nextVersions = { ...versions };
    if (Array.isArray(evVersions) && evVersions.length > 0) {
      for (const vid of evVersions) {
        nextVersions[vid] = evVersions;
      }
    }
  }

  return { messages: nextMessages, versions: nextVersions, siblingIds };
}

export function shouldClearLiveReplyOnCommit(
  liveReply: { replyId: string; replacingMessageId?: string | null } | null,
  committedId: string,
  replyId: string | null | undefined,
  siblingIds: Set<string>,
): boolean {
  if (!liveReply) return false;
  if (liveReply.replyId === committedId) return true;
  if (replyId && liveReply.replyId === replyId) return true;
  if (liveReply.replacingMessageId && siblingIds.has(liveReply.replacingMessageId)) return true;
  return false;
}
