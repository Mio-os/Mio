import type { ChatMessage } from "@/api/types";

export interface CommittedMergeResult {
  messages: ChatMessage[];
  versions: Record<string, string[]>;
  siblingIds: Set<string>;
}

function findCommittedInsertIndex(nextMessages: ChatMessage[], committed: ChatMessage): number {
  const committedOrder =
    typeof committed.slotOrder === "number" && committed.slotOrder > 0 ? committed.slotOrder : 0;
  if (committedOrder > 0) {
    let prevOrder = 0;
    let hasPositive = false;
    let monotonic = true;
    let firstGreaterIdx = -1;
    for (let i = 0; i < nextMessages.length; i++) {
      const ord = nextMessages[i].slotOrder;
      if (typeof ord === "number" && ord > 0) {
        hasPositive = true;
        if (ord < prevOrder) {
          monotonic = false;
          break;
        }
        prevOrder = ord;
        if (firstGreaterIdx < 0 && ord > committedOrder) {
          firstGreaterIdx = i;
        }
      }
    }
    if (monotonic && hasPositive && firstGreaterIdx >= 0) {
      return firstGreaterIdx;
    }
  }

  const summaryPart = Array.isArray(committed.parts)
    ? committed.parts.find((p) => p.type === "summary")
    : undefined;
  if (summaryPart && summaryPart.type === "summary" && summaryPart.foldedToId) {
    const anchorIdx = nextMessages.findIndex((m) => m.id === summaryPart.foldedToId);
    if (anchorIdx >= 0) {
      return anchorIdx + 1;
    }
  }

  return nextMessages.length;
}

/**
 * 将服务端提交落库的消息合并回当前会话时间线（单轨 Agent 线性语义）：
 * - 若正在单轨重试旧消息（replacingMessageId 命中），原位替换并截断其后的过期下游消息；
 * - 若同 id / replyId 已存在，原地更新，不破坏历史顺序；
 * - 若新落库消息携带有效 `slotOrder` 或为中段压缩摘要，按单调 `slotOrder` / `foldedToId` 精确落位，严禁盲追加到尾部破坏顺序与重试按钮；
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
    const insertIdx = findCommittedInsertIndex(nextMessages, committed);
    if (insertIdx >= nextMessages.length) {
      nextMessages.push(committed);
    } else {
      nextMessages.splice(insertIdx, 0, committed);
    }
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

function isAssistantRole(role?: string | null): boolean {
  return typeof role === "string" && role.trim().toLowerCase() === "assistant";
}

export function shouldClearLiveReplyOnCommit(
  liveReply: { replyId: string; replacingMessageId?: string | null } | null,
  committedId: string,
  replyId: string | null | undefined,
  siblingIds: Set<string>,
  committedFinishedAt?: number | null,
  committedRole?: string | null,
): boolean {
  if (!liveReply) return false;
  if (committedRole != null && !isAssistantRole(committedRole)) return false;
  if (committedFinishedAt === null) return false;
  if (isAssistantRole(committedRole) && committedFinishedAt == null) return false;
  if (liveReply.replyId === committedId) return true;
  if (replyId && liveReply.replyId === replyId) return true;
  if (liveReply.replacingMessageId && siblingIds.has(liveReply.replacingMessageId)) return true;
  return false;
}

export interface TimelineReconcileResult {
  messages: ChatMessage[];
  versions: Record<string, string[]>;
  reconciled: boolean;
}

/**
 * 将服务端权威时间线与当前前端状态对账：
 * - 若当前不存在 `optimistic-*` 占位气泡，直接采用服务端时间线；
 * - 若服务端已落库目标用户消息（精确命中 `user_${requestId}`，或服务端用户消息数已覆盖本地含乐观占位时的用户数），
 *   则立即采用服务端权威消息（同时保留在 `getTimeline` 在途期间由 SSE 抢先落库的后续非乐观消息防闪丢）；
 * - 若服务端尚未落库该用户消息，则保留本地乐观气泡，避免刚发出的消息短暂消失。
 */
export function reconcileServerTimeline(
  currentMessages: ChatMessage[],
  currentVersions: Record<string, string[]>,
  serverMessages: ChatMessage[],
  serverVersions: Record<string, string[]>,
  expectedUserMessageId?: string | null,
): TimelineReconcileResult {
  const firstOptimisticIdx = currentMessages.findIndex((m) => m.id.startsWith("optimistic-"));
  if (firstOptimisticIdx < 0) {
    if (expectedUserMessageId) {
      const expectedIdx = currentMessages.findIndex((m) => m.id === expectedUserMessageId);
      if (expectedIdx >= 0) {
        const serverHasExpected = serverMessages.some((m) => m.id === expectedUserMessageId);
        if (!serverHasExpected) {
          return { messages: currentMessages, versions: currentVersions, reconciled: false };
        }
        const serverIds = new Set(serverMessages.map((m) => m.id));
        const extraCommitted = currentMessages
          .slice(expectedIdx + 1)
          .filter((m) => !m.id.startsWith("optimistic-") && !serverIds.has(m.id));
        if (extraCommitted.length > 0) {
          const merged = [...serverMessages, ...extraCommitted];
          const nextVersions: Record<string, string[]> = Object.fromEntries(
            merged.map((m) => [m.id, [m.id]]),
          );
          return { messages: merged, versions: nextVersions, reconciled: true };
        }
      }
    }
    return { messages: serverMessages, versions: serverVersions, reconciled: true };
  }

  const matchedExpected = Boolean(
    expectedUserMessageId && serverMessages.some((m) => m.id === expectedUserMessageId),
  );
  const currentUserCount = currentMessages.filter((m) => m.role === "User").length;
  const serverUserCount = serverMessages.filter((m) => m.role === "User").length;

  if (!matchedExpected && serverUserCount < currentUserCount) {
    return { messages: currentMessages, versions: currentVersions, reconciled: false };
  }

  const serverIds = new Set(serverMessages.map((m) => m.id));
  const merged = [...serverMessages];
  for (let i = firstOptimisticIdx + 1; i < currentMessages.length; i++) {
    const m = currentMessages[i];
    if (!m.id.startsWith("optimistic-") && !serverIds.has(m.id)) {
      merged.push(m);
      serverIds.add(m.id);
    }
  }

  const hasUser = merged.some((m) => m.role === "User");
  const nextVersions: Record<string, string[]> = hasUser
    ? Object.fromEntries(merged.map((m) => [m.id, [m.id]]))
    : { ...serverVersions };

  return { messages: merged, versions: nextVersions, reconciled: true };
}
