import type { ChatMessage, ChatMessagePart, GenerationStats, TokenUsage } from "@/api/types";
import type { AssistantHeaderMode } from "@/store/preferencesStore";
import {
  EMPTY_PROCESS_TIMELINE,
  extractAssistantContentBatches,
  extractTurnProcessTimeline,
  type AssistantContentBatch,
  type AssistantProcessTimeline,
  type BubbleGroupPosition,
  type TurnTimelineSource,
} from "./turnProcessModel";

type DeliverablePart = Extract<ChatMessagePart, { type: "deliverable" }>;

const EMPTY_BATCHES: AssistantContentBatch[] = [];
const EMPTY_POSITIONS: BubbleGroupPosition[] = [];
const EMPTY_DELIVERABLES: DeliverablePart[] = [];

export interface DesktopTurnPresentationRow {
  isEventTrigger: boolean;
  suppressStandaloneEventCard: boolean;
  showAssistantHeader: boolean;
  isTurnContinuation: boolean;
  renderRow: boolean;
  hasVisibleBody: boolean;
  isSummaryMessage: boolean;
  turnHeadMessageId: string | null;
  turnEndMessageId: string | null;
  turnEndIndex: number;
  turnMessageIds: string[];
  turnActive: boolean;
  turnTimeline: AssistantProcessTimeline;
  contentBatches: AssistantContentBatch[];
  batchPositions: BubbleGroupPosition[];
  showBottomActions: boolean;
  showDeliverables: boolean;
  turnCopyableText: string | null;
  turnDeliverables: DeliverablePart[];
  turnStats: { usage?: TokenUsage | null; stats?: GenerationStats | null } | null;
}

export interface ProcessTurnSummary {
  turnHeadMessageId: string;
  timeline: AssistantProcessTimeline;
  isLiveStreaming: boolean;
}

export interface DesktopTurnPresentationResult {
  rows: DesktopTurnPresentationRow[];
  processTurns: ProcessTurnSummary[];
}

export interface DesktopTurnRowMeta {
  /** 是否渲染事件触发卡（role === "User" 且 source !== "user"），绝不误画成用户气泡。 */
  isEventTrigger: boolean;
  /** 是否显示助手头部行（每回合仅首条可见助手气泡显示；Summary 恒为 false）。 */
  showAssistantHeader: boolean;
  /** 是否为同回合续答气泡（用于收紧与上一气泡间距）。 */
  isTurnContinuation: boolean;
}

export interface DesktopTurnScanState {
  turnOpen: boolean;
  activeIdentity: string;
}

export interface DesktopTurnScanResult {
  meta: DesktopTurnRowMeta[];
  endState: DesktopTurnScanState;
}

export function normalizeMessageSource(raw?: string | null): string {
  const trimmed = raw?.trim().toLowerCase();
  return trimmed && trimmed.length > 0 ? trimmed : "user";
}

export function isDesktopEventTrigger(message: ChatMessage): boolean {
  return message.role === "User" && normalizeMessageSource(message.source) !== "user";
}

export function isDesktopIntraTurnEvent(message: ChatMessage): boolean {
  if (message.role !== "User") return false;
  const source = normalizeMessageSource(message.source);
  if (source === "goal") return true;
  return (source === "subagent" || source === "job") && message.receiptPlacement?.toUpperCase() === "SAME_RUN";
}

export function isDesktopSummaryMessage(message: ChatMessage): boolean {
  return message.parts.some((p) => p.type === "summary");
}

function effectiveModelIdentity(message: ChatMessage, selectedModelId?: string): string {
  return message.modelId?.trim() || selectedModelId?.trim() || "";
}

