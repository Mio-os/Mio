import { AppIcons, IconButton, InteractiveSurfaceCard, Surface } from "@/designsystem";
import { useEffect, useRef, useState } from "react";
import { safeStorageGet } from "@/store/safeStorage";
import { useThemeStore } from "@/store/themeStore";
import { PetBehaviorEngine, type PetAgentMood } from "./core/petBehaviorEngine";
import {
  BUILTIN_PACK_ID,
  pickRandomLine,
  resolveClipWithFallback,
  type LoadedPetPack,
  type PetClipId,
} from "./core/petPackSpec";
import { loadPetPack } from "./core/petPackStorage";

interface OverlaySyncPayload {
  packId?: string;
  sizePx?: number;
  autoRoam?: boolean;
  speechBubble?: boolean;
  mood?: PetAgentMood;
  bubbleText?: string | null;
  clickable?: boolean;
  sessionTitle?: string | null;
}

/**
 * Tauri 2 独立透明置顶桌面伙伴悬浮窗入口（`?window=pet_overlay`）：
 * - 实时接收主窗推送的 6 态 Agent 情绪/气泡/动作设置，并驱动 PetBehaviorEngine；
 * - 拖拽阈值分离（位移 > 5px 才触发原生 startDragging），轻点左键完整支持互动与定时消退气泡；
 * - 点击状态气泡可一键唤醒并聚焦主窗对话；右键打开紧凑控制胶囊，支持点外部或 Esc 收起。
 */
