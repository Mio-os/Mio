import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { hasActiveEscapeLayer } from "@/designsystem";
import { useChatStore } from "@/store/chatStore";
import type { ProcessTurnSummary } from "../timeline/turnGrouping";

function hasForeignModalOpen(): boolean {
  if (typeof document === "undefined") return false;
  const dialogs = document.querySelectorAll('[role="dialog"][aria-modal="true"]');
  for (const el of dialogs) {
    if (el.getAttribute("data-testid") !== "turn-process-sheet") return true;
  }
  return false;
}

export interface UseChatProcessInspectorParams {
  activeNodeId: string;
  activeSessionId: string | null;
  visible: boolean;
  chatViewActive: boolean;
}

export interface ChatProcessInspectorState {
  inspectorOpen: boolean;
  inspectedTurnHeadId: string | null;
  activeTurn: ProcessTurnSummary | null;
  activeTurnIndex: number;
  turnCount: number;
  followLive: boolean;
  handleProcessTurnsChange: (turns: ProcessTurnSummary[]) => void;
  handleOpenProcess: (turnHeadMessageId: string) => void;
  handleToggleFollowLive: () => void;
  handleSelectRelativeTurn: (delta: -1 | 1) => void;
  handleClose: () => void;
}

/**
 * 1:1 对齐 Android `resolveSheetMessageAfterSessionChange`：
 * 同一会话或新对话惰性落库（null -> realSessionId）时保留检视回合，其余跨会话切换一律清空。
 */
export function resolveInspectedTurnAfterSessionChange(
  currentTurnId: string | null,
  previousSessionId: string | null,
  nextSessionId: string | null,
): string | null {
  if (previousSessionId === nextSessionId || previousSessionId === null) {
    return currentTurnId;
  }
  return null;
}

/**
 * 聊天执行过程面板生命周期控制器：
 * - 节点/会话隔离与新对话惰性落库对账；
 * - 实时流式跟随（followLive）与手动翻看旧回合自动暂停；
 * - `Ctrl/Cmd + .` 快捷开关（绝不拦截 `Ctrl+Shift+I`）；
 * - 删除最后一条含过程回合时自动收起。
 */