export function computeDesktopTurnStep(
  message: ChatMessage,
  assistantHeaderMode: AssistantHeaderMode,
  selectedModelId: string | undefined,
  state: DesktopTurnScanState,
): { row: DesktopTurnRowMeta; nextState: DesktopTurnScanState } {
  if (isDesktopSummaryMessage(message)) {
    return {
      row: { isEventTrigger: false, showAssistantHeader: false, isTurnContinuation: false },
      nextState: { turnOpen: false, activeIdentity: "" },
    };
  }
  if (message.role === "User") {
    const eventTrigger = isDesktopEventTrigger(message);
    const resetsTurn = !eventTrigger || !isDesktopIntraTurnEvent(message);
    return {
      row: { isEventTrigger: eventTrigger, showAssistantHeader: false, isTurnContinuation: false },
      nextState: resetsTurn ? { turnOpen: false, activeIdentity: "" } : state,
    };
  }
  const identity =
    assistantHeaderMode === "model" ? effectiveModelIdentity(message, selectedModelId) : "assistant";
  const sameTurn = state.turnOpen && state.activeIdentity === identity;
  return {
    row: { isEventTrigger: false, showAssistantHeader: assistantHeaderMode !== "hidden" && !sameTurn, isTurnContinuation: sameTurn },
    nextState: { turnOpen: true, activeIdentity: identity },
  };
}

export function scanDesktopTurnMeta(
  items: ReadonlyArray<{ message: ChatMessage; streaming: boolean }>,
  assistantHeaderMode: AssistantHeaderMode,
  selectedModelId?: string,
  initialState: DesktopTurnScanState = { turnOpen: false, activeIdentity: "" },
): DesktopTurnScanResult {
  const meta: DesktopTurnRowMeta[] = new Array(items.length);
  let state = initialState;
  for (let i = 0; i < items.length; i++) {
    const step = computeDesktopTurnStep(items[i].message, assistantHeaderMode, selectedModelId, state);
    meta[i] = step.row;
    state = step.nextState;
  }
  return { meta, endState: state };
}

export function computeDesktopTurnMeta(
  items: ReadonlyArray<{ message: ChatMessage; streaming: boolean }>,
  assistantHeaderMode: AssistantHeaderMode,
  selectedModelId?: string,
): DesktopTurnRowMeta[] {
  return scanDesktopTurnMeta(items, assistantHeaderMode, selectedModelId).meta;
}

interface CachedParsedMessage {
  isSummary: boolean;
  isEventTrigger: boolean;
  isIntraTurnEvent: boolean;
  isHard: boolean;
  hasNonNativePart: boolean;
  parts: readonly ChatMessagePart[];
  eventSnapshot: ChatMessage | null;
  batches: AssistantContentBatch[];
  deliverables: DeliverablePart[];
  hasProcess: boolean;
  hasBody: boolean;
}

function parseMessageParts(message: ChatMessage): CachedParsedMessage {
  const parts = message.parts;
  const isSummary = parts.some((p) => p.type === "summary");
  const hasNonNativePart = parts.some((p) => p.type !== "native_state");
  if (message.role === "User") {
    const isEventTrigger = isDesktopEventTrigger(message);
    const isIntraTurnEvent = isDesktopIntraTurnEvent(message);
    return {
      isSummary,
      isEventTrigger,
      isIntraTurnEvent,
      isHard: isSummary || !isIntraTurnEvent,
      hasNonNativePart,
      parts,
      eventSnapshot: isIntraTurnEvent ? { ...message, parts } : null,
      batches: EMPTY_BATCHES,
      deliverables: EMPTY_DELIVERABLES,
      hasProcess: false,
      hasBody: !isEventTrigger,
    };
  }
  const rawBatches = extractAssistantContentBatches(message.id, parts);
  const rawDeliverables = parts.filter((p): p is DeliverablePart => p.type === "deliverable");
  const hasProcess = parts.some((p) => p.type === "thinking" || p.type === "tool" || p.type === "hook");
  return {
    isSummary,
    isEventTrigger: false,
    isIntraTurnEvent: false,
    isHard: isSummary,
    hasNonNativePart,
    parts,
    eventSnapshot: null,
    batches: rawBatches.length > 0 ? rawBatches : EMPTY_BATCHES,
    deliverables: rawDeliverables.length > 0 ? rawDeliverables : EMPTY_DELIVERABLES,
    hasProcess,
    hasBody: rawBatches.length > 0,
  };
}

type ItemParser = (item: { message: ChatMessage; streaming: boolean }) => CachedParsedMessage;
const defaultParseItem: ItemParser = (item) => parseMessageParts(item.message);