export function PetOverlayWindowApp() {
  const canvasRef = useRef<HTMLCanvasElement>(null);
  const engineRef = useRef<PetBehaviorEngine | null>(null);
  if (!engineRef.current) engineRef.current = new PetBehaviorEngine();

  const clipStartRef = useRef(performance.now());
  const lastClipRef = useRef<PetClipId>("idle");
  const dragStartRef = useRef<{ x: number; y: number; dragged: boolean } | null>(null);
  const hoveredRef = useRef(false);
  const roamDirRef = useRef<-1 | 1>(-1);
  const activePackRef = useRef<LoadedPetPack | null>(null);
  const packLoadSeqRef = useRef(0);

  const [pack, setPack] = useState<LoadedPetPack | null>(null);
  const [packId, setPackId] = useState(BUILTIN_PACK_ID);
  const [sizePx, setSizePx] = useState(148);
  const [autoRoam, setAutoRoam] = useState(true);
  const [speechBubble, setSpeechBubble] = useState(true);
  const [bubble, setBubble] = useState<{ text: string; clickable: boolean } | null>(null);
  const [menuOpen, setMenuOpen] = useState(false);

  // 强制文档背景全透明 + 跨窗口监听主窗主题/明暗/材质切换实时跟随
  useEffect(() => {
    document.documentElement.style.background = "transparent";
    document.body.style.background = "transparent";
    const root = document.getElementById("root");
    if (root) root.style.background = "transparent";
    const onStorage = (ev: StorageEvent) => {
      if (!ev.key || ev.key.startsWith("mio.desktop.theme.")) {
        useThemeStore.getState().reloadFromStorage();
        document.documentElement.style.background = "transparent";
      }
    };
    window.addEventListener("storage", onStorage);
    return () => window.removeEventListener("storage", onStorage);
  }, []);

  // 读取本地设置并监听主窗 Rust 实时广播
  useEffect(() => {
    try {
      const raw = safeStorageGet("mio.desktop.petSettings.v1");
      if (raw) {
        const parsed = JSON.parse(raw) as {
          selectedPackId?: string;
          sizePx?: number;
          autoRoam?: boolean;
          speechBubble?: boolean;
        };
        if (parsed.selectedPackId) setPackId(parsed.selectedPackId);
        if (typeof parsed.sizePx === "number") setSizePx(parsed.sizePx);
        if (typeof parsed.autoRoam === "boolean") setAutoRoam(parsed.autoRoam);
        if (typeof parsed.speechBubble === "boolean") setSpeechBubble(parsed.speechBubble);
      }
    } catch {
      // 忽略首次空配置
    }

    let disposed = false;
    let unlisten: (() => void) | null = null;
    void import("@tauri-apps/api/event")
      .then(async ({ emit, listen }) => {
        const fn = await listen<OverlaySyncPayload>("mio-pet-state", (ev) => {
          if (disposed) return;
          const p = ev.payload;
          if (p.packId) setPackId(p.packId);
          if (typeof p.sizePx === "number") setSizePx(p.sizePx);
          if (typeof p.autoRoam === "boolean") setAutoRoam(p.autoRoam);
          if (typeof p.speechBubble === "boolean") setSpeechBubble(p.speechBubble);
          if (p.mood) {
            engineRef.current?.setAgentMood(
              p.mood,
              p.bubbleText ?? null,
              Boolean(p.clickable),
              performance.now(),
            );
          }
        });
        if (disposed) {
          fn();
          return;
        }
        unlisten = fn;
        // 监听就绪后主动握手请求主窗补发最新状态，杜绝新建窗口漏接首帧
        void emit("mio-pet-overlay-ready", {}).catch((err) => {
          console.warn("[PetOverlay] 发送悬浮窗就绪握手失败:", err);
        });
      })
      .catch((err) => {
        console.warn("[PetOverlay] 注册悬浮窗事件监听失败:", err);
      });

    return () => {
      disposed = true;
      unlisten?.();
    };
  }, []);

  // 加载对应动画包（与主窗共享 IndexedDB 缓存；释放前先摘除活体引用杜绝 rAF 绘到已关闭 ImageBitmap）
  useEffect(() => {
    let cancelled = false;
    const seq = ++packLoadSeqRef.current;
    const prev = activePackRef.current;
    activePackRef.current = null;
    setPack(null);
    prev?.dispose();

    void loadPetPack(packId)
      .then((loaded) => {
        if (cancelled || packLoadSeqRef.current !== seq) {
          loaded.dispose();
          return;
        }
        activePackRef.current = loaded;
        setPack(loaded);
      })
      .catch((err) => {
        if (!cancelled && packLoadSeqRef.current === seq) {
          console.warn("[PetOverlayWindowApp] 加载桌面伙伴动画包失败:", err);
        }
      });
    return () => {
      cancelled = true;
      packLoadSeqRef.current += 1;
      const live = activePackRef.current;
      activePackRef.current = null;
      live?.dispose();
    };
  }, [packId]);

  // 同步引擎尺寸与漫游开关
  useEffect(() => {
    if (!pack) return;
    engineRef.current?.configure({
      viewW: Math.max(260, sizePx + 80),
      viewH: Math.max(260, sizePx + 80),
      size: sizePx,
      autoRoam,
      hasClimbClip: false,
      hasPeekClip: false,
      insets: pack.contentInsets,
      keepPosition: false,
      nowMs: performance.now(),
    });
  }, [pack, sizePx, autoRoam]);

  // 桌面悬浮窗开启自主漫游时，空闲状态下沿主屏底部柔和横向漫步（悬停/拖拽/打开菜单时立即暂停）
  useEffect(() => {
    if (!autoRoam) return;
    let timerId = 0;
    let cancelled = false;
    const stepRoam = async () => {
      if (cancelled) return;
      const curSnap = engineRef.current?.snapshot();
      if (!hoveredRef.current && !dragStartRef.current && !menuOpen && curSnap?.clipId === "walk") {
        try {
          const { getCurrentWindow, currentMonitor, PhysicalPosition } = await import(
            "@tauri-apps/api/window"
          );
          const win = getCurrentWindow();
          const [pos, mon, outer] = await Promise.all([
            win.outerPosition(),
            currentMonitor(),
            win.outerSize(),
          ]);
          if (mon && !cancelled) {
            const minX = mon.position.x + 16;
            const maxX = Math.max(minX, mon.position.x + mon.size.width - outer.width - 16);
            let nextX = pos.x + roamDirRef.current * 4;
            if (nextX <= minX) {
              nextX = minX;
              roamDirRef.current = 1;
            } else if (nextX >= maxX) {
              nextX = maxX;
              roamDirRef.current = -1;
            }
            await win.setPosition(new PhysicalPosition(Math.round(nextX), pos.y));
          }
        } catch {
          // 忽略非 Tauri 预览环境
        }
      }
      if (!cancelled) {
        timerId = window.setTimeout(() => void stepRoam(), 64);
      }
    };
    timerId = window.setTimeout(() => void stepRoam(), 64);
    return () => {
      cancelled = true;
      window.clearTimeout(timerId);
    };
  }, [autoRoam, menuOpen]);

  // Escape 收起菜单
  useEffect(() => {
    if (!menuOpen) return;
    const onKey = (ev: KeyboardEvent) => {
      if (ev.key === "Escape") setMenuOpen(false);
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [menuOpen]);

  // 精灵帧 + 行为引擎循环
  useEffect(() => {
    if (!pack) return;
    const canvas = canvasRef.current;
    if (!canvas) return;
    const ctx = canvas.getContext("2d");
    if (!ctx) return;

    const dpr = window.devicePixelRatio || 1;
    canvas.width = Math.round(sizePx * dpr);
    canvas.height = Math.round(sizePx * dpr);

    let rafId = 0;
    let lastUiSync = 0;
    const render = (now: number) => {
      if (activePackRef.current !== pack) return;
      const cur = engineRef.current!.tick(now);
      if (cur.clipId !== lastClipRef.current) {
        lastClipRef.current = cur.clipId;
        clipStartRef.current = now;
      }

      ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
      ctx.clearRect(0, 0, sizePx, sizePx);
      const clip = resolveClipWithFallback(pack, cur.clipId);
      if (clip && clip.frames.length > 0) {
        const elapsed = Math.max(0, (now - clipStartRef.current) / 1000);
        const rawIdx = Math.floor(elapsed * clip.fps);
        const idx = clip.loop
          ? rawIdx % clip.frames.length
          : Math.min(clip.frames.length - 1, rawIdx);
        const frame = clip.frames[idx];
        const r = frame.rect;
        const scale = Math.min(sizePx / r.w, sizePx / r.h);
        const dw = r.w * scale;
        const dh = r.h * scale;
        const facing = cur.clipId === "walk" ? (roamDirRef.current > 0 ? "right" : "left") : cur.facing;

        ctx.save();
        ctx.translate(sizePx / 2, sizePx * 0.85);
        const flipX = facing !== pack.defaultFacing ? -1 : 1;
        ctx.scale(flipX * cur.scaleX, cur.scaleY);
        ctx.translate(-sizePx / 2, -sizePx * 0.85);
        ctx.drawImage(frame.source, r.x, r.y, r.w, r.h, (sizePx - dw) / 2, sizePx - dh, dw, dh);
        ctx.restore();
      }

      if (now - lastUiSync > 120) {
        lastUiSync = now;
        setBubble((prev) => {
          const nextText = cur.bubble?.text ?? null;
          const nextClickable = Boolean(cur.bubble?.clickable);
          if (!nextText && !prev) return prev;
          if (prev && prev.text === nextText && prev.clickable === nextClickable) return prev;
          return nextText ? { text: nextText, clickable: nextClickable } : null;
        });
      }
      rafId = window.requestAnimationFrame(render);
    };
    rafId = window.requestAnimationFrame(render);
    return () => window.cancelAnimationFrame(rafId);
  }, [pack, sizePx]);

  function handlePoke() {
    if (!pack) return;
    const line = pickRandomLine(pack, "poke");
    engineRef.current?.triggerAction("poke", line, performance.now(), 1600);
  }

  async function handleStartDrag() {
    try {
      const { getCurrentWindow } = await import("@tauri-apps/api/window");
      await getCurrentWindow().startDragging();
    } catch {
      // 忽略非 Tauri 预览环境
    } finally {
      // Windows 原生 startDragging 会吞掉 pointerup，必须在此复位拖拽态，避免自主漫游永久锁死
      dragStartRef.current = null;
    }
  }

  async function handleFocusMainChat() {
    try {
      const [{ invoke }, { emit }] = await Promise.all([
        import("@tauri-apps/api/core"),
        import("@tauri-apps/api/event"),
      ]);
      await emit("mio-pet-overlay-focus-chat", {});
      await invoke("pet_focus_main");
    } catch {
      // 忽略非 Tauri 环境
    }
  }

  async function handleCloseOverlay() {
    try {
      const { invoke } = await import("@tauri-apps/api/core");
      await invoke("pet_close_overlay");
    } catch {
      // 忽略
    }
  }

  return (
    <div
      onMouseEnter={() => {
        hoveredRef.current = true;
      }}
      onMouseLeave={() => {
        hoveredRef.current = false;
      }}
      onPointerDown={(e) => {
        if (menuOpen && e.target === e.currentTarget) {
          setMenuOpen(false);
        }
      }}
      className="flex h-full w-full flex-col items-center justify-center bg-transparent select-none"
    >
      <div className="relative flex flex-col items-center">
        {speechBubble && bubble && (
          <InteractiveSurfaceCard
            slot="float"
            radius="lg"
            pressFeedback={bubble.clickable ? "tactile" : "none"}
            onClick={() => {
              if (bubble.clickable) void handleFocusMainChat();
            }}
            className={`mb-1 max-w-[210px] px-2.5 py-1 text-center text-mio-xs leading-snug text-[var(--mio-text)] ${
              bubble.clickable ? "" : "!cursor-default"
            }`}
          >
            <span className="line-clamp-2">{bubble.text}</span>
          </InteractiveSurfaceCard>
        )}

        <canvas
          ref={canvasRef}
          onPointerDown={(e) => {
            if (e.button !== 0) return;
            dragStartRef.current = { x: e.clientX, y: e.clientY, dragged: false };
          }}
          onPointerMove={(e) => {
            const d = dragStartRef.current;
            if (!d || d.dragged) return;
            if (Math.hypot(e.clientX - d.x, e.clientY - d.y) > 5) {
              d.dragged = true;
              setMenuOpen(false);
              void handleStartDrag();
            }
          }}
          onPointerUp={() => {
            const d = dragStartRef.current;
            dragStartRef.current = null;
            if (d && !d.dragged) {
              setMenuOpen(false);
              handlePoke();
            }
          }}
          onPointerCancel={() => {
            dragStartRef.current = null;
          }}
          onContextMenu={(e) => {
            e.preventDefault();
            setMenuOpen((v) => !v);
          }}
          style={{ width: sizePx, height: sizePx }}
          className="cursor-grab active:cursor-grabbing"
          title="轻点互动 · 按住拖动 · 右键控制"
        />

        {menuOpen && (
          <Surface slot="float" className="mt-1 flex items-center gap-1 rounded-full p-1">
            <IconButton
              label="互动一下"
              size="sm"
              onClick={() => {
                handlePoke();
                setMenuOpen(false);
              }}
              className="rounded-full"
            >
              <AppIcons.Pets className="h-3.5 w-3.5 text-[var(--mio-accent)]" />
            </IconButton>
            <IconButton
              label="回到主窗对话"
              size="sm"
              onClick={() => {
                setMenuOpen(false);
                void handleFocusMainChat();
              }}
              className="rounded-full"
            >
              <AppIcons.Work className="h-3.5 w-3.5" />
            </IconButton>
            <IconButton
              label="关闭桌面伙伴"
              size="sm"
              danger
              onClick={() => void handleCloseOverlay()}
              className="rounded-full"
            >
              <AppIcons.Close className="h-3.5 w-3.5" />
            </IconButton>
          </Surface>
        )}
      </div>
    </div>
  );
}
