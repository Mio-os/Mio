import { AppIcons, Button, IconButton, Surface } from "@/designsystem";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import type { FlowModuleId, FlowSignal } from "@/api/flowTypes";
import type { ChatSession } from "@/api/types";
import type {
  ContextBusChannel,
  ContextBusSlice,
  FlowEdgeRecord,
  FlowModuleSummary,
} from "@/store/flowTapStore";
import {
  buildPatchbayScene,
  toneCssVar,
  type PatchbayCard,
  type PatchbayFiber,
  type PatchbaySelection,
} from "./flowPatchbayLayout";
import { LiveFlowCard } from "./LiveFlowCard";
import "./liveFlow.css";

export { FLOW_MODULE_META } from "./flowMeta";

interface LiveFlowBoardProps {
  activeFlows: FlowSignal[];
  edgeHistory: Record<string, FlowEdgeRecord>;
  contextBreakdown: Partial<Record<ContextBusChannel, ContextBusSlice>>;
  modules: Record<FlowModuleId, FlowModuleSummary>;
  subagents: ChatSession[];
  flareTick: number;
  activeModelName: string | null;
  messageCount: number;
  selection: PatchbaySelection | null;
  onSelect: (sel: PatchbaySelection | null) => void;
  onOpenSubagent: (sessionId: string) => void;
}

const MIN_ZOOM = 0.36;
const MAX_ZOOM = 1.65;

function isFiberRelatedToSelection(fiber: PatchbayFiber, sel: PatchbaySelection | null): boolean {
  if (!sel) return true;
  if (sel.kind === "fiber") return fiber.edgeKey === sel.edgeKey;
  if (sel.focusPort) return fiber.fromPinId === sel.focusPort || fiber.toPinId === sel.focusPort;
  return fiber.fromCardId === sel.cardId || fiber.toCardId === sel.cardId;
}

function isCardRelatedToSelection(
  card: PatchbayCard,
  sel: PatchbaySelection | null,
  selectedFiber: PatchbayFiber | null,
): boolean {
  if (!sel) return true;
  if (sel.kind === "card") return card.id === sel.cardId;
  if (selectedFiber) return card.id === selectedFiber.fromCardId || card.id === selectedFiber.toCardId;
  return true;
}

/**
 * 神经总线可观测性交互画布（Patchbay Canvas）：
 * - 四列左到右三段式拓扑，HTML 卡片与 SVG 光纤共享 100% 同一坐标系，任意缩放严丝合缝；
 * - 100% 融入 Mio `SurfaceEngine` 毛玻璃与主题色板，支持滚轮缩放、拖拽平移与自动适配视野；
 * - 在飞光纤高亮流动 + 终态半透明历史光纤束持久留痕，点击任意卡片、针脚或光纤联动详情抽屉。
 */