type OpenTurnEntry =
  | { kind: "assistant"; index: number; message: ChatMessage; streaming: boolean; parsed: CachedParsedMessage; batchPositions: BubbleGroupPosition[] }
  | { kind: "intra_turn_event"; index: number; message: ChatMessage; parsed: CachedParsedMessage };

function makeDefaultRow(index: number, messageId: string): DesktopTurnPresentationRow {
  return {
    isEventTrigger: false,
    suppressStandaloneEventCard: false,
    showAssistantHeader: false,
    isTurnContinuation: false,
    renderRow: false,
    hasVisibleBody: false,
    isSummaryMessage: false,
    turnHeadMessageId: messageId,
    turnEndMessageId: messageId,
    turnEndIndex: index,
    turnMessageIds: [messageId],
    turnActive: false,
    turnTimeline: EMPTY_PROCESS_TIMELINE,
    contentBatches: EMPTY_BATCHES,
    batchPositions: EMPTY_POSITIONS,
    showBottomActions: false,
    showDeliverables: false,
    turnCopyableText: null,
    turnDeliverables: EMPTY_DELIVERABLES,
    turnStats: null,
  };
}

function hasOnlyTrailingEmptyAssistants(
  items: ReadonlyArray<{ message: ChatMessage; streaming: boolean }>,
  afterIndex: number,
  parseItem: ItemParser,
): boolean {
  for (let i = afterIndex + 1; i < items.length; i++) {
    if (items[i].message.role !== "Assistant") return false;
    const parsed = parseItem(items[i]);
    if (parsed.isSummary || parsed.hasNonNativePart) return false;
  }
  return true;
}

function groupPositionOf(index: number, total: number): BubbleGroupPosition {
  return total <= 1 ? "solo" : index === 0 ? "first" : index === total - 1 ? "last" : "middle";
}

function aggregateTurnStats(messages: readonly ChatMessage[]): DesktopTurnPresentationRow["turnStats"] {
  const withStats = messages.filter((m) => m.usage != null || m.stats != null);
  if (withStats.length === 0) return null;
  if (withStats.length === 1) return { usage: withStats[0].usage ?? null, stats: withStats[0].stats ?? null };
  let promptTokens = 0, cachedTokens = 0, completionTokens = 0, hasUsage = false;
  let requestCount = 0, modelTimeMs = 0, toolTimeMs = 0, ttftSumMs = 0, ttftCount = 0, interrupted = false, hasStats = false;
  for (const m of withStats) {
    if (m.usage) {
      hasUsage = true;
      promptTokens += m.usage.promptTokens;
      cachedTokens += m.usage.cachedTokens;
      completionTokens += m.usage.completionTokens;
    }
    if (m.stats) {
      hasStats = true;
      requestCount += m.stats.requestCount;
      modelTimeMs += m.stats.modelTimeMs;
      toolTimeMs += m.stats.toolTimeMs;
      ttftSumMs += m.stats.ttftSumMs;
      ttftCount += m.stats.ttftCount;
      if (m.stats.interrupted) interrupted = true;
    }
  }
  return {
    usage: hasUsage ? { promptTokens, cachedTokens, completionTokens } : null,
    stats: hasStats ? { requestCount, modelTimeMs, toolTimeMs, ttftSumMs, ttftCount, interrupted } : null,
  };
}

function sameArray<T>(a: readonly T[], b: readonly T[]): boolean {
  if (a === b) return true;
  if (a.length !== b.length) return false;
  for (let i = 0; i < a.length; i++) if (a[i] !== b[i]) return false;
  return true;
}

function sameTurnStats(a: DesktopTurnPresentationRow["turnStats"], b: DesktopTurnPresentationRow["turnStats"]): boolean {
  if (a === b) return true;
  if (!a || !b || Boolean(a.usage) !== Boolean(b.usage) || Boolean(a.stats) !== Boolean(b.stats)) return false;
  if (a.usage && b.usage && (a.usage.promptTokens !== b.usage.promptTokens || a.usage.cachedTokens !== b.usage.cachedTokens || a.usage.completionTokens !== b.usage.completionTokens)) return false;
  if (a.stats && b.stats && (a.stats.requestCount !== b.stats.requestCount || a.stats.modelTimeMs !== b.stats.modelTimeMs || a.stats.toolTimeMs !== b.stats.toolTimeMs || a.stats.ttftSumMs !== b.stats.ttftSumMs || a.stats.ttftCount !== b.stats.ttftCount || a.stats.interrupted !== b.stats.interrupted)) return false;
  return true;
}

