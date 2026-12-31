import {
  useCallback,
  useEffect,
  useRef,
  useState,
  type PointerEvent as ReactPointerEvent,
} from "react";
import { createPortal } from "react-dom";
import {
  AppIcons,
  Button,
  IconButton,
  pushEscapeHandler,
  ResizeHandle,
  Surface,
  Z_CLASS,
} from "@/designsystem";
import { INSPECTOR_MIN_W, useLayoutStore } from "@/store/layoutStore";
import type { ProcessTurnSummary } from "../timeline/turnGrouping";
import { TurnProcessContent } from "./TurnProcessContent";

export type InspectorTier = "docked" | "floating" | "sheet";

export interface TurnProcessHostProps {
  open: boolean;
  visible: boolean;
  tier: InspectorTier;
  viewportWidth: number;
  turn: ProcessTurnSummary | null;
  turnIndex: number;
  turnCount: number;
  followLive: boolean;
  onToggleFollowLive: () => void;
  onSelectRelativeTurn: (delta: -1 | 1) => void;
  onJumpToProse?: (proseAnchorKey: string) => void;
  onClose: () => void;
}

const DOCKED_FRAME_PAD_PX = 14;
const DOCKED_MAX_WIDTH_RATIO = 0.34;
const SHEET_DISMISS_DY = 96;
const SHEET_DISMISS_MIN_DY = 16;
const SHEET_DISMISS_VELOCITY = 0.11;
const SHEET_SNAP_DY = 48;
const SHEET_CLICK_SUPPRESS_DY = 12;
const SHEET_DRAG_FEEDBACK_THRESHOLD = 4;

interface SheetSwipeState {
  pointerId: number | undefined;
  startY: number;
  startTime: number;
}

/**
 * 执行过程三态响应式宿主：
 * - `docked`（>= 1120px）：右侧对称停靠面板，带左边缘拖拽调宽且不占 escapeStack；
 * - `floating`（768px–1119px）：右侧滑出浮动抽屉 + 轻遮罩，入 escapeStack，零挤压聊天列；
 * - `sheet`（< 768px）：Portal 移动端底板（62dvh <-> 92dvh），支持拖拽手势与安全区留白，入 escapeStack。
 */
