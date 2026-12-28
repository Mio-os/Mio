import { useEffect, useRef, useState } from "react";
import { useShallow } from "zustand/react/shallow";
import { AppIcons, IconButton, InteractiveSurfaceCard, pushEscapeHandler, Z_CLASS, Surface } from "@/designsystem";
import { useNodeStore } from "@/store/nodeStore";
import { usePetStore } from "@/store/petStore";
import { PetBehaviorEngine, type PetBehaviorSnapshot } from "./core/petBehaviorEngine";
import {
  PET_CLIP_LABELS,
  PET_CLIP_ORDER,
  pickRandomLine,
  resolveClipWithFallback,
  type PetClipId,
} from "./core/petPackSpec";
import {
  computeAllPetPopupPlacements,
  loadSavedPetPos,
  PetQuickInputPanel,
  PetTaskSummaryCard,
  savePetPos,
} from "./PetQuickPanels";
import { usePetAgentRuntime } from "./usePetAgentRuntime";

const ALPHA_HIT_THRESHOLD = 28;

/**
 * 应用内桌宠顶层悬浮宿主（对齐安卓 `InAppPetHost`）：
 * - 始终挂载以维持双宿主前后台单宿主互斥交接与独立悬浮窗状态推送；
 * - `<canvas>` 默认 `pointer-events-none`，仅当鼠标落入角色本体不透明像素（alpha ≥ 28）时开启命中，透明区域 100% 穿透不遮挡下层页面；
 * - 支持原地快捷输入（含语音 ASR）、点击气泡就地展开任务/工具轨迹浮卡、视窗防裁切与点外部/Esc 自动收起。
 */
