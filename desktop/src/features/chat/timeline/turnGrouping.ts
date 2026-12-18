import type { ChatMessage } from "@/api/types";
import type { AssistantHeaderMode } from "@/store/preferencesStore";

export interface DesktopTurnRowMeta {
  /** 是否渲染事件触发卡（role === "User" 且 source !== "user"），绝不误画成用户气泡。 */
  isEventTrigger: boolean;
  /** 是否显示助手头部行（每回合仅首条可见助手气泡显示；Summary 恒为 false）。 */
  showAssistantHeader: boolean;
  /** 是否为同回合续答气泡（用于收紧与上一气泡间距）。 */
  isTurnContinuation: boolean;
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
  if (source === "subagent" || source === "job") {
    return message.receiptPlacement?.toUpperCase() === "SAME_RUN";
  }
  return false;
}

export function isDesktopSummaryMessage(message: ChatMessage): boolean {
  return message.parts.some((p) => p.type === "summary");
}

function effectiveModelIdentity(message: ChatMessage, selectedModelId?: string): string {
  const mid = message.modelId?.trim();
  if (mid) return mid;
  return selectedModelId?.trim() || "";
}

export interface DesktopTurnScanState {
  turnOpen: boolean;
  activeIdentity: string;
}

export interface DesktopTurnScanResult {
  meta: DesktopTurnRowMeta[];
  endState: DesktopTurnScanState;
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
  const showAssistantHeader = assistantHeaderMode !== "hidden" && !sameTurn;
  return {
    row: { isEventTrigger: false, showAssistantHeader, isTurnContinuation: sameTurn },
    nextState: { turnOpen: true, activeIdentity: identity },
  };
}

/**
 * 纯 O(N) 计算桌面端当前可见窗口（visibleItems）的 Turn 头部显隐与事件卡分类：
 * - 严格按当前可见切片重算：分页 loadOlderWindow 或删除回合头时顶行自动补头，零无头气泡；
 * - 真实用户发言与盘中 Steer 插话（source=user）、SCHEDULE/EXTERNAL/MEMORY/NEW_RUN、Summary、
 *   以及 model 头像模式下切换模型均开启新回合；
 * - GOAL 与 SAME_RUN 回执及连续同身份助手归属同回合（不重复画头像）。
 */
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