function sameTimeline(a: AssistantProcessTimeline, b: AssistantProcessTimeline): boolean {
  if (a === b || (!a.hasProcess && !b.hasProcess)) return true;
  if (
    a.hasProcess !== b.hasProcess || a.hasRunningStep !== b.hasRunningStep || a.hasFailedStep !== b.hasFailedStep ||
    a.thinkingCount !== b.thinkingCount || a.toolCount !== b.toolCount || a.hookCount !== b.hookCount ||
    a.eventCount !== b.eventCount || a.thinkingSeconds !== b.thinkingSeconds ||
    a.entries.length !== b.entries.length || a.activity.kind !== b.activity.kind
  ) return false;
  if (a.activity.kind === "tooling" && b.activity.kind === "tooling" && (a.activity.name !== b.activity.name || a.activity.status !== b.activity.status || a.activity.argsBytes !== b.activity.argsBytes)) return false;
  if (a.activity.kind === "hooking" && b.activity.kind === "hooking" && a.activity.title !== b.activity.title) return false;
  for (let i = 0; i < a.entries.length; i++) {
    const ae = a.entries[i], be = b.entries[i];
    if (ae.kind !== be.kind || ae.key !== be.key) return false;
    if (ae.kind === "step" && be.kind === "step" && (ae.part !== be.part || !sameArray(ae.pairedImages, be.pairedImages))) return false;
    if (ae.kind === "prose_marker" && be.kind === "prose_marker" && (ae.preview !== be.preview || ae.proseAnchorKey !== be.proseAnchorKey)) return false;
    if (ae.kind === "event_marker" && be.kind === "event_marker" && (ae.body !== be.body || ae.preview !== be.preview || ae.source !== be.source || ae.receiptPlacement !== be.receiptPlacement)) return false;
  }
  return true;
}

function stabilizeRow(prev: DesktopTurnPresentationRow | undefined, next: DesktopTurnPresentationRow): DesktopTurnPresentationRow {
  if (!prev) return next;
  const samePositions = sameArray(prev.batchPositions, next.batchPositions);
  const sameIds = sameArray(prev.turnMessageIds, next.turnMessageIds);
  const sameDeliverables = sameArray(prev.turnDeliverables, next.turnDeliverables);
  const sameTl = sameTimeline(prev.turnTimeline, next.turnTimeline);
  const sameStats = sameTurnStats(prev.turnStats, next.turnStats);
  if (
    samePositions && sameIds && sameDeliverables && sameTl && sameStats &&
    prev.contentBatches === next.contentBatches && prev.isEventTrigger === next.isEventTrigger &&
    prev.suppressStandaloneEventCard === next.suppressStandaloneEventCard &&
    prev.showAssistantHeader === next.showAssistantHeader && prev.isTurnContinuation === next.isTurnContinuation &&
    prev.renderRow === next.renderRow && prev.hasVisibleBody === next.hasVisibleBody &&
    prev.isSummaryMessage === next.isSummaryMessage && prev.turnHeadMessageId === next.turnHeadMessageId &&
    prev.turnEndMessageId === next.turnEndMessageId && prev.turnEndIndex === next.turnEndIndex &&
    prev.turnActive === next.turnActive && prev.showBottomActions === next.showBottomActions &&
    prev.showDeliverables === next.showDeliverables && prev.turnCopyableText === next.turnCopyableText
  ) return prev;
  return {
    ...next,
    batchPositions: samePositions ? prev.batchPositions : next.batchPositions,
    turnMessageIds: sameIds ? prev.turnMessageIds : next.turnMessageIds,
    turnDeliverables: sameDeliverables ? prev.turnDeliverables : next.turnDeliverables,
    turnTimeline: sameTl ? prev.turnTimeline : next.turnTimeline,
    turnStats: sameStats ? prev.turnStats : next.turnStats,
  };
}