export function InAppPetHost() {
  const pet = usePetStore(
    useShallow((s) => ({
      running: s.running,
      loadedPack: s.loadedPack,
      loadingPack: s.loadingPack,
      sizePx: s.sizePx,
      autoRoam: s.autoRoam,
      speechBubble: s.speechBubble,
      initPacks: s.initPacks,
      updateSettings: s.updateSettings,
    })),
  );
  const client = useNodeStore((s) => s.client);
  const runtime = usePetAgentRuntime();

  const engineRef = useRef<PetBehaviorEngine | null>(null);
  if (!engineRef.current) engineRef.current = new PetBehaviorEngine();

  const canvasRef = useRef<HTMLCanvasElement>(null);
  const boxRef = useRef<HTMLDivElement>(null);
  const clipStartRef = useRef(performance.now());
  const lastClipRef = useRef<PetClipId>("idle");
  const posInitializedRef = useRef(false);
  const lastLongPressAtRef = useRef(-Infinity);
  const [isTouchDevice, setIsTouchDevice] = useState(
    () =>
      typeof window !== "undefined" &&
      typeof window.matchMedia === "function" &&
      window.matchMedia("(pointer: coarse)").matches,
  );
  useEffect(() => {
    if (typeof window === "undefined" || typeof window.matchMedia !== "function") return;
    const mq = window.matchMedia("(pointer: coarse)");
    const sync = () => setIsTouchDevice(mq.matches);
    sync();
    mq.addEventListener("change", sync);
    return () => mq.removeEventListener("change", sync);
  }, []);

  const [snap, setSnap] = useState<PetBehaviorSnapshot>(() => engineRef.current!.snapshot());
  const [menuOpen, setMenuOpen] = useState(false);
  const [actionsOpen, setActionsOpen] = useState(false);
  const [quickInputOpen, setQuickInputOpen] = useState(false);
  const [taskCardOpen, setTaskCardOpen] = useState(false);
  const [viewSize, setViewSize] = useState(() => ({
    w: typeof window === "undefined" ? 1120 : window.innerWidth,
    h: typeof window === "undefined" ? 740 : window.innerHeight,
  }));

  const dragRef = useRef<{
    pointerId: number;
    startX: number;
    startY: number;
    origX: number;
    origY: number;
    lastX: number;
    lastY: number;
    lastTs: number;
    vx: number;
    vy: number;
    moved: boolean;
    longPressTimer: number | null;
    longPressed: boolean;
  } | null>(null);

  const visible = runtime.showInApp;
  const pack = pet.loadedPack;

  // 隐藏、切包或卸载时立即清理长按定时器/拖拽并平稳结束引擎 drag 态，防止指针死锁或幽灵浮卡
  useEffect(() => {
    const clearDrag = () => {
      const d = dragRef.current;
      if (!d) return;
      if (d.longPressTimer != null) window.clearTimeout(d.longPressTimer);
      dragRef.current = null;
      if (d.moved && engineRef.current) {
        engineRef.current.endDrag(0, 0, performance.now());
        const latest = engineRef.current.snapshot();
        savePetPos(latest.x, latest.y);
      }
    };
    if (!visible || !pack) {
      clearDrag();
      setMenuOpen(false);
      setActionsOpen(false);
      setQuickInputOpen(false);
      setTaskCardOpen(false);
    }
    return clearDrag;
  }, [visible, pack]);

  // 首次运行自动加载动画包
  useEffect(() => {
    if (pet.running && !pack && !pet.loadingPack) {
      void pet.initPacks();
    }
  }, [pet.running, pack, pet.loadingPack]);

  // 窗口与动画包配置同步（读取 declaredClips 避免惰性预热竞态丢失爬墙/探头能力）
  useEffect(() => {
    if (!visible || !pack) return;
    const declared = pack.declaredClips ?? (Object.keys(pack.clips) as PetClipId[]);
    const hasClimbClip = declared.includes("climb");
    const hasPeekClip = declared.includes("peek");

    const syncBounds = (keepPosition: boolean) => {
      const w = window.innerWidth;
      const h = window.innerHeight;
      setViewSize({ w, h });
      engineRef.current?.configure({
        viewW: w,
        viewH: h,
        bottomSafePx: w < 768 ? 78 : 0,
        size: pet.sizePx,
        autoRoam: pet.autoRoam,
        hasClimbClip,
        hasPeekClip,
        insets: pack.contentInsets,
        keepPosition,
        initialPosition: keepPosition ? null : loadSavedPetPos(),
        nowMs: performance.now(),
      });
      posInitializedRef.current = true;
      setSnap(engineRef.current!.snapshot());
    };
    syncBounds(posInitializedRef.current);
    const onResize = () => syncBounds(true);
    window.addEventListener("resize", onResize);
    return () => window.removeEventListener("resize", onResize);
  }, [visible, pack, pet.sizePx, pet.autoRoam]);

  // 将统一运行时 6 态情绪信号灌入物理引擎
  useEffect(() => {
    if (!visible) return;
    engineRef.current?.setAgentMood(
      runtime.signal.mood,
      runtime.signal.bubbleText,
      runtime.signal.clickable,
      performance.now(),
    );
  }, [visible, runtime.signal]);

  // 点外部或按 Escape 自动收起快捷菜单、动作条、快捷输入与任务浮卡（接入全局 LIFO escapeStack 防误停生成）
  useEffect(() => {
    const anyOpen = menuOpen || actionsOpen || quickInputOpen || taskCardOpen;
    if (!visible || !pack || !anyOpen) return;
    const closeAll = () => {
      setMenuOpen(false);
      setActionsOpen(false);
      setQuickInputOpen(false);
      setTaskCardOpen(false);
    };
    const onPointerDown = (ev: PointerEvent) => {
      if (boxRef.current && ev.target instanceof Node && boxRef.current.contains(ev.target)) {
        return;
      }
      closeAll();
    };
    const popEscape = pushEscapeHandler(closeAll);
    window.addEventListener("pointerdown", onPointerDown, true);
    return () => {
      window.removeEventListener("pointerdown", onPointerDown, true);
      popEscape();
    };
  }, [visible, pack, menuOpen, actionsOpen, quickInputOpen, taskCardOpen]);

  // 像素级透明区穿透：桌面鼠标走 pointermove 动态按 alpha>=28 命中；触屏无悬停事件直接保持可点并防滚动劫持
  useEffect(() => {
    if (!visible || !pack) return;
    if (isTouchDevice) {
      if (canvasRef.current) canvasRef.current.style.pointerEvents = "auto";
      return;
    }
    const setCanvasInteractive = (active: boolean) => {
      const target = active ? "auto" : "none";
      if (canvasRef.current && canvasRef.current.style.pointerEvents !== target) {
        canvasRef.current.style.pointerEvents = target;
      }
    };

    const onPointerMove = (ev: PointerEvent) => {
      const canvas = canvasRef.current;
      if (!canvas) return;
      if (dragRef.current) {
        setCanvasInteractive(true);
        return;
      }
      const rect = canvas.getBoundingClientRect();
      if (
        ev.clientX < rect.left ||
        ev.clientX > rect.right ||
        ev.clientY < rect.top ||
        ev.clientY > rect.bottom
      ) {
        setCanvasInteractive(false);
        return;
      }
      const dpr = window.devicePixelRatio || 1;
      const px = Math.floor((ev.clientX - rect.left) * dpr);
      const py = Math.floor((ev.clientY - rect.top) * dpr);
      if (px < 0 || py < 0 || px >= canvas.width || py >= canvas.height) {
        setCanvasInteractive(false);
        return;
      }
      const ctx = canvas.getContext("2d", { willReadFrequently: true });
      if (!ctx) {
        setCanvasInteractive(true);
        return;
      }
      try {
        const alpha = ctx.getImageData(px, py, 1, 1).data[3];
        setCanvasInteractive(alpha >= ALPHA_HIT_THRESHOLD);
      } catch {
        setCanvasInteractive(true);
      }
    };

    const onLeave = () => {
      if (!dragRef.current) setCanvasInteractive(false);
    };

    window.addEventListener("pointermove", onPointerMove, { passive: true });
    window.addEventListener("blur", onLeave);
    return () => {
      window.removeEventListener("pointermove", onPointerMove);
      window.removeEventListener("blur", onLeave);
    };
  }, [visible, pack, isTouchDevice]);

  // 主 60fps 物理 + 精灵帧循环（直接驱动 DOM transform + canvas 绘帧 + 挤压形变）
  useEffect(() => {
    if (!visible || !pack) return;
    let rafId = 0;
    let lastUiSync = 0;

    const loop = (now: number) => {
      if (usePetStore.getState().loadedPack !== pack) return;
      const eng = engineRef.current!;
      const cur = eng.tick(now);

      if (boxRef.current) {
        boxRef.current.style.transform = `translate3d(${cur.x}px, ${cur.y}px, 0)`;
      }

      if (cur.clipId !== lastClipRef.current) {
        lastClipRef.current = cur.clipId;
        clipStartRef.current = now;
      }

      const canvas = canvasRef.current;
      if (canvas) {
        const dpr = window.devicePixelRatio || 1;
        const targetPx = Math.round(pet.sizePx * dpr);
        if (canvas.width !== targetPx || canvas.height !== targetPx) {
          canvas.width = targetPx;
          canvas.height = targetPx;
        }
        const ctx = canvas.getContext("2d", { willReadFrequently: true });
        if (ctx) {
          ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
          ctx.clearRect(0, 0, pet.sizePx, pet.sizePx);
          const clip = resolveClipWithFallback(pack, cur.clipId);
          if (clip && clip.frames.length > 0) {
            const elapsed = Math.max(0, (now - clipStartRef.current) / 1000);
            const rawIdx = Math.floor(elapsed * clip.fps);
            const idx = clip.loop
              ? rawIdx % clip.frames.length
              : Math.min(clip.frames.length - 1, rawIdx);
            const frame = clip.frames[idx];
            const r = frame.rect;
            const scale = Math.min(pet.sizePx / r.w, pet.sizePx / r.h);
            const dw = r.w * scale;
            const dh = r.h * scale;
            const dx = (pet.sizePx - dw) / 2;
            const dy = pet.sizePx - dh;

            ctx.save();
            ctx.translate(pet.sizePx / 2, pet.sizePx * 0.85);
            if (cur.tiltDeg) ctx.rotate((cur.tiltDeg * Math.PI) / 180);
            const flipX = cur.facing !== pack.defaultFacing ? -1 : 1;
            ctx.scale(flipX * cur.scaleX, cur.scaleY);
            ctx.translate(-pet.sizePx / 2, -pet.sizePx * 0.85);
            ctx.drawImage(frame.source, r.x, r.y, r.w, r.h, dx, dy, dw, dh);
            ctx.restore();
          }
        }
      }

      if (now - lastUiSync > 140) {
        lastUiSync = now;
        setSnap((prev) =>
          prev.bubble?.text === cur.bubble?.text &&
          prev.clipId === cur.clipId &&
          prev.peekingEdge === cur.peekingEdge &&
          Math.abs(prev.x - cur.x) < 12 &&
          Math.abs(prev.y - cur.y) < 12
            ? prev
            : cur,
        );
      }
      rafId = window.requestAnimationFrame(loop);
    };
    rafId = window.requestAnimationFrame(loop);
    return () => {
      window.cancelAnimationFrame(rafId);
      const cur = engineRef.current?.snapshot();
      if (cur && posInitializedRef.current) savePetPos(cur.x, cur.y);
    };
  }, [visible, pack, pet.sizePx]);

  if (!visible || !pack) return null;

  function isOpaquePixel(e: React.PointerEvent<HTMLCanvasElement>): boolean {
    const canvas = canvasRef.current;
    if (!canvas) return true;
    const rect = canvas.getBoundingClientRect();
    const dpr = window.devicePixelRatio || 1;
    const px = Math.floor((e.clientX - rect.left) * dpr);
    const py = Math.floor((e.clientY - rect.top) * dpr);
    if (px < 0 || py < 0 || px >= canvas.width || py >= canvas.height) return false;
    const ctx = canvas.getContext("2d", { willReadFrequently: true });
    if (!ctx) return true;
    try {
      return ctx.getImageData(px, py, 1, 1).data[3] >= ALPHA_HIT_THRESHOLD;
    } catch {
      return true;
    }
  }

  function handlePointerDown(e: React.PointerEvent<HTMLCanvasElement>) {
    if (e.button !== 0 || !e.isPrimary || dragRef.current) return;
    if (e.pointerType !== "touch" && !isOpaquePixel(e)) return;
    e.currentTarget.setPointerCapture(e.pointerId);
    const cur = engineRef.current!.snapshot();
    const timer = window.setTimeout(() => {
      if (dragRef.current && !dragRef.current.moved) {
        dragRef.current.longPressed = true;
        lastLongPressAtRef.current = performance.now();
        setSnap(engineRef.current!.snapshot());
        setMenuOpen(true);
        setActionsOpen(false);
        setQuickInputOpen(false);
        setTaskCardOpen(false);
      }
    }, 350);
    dragRef.current = {
      pointerId: e.pointerId,
      startX: e.clientX,
      startY: e.clientY,
      origX: cur.x,
      origY: cur.y,
      lastX: e.clientX,
      lastY: e.clientY,
      lastTs: performance.now(),
      vx: 0,
      vy: 0,
      moved: false,
      longPressTimer: timer,
      longPressed: false,
    };
  }

  function handlePointerMove(e: React.PointerEvent<HTMLCanvasElement>) {
    const d = dragRef.current;
    if (!d || d.pointerId !== e.pointerId) return;
    const dxTotal = e.clientX - d.startX;
    const dyTotal = e.clientY - d.startY;
    if (!d.moved && Math.hypot(dxTotal, dyTotal) > 6) {
      d.moved = true;
      if (d.longPressTimer) window.clearTimeout(d.longPressTimer);
      setMenuOpen(false);
      setActionsOpen(false);
      setQuickInputOpen(false);
      setTaskCardOpen(false);
      engineRef.current?.beginDrag();
    }
    if (!d.moved) return;
    const now = performance.now();
    const dt = Math.max(0.008, (now - d.lastTs) / 1000);
    const stepX = e.clientX - d.lastX;
    const stepY = e.clientY - d.lastY;
    d.vx = stepX / dt;
    d.vy = stepY / dt;
    d.lastX = e.clientX;
    d.lastY = e.clientY;
    d.lastTs = now;
    engineRef.current?.moveDrag(d.origX + dxTotal, d.origY + dyTotal, stepX);
  }

  function handlePointerUp(e: React.PointerEvent<HTMLCanvasElement>) {
    const d = dragRef.current;
    if (!d || d.pointerId !== e.pointerId) return;
    if (d.longPressTimer) window.clearTimeout(d.longPressTimer);
    dragRef.current = null;
    if (d.moved) {
      engineRef.current?.endDrag(d.vx, d.vy, performance.now());
      const latest = engineRef.current!.snapshot();
      savePetPos(latest.x, latest.y);
      setSnap(latest);
    } else if (!d.longPressed && pack) {
      setMenuOpen(false);
      setActionsOpen(false);
      setQuickInputOpen(false);
      setTaskCardOpen(false);
      const line = pickRandomLine(pack, "poke");
      engineRef.current?.triggerAction("poke", line, performance.now(), 1600);
    }
  }

  function handlePointerCancel(e: React.PointerEvent<HTMLCanvasElement>) {
    const d = dragRef.current;
    if (!d || d.pointerId !== e.pointerId) return;
    if (d.longPressTimer != null) window.clearTimeout(d.longPressTimer);
    dragRef.current = null;
    if (d.moved && engineRef.current) {
      engineRef.current.endDrag(0, 0, performance.now());
      const latest = engineRef.current.snapshot();
      savePetPos(latest.x, latest.y);
      setSnap(latest);
    }
  }

  const declaredClips = pack.declaredClips ?? (Object.keys(pack.clips) as PetClipId[]);
  const availableClips = PET_CLIP_ORDER.filter((id) => declaredClips.includes(id));
  const {
    bubble: bubblePos,
    capsule: capsulePos,
    actions: actionsPos,
    quickInput: quickInputPos,
    taskCard: taskCardPos,
  } = computeAllPetPopupPlacements(snap.x, snap.y, pet.sizePx, viewSize.w, viewSize.h, {
    topSafePx: viewSize.w < 768 ? 56 : 12,
    bottomSafePx: viewSize.w < 768 ? 84 : 12,
  });

  return (
    <div className={`pointer-events-none fixed inset-0 ${Z_CLASS.pet} overflow-hidden`}>
      <div
        ref={boxRef}
        style={{
          width: pet.sizePx,
          height: pet.sizePx,
          transform: `translate3d(${snap.x}px, ${snap.y}px, 0)`,
        }}
        className="pointer-events-none absolute left-0 top-0"
      >
        {/* 头顶状态/台词气泡（可点击气泡原地展开任务浮卡，不强行跳走当前页面） */}
        {pet.speechBubble && snap.bubble && !taskCardOpen && !quickInputOpen && (
          <InteractiveSurfaceCard
            slot="float"
            radius="lg"
            pressFeedback={snap.bubble.clickable ? "tactile" : "none"}
            style={{ left: bubblePos.left, top: bubblePos.top }}
            onClick={() => {
              if (!snap.bubble?.clickable) return;
              setSnap(engineRef.current!.snapshot());
              setTaskCardOpen(true);
              setMenuOpen(false);
              setActionsOpen(false);
              setQuickInputOpen(false);
            }}
            className={`pointer-events-auto absolute w-[224px] px-3 py-1.5 text-center text-mio-sm leading-snug text-[var(--mio-text)] ${
              snap.bubble.clickable ? "" : "!cursor-default"
            }`}
          >
            <span className="line-clamp-2">{snap.bubble.text}</span>
          </InteractiveSurfaceCard>
        )}

        {/* 小宠精灵画布：桌面按像素透明度动态穿透，触屏直接可点/可拖且禁用原生滚动劫持 */}
        <canvas
          ref={canvasRef}
          onPointerDown={handlePointerDown}
          onPointerMove={handlePointerMove}
          onPointerUp={handlePointerUp}
          onPointerCancel={handlePointerCancel}
          onLostPointerCapture={handlePointerCancel}
          onContextMenu={(e) => {
            e.preventDefault();
            if (performance.now() - lastLongPressAtRef.current < 800) return;
            setSnap(engineRef.current!.snapshot());
            setMenuOpen((v) => !v);
            setActionsOpen(false);
            setQuickInputOpen(false);
            setTaskCardOpen(false);
          }}
          style={{ width: pet.sizePx, height: pet.sizePx, pointerEvents: isTouchDevice ? "auto" : "none" }}
          className="cursor-grab touch-none select-none active:cursor-grabbing"
        />

        {/* 单行紧凑快捷胶囊（4 键：快捷输入 / 点播动作 / 前往工作区 / 休眠伙伴） */}
        {menuOpen && (
          <Surface
            style={{ left: capsulePos.left, top: capsulePos.top }}
            slot="float" className="pointer-events-auto absolute flex items-center gap-0.5 rounded-full p-1"
          >
            <IconButton label="快捷输入" size="sm" className="rounded-full" onClick={() => {
              setMenuOpen(false); setActionsOpen(false); setTaskCardOpen(false); setQuickInputOpen(true);
            }}>
              <AppIcons.Chat className="h-4 w-4" />
            </IconButton>
            <IconButton label="点播动作" size="sm" className="rounded-full" onClick={() => setActionsOpen((v) => !v)}>
              <AppIcons.Pets className="h-4 w-4" />
            </IconButton>
            <IconButton label="前往绑定工作" size="sm" className="rounded-full" onClick={() => { setMenuOpen(false); runtime.openBoundChat(); }}>
              <AppIcons.Work className="h-4 w-4" />
            </IconButton>
            <IconButton label="休眠伙伴" size="sm" danger className="rounded-full" onClick={() => { setMenuOpen(false); pet.updateSettings({ running: false }); }}>
              <AppIcons.Close className="h-4 w-4" />
            </IconButton>
          </Surface>
        )}

        {/* 快捷动作芯片条（防视窗裁切） */}
        {menuOpen && actionsOpen && (
          <Surface
            style={{ left: actionsPos.left, top: actionsPos.top }}
            slot="float" className="pointer-events-auto absolute flex w-[236px] flex-wrap justify-center gap-1 rounded-mio-lg p-2"
          >
            {availableClips.map((cid) => (
              <button
                key={cid}
                type="button"
                onClick={() => {
                  const line = pickRandomLine(pack, cid);
                  engineRef.current?.triggerAction(cid, line, performance.now(), 2200);
                  setActionsOpen(false);
                  setMenuOpen(false);
                }}
                className="mio-tactile h-6 cursor-pointer rounded-full bg-[var(--mio-surface-container)] px-2.5 text-mio-xs text-[var(--mio-text)]"
              >
                {PET_CLIP_LABELS[cid]}
              </button>
            ))}
          </Surface>
        )}

        {/* 原地快捷输入浮卡（含语音 ASR） */}
        {quickInputOpen && (
          <PetQuickInputPanel
            client={client}
            sessionTitle={runtime.taskSummary.sessionTitle}
            position={quickInputPos}
            onSend={runtime.sendQuickTask}
            onClose={() => setQuickInputOpen(false)}
          />
        )}

        {/* 原地任务与工具轨迹浮卡 */}
        {taskCardOpen && (
          <PetTaskSummaryCard
            summary={runtime.taskSummary}
            position={taskCardPos}
            onOpenChat={runtime.openBoundChat}
            onStopTask={() => void runtime.stopBoundTask()}
            onClose={() => setTaskCardOpen(false)}
          />
        )}
      </div>
    </div>
  );
}
