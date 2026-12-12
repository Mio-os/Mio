import { useEffect, useRef, useState } from "react";
import { IconButton } from "@/designsystem/components/IconButton";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useThemeStore } from "@/store/themeStore";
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
  speechBubble?: boolean;
  moodText?: string | null;
}

/**
 * Tauri 2 独立透明置顶桌面伙伴悬浮窗入口（`?window=pet_overlay`）：
 * 仅保留伙伴本体、实时状态气泡与轻量互动控制，原生 `startDragging` 丝滑跨屏拖动，不遮挡系统桌面。
 */
export function PetOverlayWindowApp() {
  const canvasRef = useRef<HTMLCanvasElement>(null);
  const clipStartRef = useRef(performance.now());
  const [pack, setPack] = useState<LoadedPetPack | null>(null);
  const [packId, setPackId] = useState(BUILTIN_PACK_ID);
  const [sizePx, setSizePx] = useState(148);
  const [speechBubble, setSpeechBubble] = useState(true);
  const [clipId, setClipId] = useState<PetClipId>("idle");
  const [bubble, setBubble] = useState<string | null>(null);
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
      }
    };
    window.addEventListener("storage", onStorage);
    return () => window.removeEventListener("storage", onStorage);
  }, []);

  // 读取本地设置与监听主窗 Rust 广播
  useEffect(() => {
    try {
      const raw = localStorage.getItem("mio.desktop.petSettings.v1");
      if (raw) {
        const parsed = JSON.parse(raw) as {
          selectedPackId?: string;
          sizePx?: number;
          speechBubble?: boolean;
        };
        if (parsed.selectedPackId) setPackId(parsed.selectedPackId);
        if (typeof parsed.sizePx === "number") setSizePx(parsed.sizePx);
        if (typeof parsed.speechBubble === "boolean") setSpeechBubble(parsed.speechBubble);
      }
    } catch {
      // 忽略首次空配置
    }

    let unlisten: (() => void) | null = null;
    void import("@tauri-apps/api/event")
      .then(({ listen }) =>
        listen<OverlaySyncPayload>("mio-pet-state", (ev) => {
          const p = ev.payload;
          if (p.packId) setPackId(p.packId);
          if (typeof p.sizePx === "number") setSizePx(p.sizePx);
          if (typeof p.speechBubble === "boolean") setSpeechBubble(p.speechBubble);
          if (p.moodText !== undefined) setBubble(p.moodText);
        }),
      )
      .then((fn) => {
        unlisten = fn;
      })
      .catch(() => {});

    return () => {
      unlisten?.();
    };
  }, []);

  // 加载对应动画包（与主窗共享 IndexedDB 缓存）
  useEffect(() => {
    let cancelled = false;
    let current: LoadedPetPack | null = null;
    loadPetPack(packId)
      .then((loaded) => {
        if (cancelled) {
          loaded.dispose();
          return;
        }
        current = loaded;
        setPack(loaded);
      })
      .catch(() => {});
    return () => {
      cancelled = true;
      current?.dispose();
    };
  }, [packId]);

  // 精灵帧循环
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
    const render = (now: number) => {
      ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
      ctx.clearRect(0, 0, sizePx, sizePx);
      const clip = resolveClipWithFallback(pack, clipId);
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
        ctx.drawImage(frame.source, r.x, r.y, r.w, r.h, (sizePx - dw) / 2, sizePx - dh, dw, dh);
      }
      rafId = window.requestAnimationFrame(render);
    };
    rafId = window.requestAnimationFrame(render);
    return () => window.cancelAnimationFrame(rafId);
  }, [pack, clipId, sizePx]);

  function handlePoke() {
    if (!pack) return;
    setClipId("poke");
    clipStartRef.current = performance.now();
    const line = pickRandomLine(pack, "poke");
    if (line) setBubble(line);
    window.setTimeout(() => {
      setClipId("idle");
      clipStartRef.current = performance.now();
    }, 1500);
  }

  async function handleStartDrag() {
    try {
      const { getCurrentWindow } = await import("@tauri-apps/api/window");
      await getCurrentWindow().startDragging();
    } catch {
      // 忽略非 Tauri 预览环境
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
    <div className="flex h-full w-full flex-col items-center justify-center bg-transparent select-none">
      <div className="relative flex flex-col items-center">
        {speechBubble && bubble && (
          <div className="mio-slot-float mb-1.5 max-w-[240px] rounded-[14px] px-3 py-1 text-center text-[12px] text-[var(--mio-text)]">
            <span className="line-clamp-2">{bubble}</span>
          </div>
        )}

        <canvas
          ref={canvasRef}
          onClick={handlePoke}
          onMouseDown={(e) => {
            if (e.button === 0 && e.detail === 1) {
              void handleStartDrag();
            }
          }}
          onContextMenu={(e) => {
            e.preventDefault();
            setMenuOpen((v) => !v);
          }}
          style={{ width: sizePx, height: sizePx }}
          className="cursor-grab active:cursor-grabbing"
          title="左键拖动/互动 · 右键开关控制"
        />

        {menuOpen && (
          <div className="mio-slot-float mt-1 flex items-center gap-1 rounded-full p-1">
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
              label="关闭桌面伙伴"
              size="sm"
              danger
              onClick={() => void handleCloseOverlay()}
              className="rounded-full"
            >
              <AppIcons.Close className="h-3.5 w-3.5" />
            </IconButton>
          </div>
        )}
      </div>
    </div>
  );
}