/** 纯 O(N) 计算桌面端回合呈现计划与过程汇总（可传入缓存 parser 避免重复读取历史 .parts）。 */
export function computeDesktopTurnPresentations(
  items: ReadonlyArray<{ message: ChatMessage; streaming: boolean }>,
  assistantHeaderMode: AssistantHeaderMode,
  selectedModelId: string | undefined,
  sessionBusy: boolean,
  parseItem: ItemParser = defaultParseItem,
): DesktopTurnPresentationResult {
  if (items.length === 0) return { rows: [], processTurns: [] };
  const rows: DesktopTurnPresentationRow[] = items.map((it, idx) => makeDefaultRow(idx, it.message.id));
  const processTurns: ProcessTurnSummary[] = [];
  let openTurn: { identity: string; entries: OpenTurnEntry[] } | null = null;

  const flushOpenTurn = () => {
    if (!openTurn) return;
    const turn = openTurn;
    openTurn = null;
    const assistantEntries: Array<Extract<OpenTurnEntry, { kind: "assistant" }>> = [];
    const turnMessageIds: string[] = [];
    const allDeliverables: DeliverablePart[] = [];
    const copyChunks: string[] = [];
    let lastEntry = turn.entries[0], totalBatches = 0, tailEntry: Extract<OpenTurnEntry, { kind: "assistant" }> | null = null;
    for (const entry of turn.entries) {
      turnMessageIds.push(entry.message.id);
      if (entry.index >= lastEntry.index) lastEntry = entry;
      if (entry.kind !== "assistant") continue;
      assistantEntries.push(entry);
      totalBatches += entry.parsed.batches.length;
      for (const del of entry.parsed.deliverables) allDeliverables.push(del);
      if (entry.parsed.batches.length > 0) {
        tailEntry = entry;
        for (const batch of entry.parsed.batches) {
          if (batch.copyableText.trim().length > 0) copyChunks.push(batch.copyableText);
        }
      }
    }
    if (assistantEntries.length === 0) {
      for (const ev of turn.entries) {
        if (ev.kind === "intra_turn_event") {
          rows[ev.index] = { ...makeDefaultRow(ev.index, ev.message.id), isEventTrigger: true, renderRow: true, hasVisibleBody: true };
        }
      }
      return;
    }

    const headEntry = assistantEntries[0];
    const resolvedTail = tailEntry ?? headEntry;
    const turnEndIndex = lastEntry.index;
    const turnEndMessageId = lastEntry.message.id;
    const turnActive =
      sessionBusy && (assistantEntries.some((e) => e.streaming) || hasOnlyTrailingEmptyAssistants(items, turnEndIndex, parseItem));
    const sources: TurnTimelineSource[] = turn.entries.map((entry) =>
      entry.kind === "assistant"
        ? { kind: "assistant", messageId: entry.message.id, parts: entry.parsed.parts }
        : { kind: "intra_turn_event", message: entry.parsed.eventSnapshot ?? entry.message },
    );
    const turnTimeline = extractTurnProcessTimeline(sources, turnActive);
    if (turnTimeline.hasProcess) {
      processTurns.push({ turnHeadMessageId: headEntry.message.id, timeline: turnTimeline, isLiveStreaming: turnActive });
    }

    let globalBatchIdx = 0;
    for (const entry of assistantEntries) {
      if (entry.parsed.batches.length === 0) {
        entry.batchPositions = EMPTY_POSITIONS;
        continue;
      }
      entry.batchPositions = entry.parsed.batches.map(() => groupPositionOf(globalBatchIdx++, totalBatches));
    }
    const sharedDeliverables = allDeliverables.length > 0 ? allDeliverables : EMPTY_DELIVERABLES;
    const turnCopyableText = copyChunks.length > 0 ? copyChunks.join("\n\n") : null;
    const turnStats = aggregateTurnStats(assistantEntries.map((e) => e.message));

    for (const ev of turn.entries) {
      if (ev.kind !== "intra_turn_event") continue;
      rows[ev.index] = {
        ...makeDefaultRow(ev.index, ev.message.id),
        isEventTrigger: true, suppressStandaloneEventCard: true, renderRow: false,
        turnHeadMessageId: headEntry.message.id, turnEndMessageId, turnEndIndex, turnMessageIds, turnActive,
      };
    }
    for (const entry of assistantEntries) {
      const isHead = entry.index === headEntry.index;
      const hasBody = entry.parsed.batches.length > 0;
      const isActionTail = entry.index === resolvedTail.index;
      rows[entry.index] = {
        isEventTrigger: false, suppressStandaloneEventCard: false,
        showAssistantHeader: assistantHeaderMode !== "hidden" && isHead, isTurnContinuation: !isHead,
        renderRow: hasBody || isHead, hasVisibleBody: hasBody, isSummaryMessage: false,
        turnHeadMessageId: headEntry.message.id, turnEndMessageId, turnEndIndex, turnMessageIds, turnActive,
        turnTimeline: isHead ? turnTimeline : EMPTY_PROCESS_TIMELINE,
        contentBatches: hasBody ? entry.parsed.batches : EMPTY_BATCHES,
        batchPositions: hasBody ? entry.batchPositions : EMPTY_POSITIONS,
        showBottomActions: isActionTail, showDeliverables: isActionTail && sharedDeliverables.length > 0,
        turnCopyableText: isActionTail ? turnCopyableText : null,
        turnDeliverables: isActionTail ? sharedDeliverables : EMPTY_DELIVERABLES,
        turnStats: isActionTail ? turnStats : null,
      };
    }
  };

  for (let i = 0; i < items.length; i++) {
    const item = items[i], { message, streaming } = item, parsed = parseItem(item);
    if (parsed.isSummary) {
      flushOpenTurn();
      const batches = parsed.batches;
      const copyChunks = batches.map((b) => b.copyableText).filter((t) => t.trim().length > 0);
      rows[i] = {
        ...makeDefaultRow(i, message.id),
        isSummaryMessage: true,
        renderRow: true,
        hasVisibleBody: batches.length > 0,
        showBottomActions: true,
        contentBatches: batches,
        batchPositions: batches.length > 0 ? batches.map((_, idx) => groupPositionOf(idx, batches.length)) : EMPTY_POSITIONS,
        turnCopyableText: copyChunks.length > 0 ? copyChunks.join("\n\n") : null,
        turnDeliverables: parsed.deliverables,
        showDeliverables: parsed.deliverables.length > 0,
      };
      continue;
    }
    if (message.role === "User") {
      if (!parsed.isEventTrigger) {
        flushOpenTurn();
        rows[i] = { ...makeDefaultRow(i, message.id), renderRow: true, hasVisibleBody: true, showBottomActions: true };
      } else if (parsed.isIntraTurnEvent && openTurn !== null) {
        openTurn.entries.push({ kind: "intra_turn_event", index: i, message, parsed });
      } else {
        flushOpenTurn();
        rows[i] = { ...makeDefaultRow(i, message.id), isEventTrigger: true, renderRow: true, hasVisibleBody: true };
      }
      continue;
    }
    if (parsed.parts.length === 0 || (!parsed.hasBody && !parsed.hasProcess && parsed.deliverables.length === 0)) {
      rows[i] =
        streaming && openTurn === null
          ? {
              ...makeDefaultRow(i, message.id),
              showAssistantHeader: assistantHeaderMode !== "hidden",
              renderRow: true,
              turnActive: true,
              showBottomActions: true,
            }
          : makeDefaultRow(i, message.id);
      continue;
    }
    const identity = assistantHeaderMode === "model" ? effectiveModelIdentity(message, selectedModelId) : "assistant";
    if (openTurn !== null && openTurn.identity !== identity) flushOpenTurn();
    if (openTurn === null) openTurn = { identity, entries: [] };
    openTurn.entries.push({ kind: "assistant", index: i, message, streaming, parsed, batchPositions: EMPTY_POSITIONS });
  }

  flushOpenTurn();
  return { rows, processTurns };
}