export function TurnProcessHost({
  open,
  visible,
  tier,
  viewportWidth,
  turn,
  turnIndex,
  turnCount,
  followLive,
  onToggleFollowLive,
  onSelectRelativeTurn,
  onJumpToProse,
  onClose,
}: TurnProcessHostProps) {
  const inspectorWidth = useLayoutStore((s) => s.inspectorWidth);
  const setInspectorWidth = useLayoutStore((s) => s.setInspectorWidth);
  const resetInspectorWidth = useLayoutStore((s) => s.resetInspectorWidth);

  const [resizing, setResizing] = useState(false);
  const [sheetExpanded, setSheetExpanded] = useState(false);
  const [sheetDragging, setSheetDragging] = useState(false);
  const [sheetDragOffset, setSheetDragOffset] = useState(0);

  const onCloseRef = useRef(onClose);
  onCloseRef.current = onClose;

  const sheetExpandedRef = useRef(sheetExpanded);
  sheetExpandedRef.current = sheetExpanded;

  const sheetSwipeRef = useRef<SheetSwipeState | null>(null);
  const suppressNextHandleClickRef = useRef(false);
  const cleanupSwipeListenersRef = useRef<(() => void) | null>(null);
  const mountedRef = useRef(true);

  const isOverlayActive =
    open && visible && turn !== null && (tier === "floating" || tier === "sheet");

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
      cleanupSwipeListenersRef.current?.();
    };
  }, []);

  useEffect(() => {
    if (!isOverlayActive) return;
    return pushEscapeHandler(() => onCloseRef.current());
  }, [isOverlayActive]);

  useEffect(() => {
    if (!open || !visible || turn === null || tier !== "sheet") {
      cleanupSwipeListenersRef.current?.();
      sheetSwipeRef.current = null;
      suppressNextHandleClickRef.current = false;
      setSheetExpanded(false);
      setSheetDragging(false);
      setSheetDragOffset(0);
    }
  }, [open, visible, turn, tier]);

  useEffect(() => {
    if (tier !== "docked" || !open || turn === null) {
      setResizing(false);
    }
  }, [tier, open, turn]);

  const handleSheetPointerDown = useCallback((e: ReactPointerEvent<HTMLDivElement>) => {
    if (e.pointerType === "mouse" && e.button !== 0) return;
    cleanupSwipeListenersRef.current?.();
    suppressNextHandleClickRef.current = false;

    const target = e.currentTarget;
    if (typeof target.setPointerCapture === "function") {
      try {
        target.setPointerCapture(e.pointerId);
      } catch (err) {
        // 合成指针事件（如测试环境）可能无活跃 pointer，忽略捕获异常并依赖 window 监听收尾
        void err;
      }
    }

    const state: SheetSwipeState = {
      pointerId: e.pointerId,
      startY: e.clientY,
      startTime: performance.now(),
    };
    sheetSwipeRef.current = state;

    let cleaned = false;
    function matchesPointer(ev: PointerEvent): boolean {
      return (
        state.pointerId === undefined ||
        ev.pointerId === undefined ||
        ev.pointerId === state.pointerId
      );
    }

    function cleanup() {
      if (cleaned) return;
      cleaned = true;
      cleanupSwipeListenersRef.current = null;
      sheetSwipeRef.current = null;
      if (mountedRef.current) {
        setSheetDragging(false);
        setSheetDragOffset(0);
      }
      window.removeEventListener("pointermove", onMove);
      window.removeEventListener("pointerup", onUp);
      window.removeEventListener("pointercancel", onCancel);
    }

    function onMove(ev: PointerEvent) {
      if (!matchesPointer(ev) || sheetSwipeRef.current !== state) return;
      const dy = ev.clientY - state.startY;
      if (dy > SHEET_DRAG_FEEDBACK_THRESHOLD && mountedRef.current) {
        setSheetDragging(true);
        setSheetDragOffset(dy);
      } else if (dy <= 0 && mountedRef.current) {
        setSheetDragOffset(0);
      }
    }

    function onUp(ev: PointerEvent) {
      if (!matchesPointer(ev) || sheetSwipeRef.current !== state) return;
      const dy = ev.clientY - state.startY;
      const elapsed = performance.now() - state.startTime;
      const velocity = dy / Math.max(1, elapsed);
      cleanup();

      if (Math.abs(dy) >= SHEET_CLICK_SUPPRESS_DY) {
        suppressNextHandleClickRef.current = true;
      }

      if (
        dy >= SHEET_DISMISS_DY ||
        (dy >= SHEET_DISMISS_MIN_DY && velocity > SHEET_DISMISS_VELOCITY)
      ) {
        onCloseRef.current();
      } else if (!sheetExpandedRef.current && dy <= -SHEET_SNAP_DY) {
        setSheetExpanded(true);
      } else if (sheetExpandedRef.current && dy >= SHEET_SNAP_DY) {
        setSheetExpanded(false);
      }
    }

    function onCancel(ev: PointerEvent) {
      if (!matchesPointer(ev) || sheetSwipeRef.current !== state) return;
      cleanup();
    }

    cleanupSwipeListenersRef.current = cleanup;
    window.addEventListener("pointermove", onMove);
    window.addEventListener("pointerup", onUp);
    window.addEventListener("pointercancel", onCancel);
  }, []);

  const handleHandleClick = useCallback(() => {
    if (suppressNextHandleClickRef.current) {
      suppressNextHandleClickRef.current = false;
      return;
    }
    setSheetExpanded((v) => !v);
  }, []);

  if (tier === "docked") {
    const dockedOpen = open && turn !== null;
    const maxDockedWidth = Math.max(
      INSPECTOR_MIN_W,
      Math.round(viewportWidth * DOCKED_MAX_WIDTH_RATIO),
    );
    const effectiveWidth = Math.min(inspectorWidth, maxDockedWidth);

    return (
      <div
        data-testid={dockedOpen ? "turn-process-docked" : undefined}
        aria-hidden={!dockedOpen}
        style={{
          width: dockedOpen ? `${effectiveWidth + DOCKED_FRAME_PAD_PX}px` : "0px",
          opacity: dockedOpen ? 1 : 0,
          transform: dockedOpen ? "translateX(0)" : "translateX(14px)",
        }}
        className={`h-full shrink-0 overflow-hidden ${
          resizing
            ? ""
            : "transition-[width,opacity,transform] duration-mio-normal ease-mio-out motion-reduce:transition-none"
        } ${dockedOpen ? "pointer-events-auto" : "pointer-events-none"}`}
      >
        <div className="h-full w-full pb-2.5 pl-1 pr-2.5 pt-[calc(var(--mio-top-bar-inset)+var(--mio-space-md))]">
          {dockedOpen && turn !== null && (
            <div className="relative h-full w-full">
              <ResizeHandle
                side="left"
                label="拖拽调整执行过程面板宽度（双击复位）"
                onResize={(dx) => {
                  const current = Math.min(useLayoutStore.getState().inspectorWidth, maxDockedWidth);
                  setInspectorWidth(Math.min(maxDockedWidth, current - dx));
                }}
                onReset={resetInspectorWidth}
                onDraggingChange={setResizing}
              />
              <Surface
                as="aside"
                slot="controlRaised"
                radius="lg"
                aria-label="执行过程"
                className="flex h-full w-full min-w-0 flex-col overflow-hidden"
              >
                <TurnProcessContent
                  turn={turn}
                  turnIndex={turnIndex}
                  turnCount={turnCount}
                  isMobile={false}
                  followLive={followLive}
                  onToggleFollowLive={onToggleFollowLive}
                  onSelectRelativeTurn={onSelectRelativeTurn}
                  onJumpToProse={onJumpToProse}
                  onClose={onClose}
                />
              </Surface>
            </div>
          )}
        </div>
      </div>
    );
  }

  if (!open || !visible || turn === null) {
    return null;
  }

  if (tier === "floating") {
    return (
      <div className={`absolute inset-0 ${Z_CLASS.drawer}`}>
        <div
          data-testid="turn-process-scrim"
          aria-hidden="true"
          onClick={onClose}
          className="absolute inset-0 bg-[var(--mio-scrim)]"
        />
        <Surface
          as="aside"
          slot="foldedBoxDialog"
          radius="lg"
          aria-label="执行过程"
          data-testid="turn-process-floating"
          className="mio-process-drawer mio-drawer-in absolute bottom-2.5 right-2.5 top-[calc(var(--mio-top-bar-inset)+var(--mio-space-md))] flex flex-col overflow-hidden"
        >
          <TurnProcessContent
            turn={turn}
            turnIndex={turnIndex}
            turnCount={turnCount}
            isMobile={false}
            followLive={followLive}
            onToggleFollowLive={onToggleFollowLive}
            onSelectRelativeTurn={onSelectRelativeTurn}
            onJumpToProse={onJumpToProse}
            onClose={onClose}
          />
        </Surface>
      </div>
    );
  }

  if (typeof document === "undefined") {
    return null;
  }

  return createPortal(
    <div className={`fixed inset-0 ${Z_CLASS.modal} flex flex-col justify-end`}>
      <div
        data-testid="turn-process-scrim"
        aria-hidden="true"
        onClick={onClose}
        className="mio-modal-backdrop absolute inset-0"
      />
      <Surface
        role="dialog"
        aria-modal="true"
        aria-label="执行过程"
        slot="foldedBoxDialog"
        opaque
        data-testid="turn-process-sheet"
        data-sheet-snap={sheetExpanded ? "full" : "half"}
        data-dragging={sheetDragging ? "true" : undefined}
        style={{
          paddingBottom: "var(--mio-safe-bottom)",
          transform: sheetDragOffset > 0 ? `translateY(${sheetDragOffset}px)` : undefined,
        }}
        className="mio-process-sheet relative flex w-full flex-col overflow-hidden"
      >
        <div
          data-testid="turn-process-sheet-handle-zone"
          className="flex shrink-0 touch-none select-none flex-col items-center pb-1 pt-2"
          onPointerDown={handleSheetPointerDown}
        >
          <Button
            variant="ghost"
            pill
            aria-label={sheetExpanded ? "收起至半屏" : "展开至全屏"}
            aria-expanded={sheetExpanded}
            onClick={handleHandleClick}
            className="h-5 w-16 border-0 px-0 py-0 outline-none focus-visible:ring-2 focus-visible:ring-[var(--mio-accent)]/60"
          >
            <span
              aria-hidden="true"
              className="h-1 w-9 rounded-mio-pill bg-[var(--mio-outline)]/60"
            />
          </Button>
        </div>

        <div className="min-h-0 flex-1 overflow-hidden">
          <TurnProcessContent
            turn={turn}
            turnIndex={turnIndex}
            turnCount={turnCount}
            isMobile={true}
            followLive={followLive}
            onToggleFollowLive={onToggleFollowLive}
            onSelectRelativeTurn={onSelectRelativeTurn}
            onJumpToProse={undefined}
            onClose={onClose}
            headerExtra={
              <IconButton
                label={sheetExpanded ? "半屏显示" : "全屏显示"}
                size="sm"
                onClick={() => setSheetExpanded((v) => !v)}
              >
                <AppIcons.ChevronsUpDown className="h-3.5 w-3.5" />
              </IconButton>
            }
          />
        </div>
      </Surface>
    </div>,
    document.body,
  );
}
