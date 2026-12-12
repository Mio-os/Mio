import type { ChatMessage } from "@/api/types";

export interface CommittedMergeResult {
  messages: ChatMessage[];
  versions: Record<string, string[]>;
  siblingIds: Set<string>;
}

/**
 * 将服务端提交落库的消息合并回当前会话时间线：
 * - 若该消息属于某组多版本（如「重新生成」产生的新兄弟版本），在原位替换同组旧版本，绝不并排堆叠两张气泡；
 * - 若同 id / replyId 已存在，原地更新，不破坏历史顺序；
 * - 用户消息落库时顺手清理 `optimistic-*` 乐观占位气泡。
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
      }
      continue;
    }
    nextMessages.push(m);
  }
  if (!inserted) {
    nextMessages.push(committed);
  }

  const nextVersions = { ...versions };
  if (Array.isArray(evVersions) && evVersions.length > 0) {
    for (const vid of evVersions) {
      nextVersions[vid] = evVersions;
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