/**
 * 60Hz 流式前缀 + 单消息 WeakMap 解析缓存与行引用稳定化：
 * 落库消息（!streaming）仅读取并解析一次 `.parts`；跨帧未变化的同行复用原对象引用，保活 React.memo(MessageBubble)。
 */
export class DesktopTurnPresentationCache {
  private readonly parsedByMsg = new WeakMap<ChatMessage, CachedParsedMessage>();
  private cachedPrefixMessages: ChatMessage[] = [];
  private cachedConfigKey = "";
  private cachedPrefixResult: DesktopTurnPresentationResult = { rows: [], processTurns: [] };
  private prevRowsById = new Map<string, DesktopTurnPresentationRow>();

  private readonly parseItem: ItemParser = (item) => {
    if (item.streaming) return parseMessageParts(item.message);
    const cached = this.parsedByMsg.get(item.message);
    if (cached) return cached;
    const parsed = parseMessageParts(item.message);
    this.parsedByMsg.set(item.message, parsed);
    return parsed;
  };

  private stabilizeResult(
    items: ReadonlyArray<{ message: ChatMessage; streaming: boolean }>,
    result: DesktopTurnPresentationResult,
  ): DesktopTurnPresentationResult {
    const nextMap = new Map<string, DesktopTurnPresentationRow>();
    const rows = result.rows.map((row, idx) => {
      const id = items[idx].message.id;
      const stabilized = stabilizeRow(this.prevRowsById.get(id), row);
      nextMap.set(id, stabilized);
      return stabilized;
    });
    this.prevRowsById = nextMap;
    return { rows, processTurns: result.processTurns };
  }