export function useChatProcessInspector({
  activeNodeId,
  activeSessionId,
  visible,
  chatViewActive,
}: UseChatProcessInspectorParams): ChatProcessInspectorState {
  const inspectorOpen = useChatStore((s) => s.inspectorOpen);
  const setInspectorOpen = useChatStore((s) => s.setInspectorOpen);

  const [inspectedTurnHeadId, setInspectedTurnHeadId] = useState<string | null>(null);
  const [processTurns, setProcessTurns] = useState<ProcessTurnSummary[]>([]);
  const [followLive, setFollowLive] = useState(true);

  const prevNodeIdRef = useRef(activeNodeId);
  const prevSessionIdRef = useRef(activeSessionId);
  const lastEmittedNodeIdRef = useRef<string | null>(null);
  const lastTailTurnIdRef = useRef<string | null>(null);
  const lastTailLiveRef = useRef(false);

  const inspectorOpenRef = useRef(inspectorOpen);
  inspectorOpenRef.current = inspectorOpen;
  const inspectedTurnHeadIdRef = useRef(inspectedTurnHeadId);
  inspectedTurnHeadIdRef.current = inspectedTurnHeadId;
  const processTurnsRef = useRef(processTurns);
  processTurnsRef.current = processTurns;
  const followLiveRef = useRef(followLive);
  followLiveRef.current = followLive;

  useEffect(() => {
    if (prevNodeIdRef.current !== activeNodeId) {
      const hasCurrentNodeEmission = lastEmittedNodeIdRef.current === activeNodeId;
      prevNodeIdRef.current = activeNodeId;
      prevSessionIdRef.current = activeSessionId;
      inspectorOpenRef.current = false;
      inspectedTurnHeadIdRef.current = null;
      followLiveRef.current = true;
      setInspectorOpen(false);
      setInspectedTurnHeadId(null);
      setFollowLive(true);
      if (!hasCurrentNodeEmission) {
        lastTailTurnIdRef.current = null;
        lastTailLiveRef.current = false;
        processTurnsRef.current = [];
        setProcessTurns([]);
      }
      return;
    }

    if (prevSessionIdRef.current !== activeSessionId) {
      const nextTurnId = resolveInspectedTurnAfterSessionChange(
        inspectedTurnHeadIdRef.current,
        prevSessionIdRef.current,
        activeSessionId,
      );
      prevSessionIdRef.current = activeSessionId;
      if (nextTurnId === null) {
        lastTailTurnIdRef.current = null;
        lastTailLiveRef.current = false;
        inspectorOpenRef.current = false;
        inspectedTurnHeadIdRef.current = null;
        followLiveRef.current = true;
        setInspectorOpen(false);
        setInspectedTurnHeadId(null);
        setFollowLive(true);
      }
    }
  }, [activeNodeId, activeSessionId, setInspectorOpen]);

  const handleProcessTurnsChange = useCallback(
    (turns: ProcessTurnSummary[]) => {
      // 绑定 activeNodeId 使切节点时 MessageTimeline 必会重新发射新节点回合列表（即使 messages 未变）
      lastEmittedNodeIdRef.current = activeNodeId;
      processTurnsRef.current = turns;
      setProcessTurns(turns);

      const tail = turns.length > 0 ? turns[turns.length - 1] : null;
      const prevTailId = lastTailTurnIdRef.current;
      const prevTailLive = lastTailLiveRef.current;
      lastTailTurnIdRef.current = tail?.turnHeadMessageId ?? null;
      lastTailLiveRef.current = Boolean(tail?.isLiveStreaming);

      if (prevNodeIdRef.current !== activeNodeId) return;
      if (!inspectorOpenRef.current) return;

      if (turns.length === 0) {
        inspectedTurnHeadIdRef.current = null;
        inspectorOpenRef.current = false;
        setInspectedTurnHeadId(null);
        setInspectorOpen(false);
        return;
      }

      if (!tail) return;
      const currentId = inspectedTurnHeadIdRef.current;
      const currentMissing =
        currentId === null || !turns.some((t) => t.turnHeadMessageId === currentId);
      const newLiveTailArrived =
        tail.isLiveStreaming && (tail.turnHeadMessageId !== prevTailId || !prevTailLive);

      if ((followLiveRef.current && newLiveTailArrived) || currentMissing) {
        inspectedTurnHeadIdRef.current = tail.turnHeadMessageId;
        setInspectedTurnHeadId(tail.turnHeadMessageId);
      }
    },
    [activeNodeId, setInspectorOpen],
  );

  const handleOpenProcess = useCallback(
    (turnHeadMessageId: string) => {
      if (inspectorOpenRef.current && inspectedTurnHeadIdRef.current === turnHeadMessageId) {
        inspectorOpenRef.current = false;
        setInspectorOpen(false);
        return;
      }
      const turns = processTurnsRef.current;
      const idx = turns.findIndex((t) => t.turnHeadMessageId === turnHeadMessageId);
      inspectedTurnHeadIdRef.current = turnHeadMessageId;
      inspectorOpenRef.current = true;
      setInspectedTurnHeadId(turnHeadMessageId);
      setInspectorOpen(true);

      if (turns.length > 1 && idx >= 0 && idx < turns.length - 1) {
        followLiveRef.current = false;
        setFollowLive(false);
      } else if (idx >= 0 && idx === turns.length - 1) {
        followLiveRef.current = true;
        setFollowLive(true);
      }
    },
    [setInspectorOpen],
  );

  const handleToggleFollowLive = useCallback(() => {
    setFollowLive((prev) => {
      const next = !prev;
      followLiveRef.current = next;
      return next;
    });
  }, []);

  const handleSelectRelativeTurn = useCallback((delta: -1 | 1) => {
    const turns = processTurnsRef.current;
    if (turns.length === 0) return;
    const currentId = inspectedTurnHeadIdRef.current;
    let currentIdx = currentId
      ? turns.findIndex((t) => t.turnHeadMessageId === currentId)
      : turns.length - 1;
    if (currentIdx < 0) currentIdx = turns.length - 1;
    const nextIdx = Math.max(0, Math.min(turns.length - 1, currentIdx + delta));
    const nextTurn = turns[nextIdx];
    if (!nextTurn) return;
    inspectedTurnHeadIdRef.current = nextTurn.turnHeadMessageId;
    setInspectedTurnHeadId(nextTurn.turnHeadMessageId);
    if (nextIdx < turns.length - 1) {
      followLiveRef.current = false;
      setFollowLive(false);
    }
  }, []);

  const handleClose = useCallback(() => {
    inspectorOpenRef.current = false;
    setInspectorOpen(false);
  }, [setInspectorOpen]);

  useEffect(() => {
    if (!visible || !chatViewActive) return;
    function onKeyDown(e: KeyboardEvent) {
      if (e.defaultPrevented || e.isComposing) return;
      if (!(e.ctrlKey || e.metaKey) || e.altKey || e.shiftKey || e.key !== ".") return;
      if (inspectorOpenRef.current) {
        const hasSelfOverlay =
          typeof document !== "undefined" &&
          Boolean(
            document.querySelector(
              '[data-testid="turn-process-floating"], [data-testid="turn-process-sheet"]',
            ),
          );
        if (hasForeignModalOpen() || (!hasSelfOverlay && hasActiveEscapeLayer())) return;
        e.preventDefault();
        inspectorOpenRef.current = false;
        setInspectorOpen(false);
        return;
      }
      if (hasActiveEscapeLayer()) return;
      e.preventDefault();
      const turns = processTurnsRef.current;
      const tail = turns.length > 0 ? turns[turns.length - 1] : null;
      if (!tail) return;
      inspectedTurnHeadIdRef.current = tail.turnHeadMessageId;
      followLiveRef.current = true;
      inspectorOpenRef.current = true;
      setInspectedTurnHeadId(tail.turnHeadMessageId);
      setFollowLive(true);
      setInspectorOpen(true);
    }
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [visible, chatViewActive, setInspectorOpen]);

  const activeTurnIndex = useMemo(() => {
    if (processTurns.length === 0) return -1;
    if (inspectedTurnHeadId) {
      const idx = processTurns.findIndex((t) => t.turnHeadMessageId === inspectedTurnHeadId);
      if (idx >= 0) return idx;
    }
    return inspectorOpen && followLive ? processTurns.length - 1 : -1;
  }, [processTurns, inspectedTurnHeadId, inspectorOpen, followLive]);

  const activeTurn = activeTurnIndex >= 0 ? processTurns[activeTurnIndex] : null;

  return {
    inspectorOpen,
    inspectedTurnHeadId,
    activeTurn,
    activeTurnIndex,
    turnCount: processTurns.length,
    followLive,
    handleProcessTurnsChange,
    handleOpenProcess,
    handleToggleFollowLive,
    handleSelectRelativeTurn,
    handleClose,
  };
}
