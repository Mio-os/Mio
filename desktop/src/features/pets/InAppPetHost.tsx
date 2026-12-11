import { useEffect, useRef, useState } from "react";
import { IconButton } from "@/designsystem/components/IconButton";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useChatStore } from "@/store/chatStore";
import { useNavStore } from "@/store/navStore";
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

function extractReplyPreview(parts: { type: string; content?: string }[]): string {
  const txt = parts
    .filter((p) => p.type === "text" && p.content)
    .map((p) => p.content!.trim())
    .join(" ")
    .replace(/\s+/g, " ")
    .trim();
  return txt.length > 48 ? `${txt.slice(0, 48)}…` : txt;
}

/**
 * 应用内桌宠顶层悬浮宿主（对齐安卓 `InAppPetHost`）：
 * - 外层全屏 `pointer-events-none`，仅本体包围盒响应并做像素 Alpha 命中，透明区零遮挡；
 * - 手势三分离：单击互动 / 按住拖拽甩抛与贴边探头 / 长按 350ms 或右键展开快捷胶囊；
 * - 直连 `chatStore` 绑定会话的 SSE 运行态，自动切换 thinking / working / done / error 动作与摘要气泡。
 */
export function InAppPetHost() {
  const pet = usePetStore();
  const chat = useChatStore();
  const client = useNodeStore((s) => s.client);
  const setActivePage = useNavStore((s) => s.setActivePage);

  const engineRef = useRef<PetBehaviorEngine | null>(null);
  if (!engineRef.current) engineRef.current = new PetBehaviorEngine();

  const canvasRef = useRef<HTMLCanvasElement>(null);
  const boxRef = useRef<HTMLDivElement>(null);
  const clipStartRef = useRef(performance.now());
  const lastClipRef = useRef<PetClipId>("idle");
  const prevGeneratingRef = useRef(false);

  const [snap, setSnap] = useState<PetBehaviorSnapshot>(() => engineRef.current!.snapshot());
  const [menuOpen, setMenuOpen] = useState(false);
  const [actionsOpen, setActionsOpen] = useState(false);
  const [inputOpen, setInputOpen] = useState(false);
  const [quickDraft, setQuickDraft] = useState("");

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

  const visible = pet.running && pet.inAppEnabled;
  const pack = pet.loadedPack;

  // 首次运行自动加载动画包
  useEffect(() => {
    if (visible && !pack && !pet.loadingPack) {
      void pet.initPacks();
    }
  }, [visible, pack, pet.loadingPack]);

  // 响应外部动作点播
  useEffect(() => {
    if (!pet.pendingAction || !pack) return;
    const line = pickRandomLine(pack, pet.pendingAction.clip);
    engineRef.current?.triggerAction(pet.pendingAction.clip, line, performance.now(), 2000);
  }, [pet.pendingAction, pack]);

  // 窗口与动画包配置同步
  useEffect(() => {
    if (!visible || !pack) return;
    const syncBounds = (keepPosition: boolean) => {
      engineRef.current?.configure({
        viewW: window.innerWidth,
        viewH: window.innerHeight,
        size: pet.sizePx,
        autoRoam: pet.autoRoam,
        hasClimbClip: Boolean(pack.clips.climb?.frames.length),
        hasPeekClip: Boolean(pack.clips.peek?.frames.length),
        insets: pack.contentInsets,
        keepPosition,
        nowMs: performance.now(),
      });
    };
    syncBounds(Boolean(snap.x || snap.y));
    const onResize = () => syncBounds(true);
    window.addEventListener("resize", onResize);
    return () => window.removeEventListener("resize", onResize);
  }, [visible, pack, pet.sizePx, pet.autoRoam]);

  // 直连绑定会话的 Agent 实时任务态
  const targetSid =
    pet.bindKind === "session" && pet.bindId
      ? pet.bindId
      : pet.bindKind === "assistant" && pet.bindId
        ? (chat.sessions.find((s) => s.assistantId === pet.bindId)?.id ?? chat.activeSessionId)
        : chat.activeSessionId;

  const isRunning = Boolean(targetSid && chat.generatingSessions[targetSid]);
  const liveParts =
    chat.liveReply && chat.liveReply.sessionId === targetSid ? chat.liveReply.parts : null;

  useEffect(() => {
    if (!visible) return;
    const now = performance.now();
    const eng = engineRef.current!;

    if (isRunning) {
      prevGeneratingRef.current = true;
      const lastPart = liveParts?.[liveParts.length - 1];
      if (!lastPart || lastPart.type === "thinking") {
        eng.setAgentMood("thinking", "思考中…", true, now);
      } else if (lastPart.type === "tool") {
        eng.setAgentMood("working", `调用 ${lastPart.name}…`, true, now);
      } else {
        eng.setAgentMood("working", "回复中…", true, now);
      }
      return;
    }

    if (prevGeneratingRef.current) {
      prevGeneratingRef.current = false;
      if (chat.bannerError) {
        eng.setAgentMood("error", chat.bannerError.slice(0, 44), true, now);
      } else {
        const lastAssistant = [...chat.messages].reverse().find((m) => m.role === "Assistant");
        const summary = lastAssistant ? extractReplyPreview(lastAssistant.parts) : "";
        eng.setAgentMood("done", summary || "搞定啦！", true, now);
      }
    } else {
      eng.setAgentMood("idle", null, false, now);
    }
  }, [visible, isRunning, liveParts, chat.bannerError, chat.messages]);

  // 主 60fps 物理 + 精灵帧循环（直接驱动 DOM transform + canvas 绘帧）
  useEffect(() => {
    if (!visible || !pack) return;
    let rafId = 0;
    let lastUiSync = 0;

    const loop = (now: number) => {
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
            ctx.translate(pet.sizePx / 2, pet.sizePx / 2);
            if (cur.tiltDeg) ctx.rotate((cur.tiltDeg * Math.PI) / 180);
            if (cur.facing !== pack.defaultFacing) ctx.scale(-1, 1);
            ctx.translate(-pet.sizePx / 2, -pet.sizePx / 2);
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
          prev.peekingEdge === cur.peekingEdge
            ? prev
            : cur,
        );
      }
      rafId = window.requestAnimationFrame(loop);
    };
    rafId = window.requestAnimationFrame(loop);
    return () => window.cancelAnimationFrame(rafId);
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
    return ctx.getImageData(px, py, 1, 1).data[3] > 16;
  }

  function handlePointerDown(e: React.PointerEvent<HTMLCanvasElement>) {
    if (e.button !== 0) return;
    if (!isOpaquePixel(e)) return;
    e.currentTarget.setPointerCapture(e.pointerId);
    const cur = engineRef.current!.snapshot();
    const timer = window.setTimeout(() => {
      if (dragRef.current && !dragRef.current.moved) {
        dragRef.current.longPressed = true;
        setMenuOpen(true);
        setActionsOpen(false);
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
    } else if (!d.longPressed && pack) {
      setMenuOpen(false);
      setActionsOpen(false);
      const line = pickRandomLine(pack, "poke");
      engineRef.current?.triggerAction("poke", line, performance.now(), 1600);
    }
  }

  async function submitQuickMessage() {
    const txt = quickDraft.trim();
    if (!txt || !client) return;
    setQuickDraft("");
    setInputOpen(false);
    setMenuOpen(false);
    if (targetSid && chat.activeSessionId !== targetSid) {
      await chat.selectSession(client, targetSid);
    }
    await chat.sendMessage(client, txt);
  }

  const availableClips = PET_CLIP_ORDER.filter((id) => Boolean(pack.clips[id]?.frames.length));

  return (
    <div className="pointer-events-none fixed inset-0 z-50 overflow-hidden">
      <div
        ref={boxRef}
        style={{
          width: pet.sizePx,
          height: pet.sizePx,
          transform: `translate3d(${snap.x}px, ${snap.y}px, 0)`,
        }}
        className="pointer-events-none absolute left-0 top-0"
      >
        {/* 头顶状态/台词气泡 */}
        {pet.speechBubble && snap.bubble && (
          <button
            type="button"
            onClick={() => {
              if (!snap.bubble?.clickable) return;
              if (targetSid && client) void chat.selectSession(client, targetSid);
              setActivePage("chat");
            }}
            style={{ boxShadow: "var(--mio-shadow-float)" }}
            className={`pointer-events-auto absolute bottom-full left-1/2 mb-1.5 max-w-[230px] -translate-x-1/2 rounded-[14px] border border-[var(--mio-border)] bg-[var(--mio-surface)] px-3 py-1.5 text-center text-[12px] leading-snug text-[var(--mio-text)] ${
              snap.bubble.clickable ? "cursor-pointer" : "cursor-default"
            }`}
          >
            <span className="line-clamp-2">{snap.bubble.text}</span>
          </button>
        )}

        {/* 小宠精灵画布 */}
        <canvas
          ref={canvasRef}
          onPointerDown={handlePointerDown}
          onPointerMove={handlePointerMove}
          onPointerUp={handlePointerUp}
          onPointerCancel={handlePointerUp}
          onContextMenu={(e) => {
            e.preventDefault();
            setMenuOpen((v) => !v);
            setActionsOpen(false);
          }}
          style={{ width: pet.sizePx, height: pet.sizePx }}
          className="pointer-events-auto cursor-grab select-none active:cursor-grabbing"
        />

        {/* 角色正下方：单行紧凑快捷胶囊（长按或右键呼出） */}
        {menuOpen && (
          <div
            style={{ boxShadow: "var(--mio-shadow-float)" }}
            className="mio-glass pointer-events-auto absolute left-1/2 top-full mt-1 flex -translate-x-1/2 items-center gap-0.5 rounded-full p-1"
          >
            <IconButton
              label="快捷发消息"
              size="sm"
              onClick={() => {
                setInputOpen((v) => !v);
                setActionsOpen(false);
              }}
              className="rounded-full"
            >
              <AppIcons.Chat className="h-4 w-4" />
            </IconButton>
            <IconButton
              label="点播动作"
              size="sm"
              onClick={() => {
                setActionsOpen((v) => !v);
                setInputOpen(false);
              }}
              className="rounded-full"
            >
              <AppIcons.Pets className="h-4 w-4" />
            </IconButton>
            <IconButton
              label="打开绑定会话"
              size="sm"
              onClick={() => {
                setMenuOpen(false);
                if (targetSid && client) void chat.selectSession(client, targetSid);
                setActivePage("chat");
              }}
              className="rounded-full"
            >
              <AppIcons.ViewChat className="h-4 w-4" />
            </IconButton>
            <IconButton
              label="关闭桌宠"
              size="sm"
              danger
              onClick={() => {
                setMenuOpen(false);
                pet.updateSettings({ running: false });
              }}
              className="rounded-full"
            >
              <AppIcons.Close className="h-4 w-4" />
            </IconButton>
          </div>
        )}

        {/* 快捷动作芯片条 */}
        {menuOpen && actionsOpen && (
          <div
            style={{ boxShadow: "var(--mio-shadow-float)" }}
            className="mio-glass pointer-events-auto absolute left-1/2 top-full mt-12 flex w-[230px] -translate-x-1/2 flex-wrap justify-center gap-1 rounded-[16px] p-2"
          >
            {availableClips.map((cid) => (
              <button
                key={cid}
                type="button"
                onClick={() => {
                  const line = pickRandomLine(pack, cid);
                  engineRef.current?.triggerAction(cid, line, performance.now(), 2000);
                  setActionsOpen(false);
                  setMenuOpen(false);
                }}
                className="mio-tactile h-6 cursor-pointer rounded-full bg-[var(--mio-surface-container)] px-2.5 text-[11px] text-[var(--mio-text)]"
              >
                {PET_CLIP_LABELS[cid]}
              </button>
            ))}
          </div>
        )}

        {/* 快捷单层悬浮输入胶囊 */}
        {inputOpen && (
          <div
            style={{ boxShadow: "var(--mio-shadow-float)" }}
            className="mio-glass pointer-events-auto absolute left-1/2 top-full mt-12 flex w-[260px] -translate-x-1/2 items-center gap-1.5 rounded-full py-1 pl-3.5 pr-1.5"
          >
            <input
              autoFocus
              value={quickDraft}
              onChange={(e) => setQuickDraft(e.target.value)}
              onKeyDown={(e) => {
                if (e.key === "Enter") {
                  e.preventDefault();
                  void submitQuickMessage();
                } else if (e.key === "Escape") {
                  setInputOpen(false);
                }
              }}
              placeholder={client ? "吩咐小宠…" : "请先连接节点"}
              disabled={!client}
              className="min-w-0 flex-1 border-0 bg-transparent text-[12.5px] text-[var(--mio-text)] outline-none placeholder:text-[var(--mio-text-muted)]"
            />
            <button
              type="button"
              disabled={!client || !quickDraft.trim()}
              onClick={() => void submitQuickMessage()}
              className="mio-tactile inline-flex h-7 w-7 shrink-0 cursor-pointer items-center justify-center rounded-full bg-[var(--mio-accent)] text-[var(--mio-accent-fg)] disabled:opacity-35"
              aria-label="发送"
            >
              <AppIcons.Send className="h-3.5 w-3.5" />
            </button>
          </div>
        )}
      </div>
    </div>
  );
}