export function LiveFlowBoard({
  activeFlows,
  edgeHistory,
  contextBreakdown,
  modules,
  subagents,
  flareTick,
  activeModelName,
  messageCount,
  selection,
  onSelect,
  onOpenSubagent,
}: LiveFlowBoardProps) {
  const viewportRef = useRef<HTMLDivElement | null>(null);
  const [viewportSize, setViewportSize] = useState({ width: 1100, height: 580 });
  const [zoom, setZoom] = useState(1);
  const [pan, setPan] = useState({ x: 0, y: 0 });
  const [manualCamera, setManualCamera] = useState(false);
  const [hoveredEdgeKey, setHoveredEdgeKey] = useState<string | null>(null);
  const [dragging, setDragging] = useState(false);
  const dragOriginRef = useRef<{
    pointerId: number;
    x: number;
    y: number;
    panX: number;
    panY: number;
  } | null>(null);

  const nowMs = useMemo(() => Date.now(), [activeFlows, edgeHistory, flareTick]);

  const scene = useMemo(
    () =>
      buildPatchbayScene({
        activeFlows,
        edgeHistory,
        contextBreakdown,
        modules,
        subagents,
        nowMs,
        activeModelName,
        messageCount,
      }),
    [activeFlows, edgeHistory, contextBreakdown, modules, subagents, nowMs, activeModelName, messageCount],
  );

  useEffect(() => {
    const el = viewportRef.current;
    if (!el) return;
    let rafId = 0;
    const update = () => {
      const rect = el.getBoundingClientRect();
      if (rect.width > 40 && rect.height > 40) {
        setViewportSize((prev) =>
          Math.abs(prev.width - rect.width) < 1 && Math.abs(prev.height - rect.height) < 1
            ? prev
            : { width: rect.width, height: rect.height },
        );
      }
    };
    update();
    const ro = new ResizeObserver(() => {
      if (rafId) return;
      rafId = window.requestAnimationFrame(() => {
        rafId = 0;
        update();
      });
    });
    ro.observe(el);
    return () => {
      if (rafId) window.cancelAnimationFrame(rafId);
      ro.disconnect();
    };
  }, []);

  const fitToViewport = useCallback(
    (resetManual = false) => {
      const bottomLegendReserve = 56;
      const availW = Math.max(320, viewportSize.width - 48);
      const availH = Math.max(220, viewportSize.height - bottomLegendReserve - 32);
      const fitScale = Math.min(1.06, Math.max(MIN_ZOOM, Math.min(availW / scene.width, availH / scene.height)));
      setZoom(fitScale);
      setPan({
        x: (viewportSize.width - scene.width * fitScale) / 2,
        y: Math.max(12, (viewportSize.height - bottomLegendReserve - scene.height * fitScale) / 2),
      });
      if (resetManual) setManualCamera(false);
    },
    [viewportSize.width, viewportSize.height, scene.width, scene.height],
  );

  useEffect(() => {
    if (!manualCamera) fitToViewport(false);
  }, [manualCamera, fitToViewport]);

  const handleWheel = useCallback((e: React.WheelEvent<HTMLDivElement>) => {
    e.preventDefault();
    const el = viewportRef.current;
    if (!el) return;
    const rect = el.getBoundingClientRect();
    const pointerX = e.clientX - rect.left;
    const pointerY = e.clientY - rect.top;
    const factor = e.deltaY < 0 ? 1.09 : 0.92;
    setManualCamera(true);
    setZoom((prevZoom) => {
      const nextZoom = Math.min(MAX_ZOOM, Math.max(MIN_ZOOM, prevZoom * factor));
      const ratio = nextZoom / prevZoom;
      setPan((prevPan) => ({
        x: pointerX - (pointerX - prevPan.x) * ratio,
        y: pointerY - (pointerY - prevPan.y) * ratio,
      }));
      return nextZoom;
    });
  }, []);

  const handlePointerDown = (e: React.PointerEvent<HTMLDivElement>) => {
    if (!e.isPrimary || e.button !== 0 || dragOriginRef.current) return;
    const target = e.target as HTMLElement;
    if (target.closest("button") || target.closest("[data-fiber-hit='true']")) return;
    setDragging(true);
    setManualCamera(true);
    dragOriginRef.current = {
      pointerId: e.pointerId,
      x: e.clientX,
      y: e.clientY,
      panX: pan.x,
      panY: pan.y,
    };
    e.currentTarget.setPointerCapture(e.pointerId);
  };

  const handlePointerMove = (e: React.PointerEvent<HTMLDivElement>) => {
    const origin = dragOriginRef.current;
    if (!origin || origin.pointerId !== e.pointerId) return;
    setPan({ x: origin.panX + (e.clientX - origin.x), y: origin.panY + (e.clientY - origin.y) });
  };

  const handlePointerUp = (e: React.PointerEvent<HTMLDivElement>) => {
    const origin = dragOriginRef.current;
    if (!origin || origin.pointerId !== e.pointerId) return;
    dragOriginRef.current = null;
    setDragging(false);
    if (e.currentTarget.hasPointerCapture(e.pointerId)) {
      e.currentTarget.releasePointerCapture(e.pointerId);
    }
  };

  const selectedFiber = useMemo(
    () => (selection?.kind === "fiber" ? scene.fibers.find((f) => f.edgeKey === selection.edgeKey) ?? null : null),
    [selection, scene.fibers],
  );

  return (
    <Surface
      ref={viewportRef}
      onWheel={handleWheel}
      onPointerDown={handlePointerDown}
      onPointerMove={handlePointerMove}
      onPointerUp={handlePointerUp}
      onPointerCancel={handlePointerUp}
      onLostPointerCapture={handlePointerUp}
      onClick={(e) => {
        if ((e.target as HTMLElement).dataset.canvasBg === "true") onSelect(null);
      }}
      data-canvas-bg="true"
      slot="card"
      className={`relative min-h-0 flex-1 touch-none overflow-hidden rounded-mio-lg ${
        dragging ? "cursor-grabbing" : "cursor-grab"
      }`}
    >
      <div
        aria-hidden="true"
        className="mio-flow-dot-grid pointer-events-none absolute inset-0"
      />
      <div
        data-canvas-bg="true"
        style={{
          width: scene.width,
          height: scene.height,
          transform: `translate(${pan.x}px, ${pan.y}px) scale(${zoom})`,
          transformOrigin: "0 0",
        }}
        className={`relative ${dragging ? "will-change-transform" : ""}`}
      >
        {/* 1. SVG 光纤连线层 */}
        <svg
          width={scene.width}
          height={scene.height}
          viewBox={`0 0 ${scene.width} ${scene.height}`}
          className="pointer-events-none absolute inset-0 overflow-visible"
        >
          <defs>
            <filter id="mio-patchbay-glow" x="-30%" y="-30%" width="160%" height="160%">
              <feGaussianBlur stdDeviation="3.4" result="blur" />
              <feMerge>
                <feMergeNode in="blur" />
                <feMergeNode in="SourceGraphic" />
              </feMerge>
            </filter>
          </defs>

          <g fill="none" stroke="var(--mio-border)" strokeOpacity={0.34} strokeWidth={1.15}>
            {scene.guidePaths.map((d, idx) => (
              <path key={idx} d={d} />
            ))}
          </g>

          {scene.fibers.map((fiber) => {
            const color = toneCssVar(fiber.tone);
            const isSelected = selection?.kind === "fiber" && selection.edgeKey === fiber.edgeKey;
            const isHovered = hoveredEdgeKey === fiber.edgeKey;
            const dimmed = Boolean(selection) && !isFiberRelatedToSelection(fiber, selection);

            const baseOpacity = dimmed
              ? 0.14
              : isSelected || isHovered
                ? 0.96
                : fiber.state === "active" || fiber.state === "wait"
                  ? 0.94
                  : fiber.state === "flare"
                    ? 0.78
                    : Math.min(0.56, 0.28 + Math.log2(fiber.hitCount + 1) * 0.08);

            const strokeW =
              isSelected || isHovered
                ? 3.1
                : fiber.state === "active" || fiber.state === "wait"
                  ? 2.5
                  : fiber.state === "flare"
                    ? 2.2
                    : 1.75;

            return (
              <g key={fiber.edgeKey}>
                {(fiber.state === "active" || fiber.state === "wait" || fiber.state === "flare" || isSelected) && !dimmed && (
                  <path
                    d={fiber.d}
                    fill="none"
                    stroke={color}
                    strokeWidth={strokeW + 4.5}
                    strokeOpacity={fiber.state === "flare" ? 0.18 : 0.24}
                    strokeLinecap="round"
                    filter="url(#mio-patchbay-glow)"
                  />
                )}

                <path
                  d={fiber.d}
                  fill="none"
                  stroke={color}
                  strokeWidth={strokeW}
                  strokeOpacity={baseOpacity}
                  strokeLinecap="round"
                  className={
                    fiber.state === "wait"
                      ? "mio-flow-wait-pulse"
                      : fiber.state === "active"
                        ? fiber.fastStream
                          ? "mio-flow-dash-fast"
                          : "mio-flow-dash"
                        : undefined
                  }
                />

                {fiber.state === "active" && !dimmed && (
                  <circle
                    r={3.2}
                    fill={color}
                    filter="url(#mio-patchbay-glow)"
                    className="mio-flow-motion-particle"
                  >
                    <animateMotion
                      dur={fiber.fastStream ? "0.95s" : "1.45s"}
                      repeatCount="indefinite"
                      path={fiber.d}
                    />
                  </circle>
                )}

                {(fiber.state === "active" || fiber.state === "wait" || isSelected || isHovered) && !dimmed && (
                  <>
                    <circle cx={fiber.sx} cy={fiber.sy} r={3} fill={color} />
                    <circle cx={fiber.ex} cy={fiber.ey} r={3} fill={color} />
                  </>
                )}

                <path
                  d={fiber.d}
                  fill="none"
                  stroke="transparent"
                  strokeWidth={14}
                  data-fiber-hit="true"
                  className="pointer-events-auto cursor-pointer"
                  onMouseEnter={() => setHoveredEdgeKey(fiber.edgeKey)}
                  onMouseLeave={() => setHoveredEdgeKey((cur) => (cur === fiber.edgeKey ? null : cur))}
                  onClick={(e) => {
                    e.stopPropagation();
                    onSelect({ kind: "fiber", edgeKey: fiber.edgeKey });
                  }}
                />
              </g>
            );
          })}
        </svg>

        {/* 2. HTML 卡片与端口针脚层 */}
        {scene.cards.map((card) => (
          <LiveFlowCard
            key={card.id}
            card={card}
            related={isCardRelatedToSelection(card, selection, selectedFiber)}
            selection={selection}
            contextBreakdown={contextBreakdown}
            totalContextBytes={scene.totalContextBytes}
            onSelect={onSelect}
            onOpenSubagent={onOpenSubagent}
          />
        ))}
      </div>

      {/* 左下角：轻量色标图例（窄屏自动让位缩放胶囊，杜绝重叠） */}
      <Surface slot="pill" className="pointer-events-none absolute bottom-3 left-3 hidden flex-wrap items-center gap-3 rounded-mio-pill px-3 py-1 text-mio-2xs text-[var(--mio-text-muted)] sm:flex">
        <span className="inline-flex items-center gap-1.5">
          <span className="h-2 w-2 rounded-mio-pill bg-[var(--mio-flow-thinking)]" />
          思考轨
        </span>
        <span className="inline-flex items-center gap-1.5">
          <span className="h-2 w-2 rounded-mio-pill bg-[var(--mio-flow-active)]" />
          正文/传输
        </span>
        <span className="inline-flex items-center gap-1.5">
          <span className="h-2 w-2 rounded-mio-pill bg-[var(--mio-accent)]" />
          工具/预设
        </span>
        <span className="inline-flex items-center gap-1.5">
          <span className="h-2 w-2 rounded-mio-pill bg-[var(--mio-flow-subagent)]" />
          子代理/检索
        </span>
        <span className="inline-flex items-center gap-1.5">
          <span className="h-2 w-2 rounded-mio-pill bg-[var(--mio-flow-wait)]" />
          审批/等待
        </span>
      </Surface>

      {/* 右下角：缩放与自适应居中胶囊 */}
      <Surface slot="pill" className="absolute right-3 bottom-3 flex items-center gap-0.5 rounded-mio-pill px-1.5 py-0.5">
        <IconButton
          label="缩小画布"
          size="sm"
          onClick={() => {
            setManualCamera(true);
            setZoom((z) => Math.max(MIN_ZOOM, Math.round((z - 0.12) * 100) / 100));
          }}
        >
          <AppIcons.Minus className="h-3.5 w-3.5" />
        </IconButton>
        <Button
          variant="ghost"
          size="xs"
          pill
          pressFeedback="pressable"
          onClick={() => fitToViewport(true)}
          title="复位并自适应居中画布"
          className="h-auto border-0 px-2 py-0.5 font-mono text-mio-2xs font-normal text-[var(--mio-text-muted)]"
        >
          {Math.round(zoom * 100)}%
        </Button>
        <IconButton
          label="放大画布"
          size="sm"
          onClick={() => {
            setManualCamera(true);
            setZoom((z) => Math.min(MAX_ZOOM, Math.round((z + 0.12) * 100) / 100));
          }}
        >
          <AppIcons.Add className="h-3.5 w-3.5" />
        </IconButton>
      </Surface>
    </Surface>
  );
}