  resolve(
    items: ReadonlyArray<{ message: ChatMessage; streaming: boolean }>,
    assistantHeaderMode: AssistantHeaderMode,
    selectedModelId: string | undefined,
    sessionBusy: boolean,
  ): DesktopTurnPresentationResult {
    if (items.length === 0) {
      this.cachedPrefixMessages = [];
      this.cachedPrefixResult = { rows: [], processTurns: [] };
      this.cachedConfigKey = "";
      this.prevRowsById = new Map();
      return { rows: [], processTurns: [] };
    }
    const configKey = `${assistantHeaderMode}\0${selectedModelId ?? ""}`;
    const configMatches = this.cachedConfigKey === configKey;
    let lastHard = -1;
    for (let i = items.length - 1; i >= 0; i--) {
      if (this.parseItem(items[i]).isHard) {
        lastHard = i;
        break;
      }
    }
    const tailStart = lastHard + 1;
    if (tailStart <= 0) {
      return this.stabilizeResult(items, computeDesktopTurnPresentations(items, assistantHeaderMode, selectedModelId, sessionBusy, this.parseItem));
    }
    let prefixHit = configMatches && this.cachedPrefixMessages.length === tailStart;
    if (prefixHit) {
      for (let i = 0; i < tailStart; i++) {
        if (items[i].message !== this.cachedPrefixMessages[i]) {
          prefixHit = false;
          break;
        }
      }
    }
    if (!prefixHit) {
      const prefixItems = items.slice(0, tailStart);
      this.cachedPrefixResult = computeDesktopTurnPresentations(prefixItems, assistantHeaderMode, selectedModelId, false, this.parseItem);
      this.cachedPrefixMessages = prefixItems.map((it) => it.message);
      this.cachedConfigKey = configKey;
    }
    if (tailStart >= items.length) return this.stabilizeResult(items, this.cachedPrefixResult);
    const tailRaw = computeDesktopTurnPresentations(items.slice(tailStart), assistantHeaderMode, selectedModelId, sessionBusy, this.parseItem);
    const rows = this.cachedPrefixResult.rows.slice();
    for (const row of tailRaw.rows) rows.push(row.turnEndIndex >= 0 ? { ...row, turnEndIndex: row.turnEndIndex + tailStart } : row);
    const processTurns = tailRaw.processTurns.length > 0 ? [...this.cachedPrefixResult.processTurns, ...tailRaw.processTurns] : this.cachedPrefixResult.processTurns;
    return this.stabilizeResult(items, { rows, processTurns });
  }
}
