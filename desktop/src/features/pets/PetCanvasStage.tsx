import { AppIcons, ChoiceChip, Surface } from "@/designsystem";
import { useEffect, useRef, useState } from "react";
import {
  PET_CLIP_LABELS,
  PET_CLIP_ORDER,
  pickRandomLine,
  resolveClipWithFallback,
  type LoadedPetPack,
  type PetClipId,
} from "./core/petPackSpec";

interface PetCanvasStageProps {
  pack: LoadedPetPack | null;
  size?: number;
  showActionChips?: boolean;
  visible?: boolean;
}

/**
 * 桌宠实时交互预览舞台（点击戳一戳触发互动与气泡，下方芯片条可点播当前包全部可用动作；隐藏时自动暂停 rAF 零耗电）。
 */
export function PetCanvasStage({
  pack,
  size = 188,
  showActionChips = true,
  visible = true,
}: PetCanvasStageProps) {
  const canvasRef = useRef<HTMLCanvasElement>(null);
  const [activeClip, setActiveClip] = useState<PetClipId>("idle");
  const [bubble, setBubble] = useState<string | null>(null);
  const clipStartRef = useRef(performance.now());
  const bubbleTimerRef = useRef<number | null>(null);
  const revertTimerRef = useRef<number | null>(null);

  useEffect(() => {
    if (bubbleTimerRef.current) {
      window.clearTimeout(bubbleTimerRef.current);
      bubbleTimerRef.current = null;
    }
    if (revertTimerRef.current) {
      window.clearTimeout(revertTimerRef.current);
      revertTimerRef.current = null;
    }
    setActiveClip("idle");
    setBubble(null);
    clipStartRef.current = performance.now();
  }, [pack?.entry.id]);

  useEffect(() => {
    return () => {
      if (bubbleTimerRef.current) window.clearTimeout(bubbleTimerRef.current);
      if (revertTimerRef.current) window.clearTimeout(revertTimerRef.current);
    };
  }, []);

  useEffect(() => {
    const canvas = canvasRef.current;
    if (!pack) {
      if (canvas) {
        const ctx = canvas.getContext("2d");
        if (ctx) {
          ctx.setTransform(1, 0, 0, 1, 0, 0);
          ctx.clearRect(0, 0, canvas.width, canvas.height);
        }
      }
      return;
    }
    if (!visible || !canvas) return;
    const ctx = canvas.getContext("2d");
    if (!ctx) return;

    const dpr = window.devicePixelRatio || 1;
    canvas.width = Math.round(size * dpr);
    canvas.height = Math.round(size * dpr);

    let rafId = 0;
    const render = (now: number) => {
      const clip = resolveClipWithFallback(pack, activeClip);
      ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
      ctx.clearRect(0, 0, size, size);
      if (clip && clip.frames.length > 0) {
        const elapsed = Math.max(0, (now - clipStartRef.current) / 1000);
        const rawIdx = Math.floor(elapsed * clip.fps);
        const idx = clip.loop
          ? rawIdx % clip.frames.length
          : Math.min(clip.frames.length - 1, rawIdx);
        const frame = clip.frames[idx];
        const r = frame.rect;
        const scale = Math.min(size / r.w, size / r.h);
        const dw = r.w * scale;
        const dh = r.h * scale;
        const dx = (size - dw) / 2;
        const dy = size - dh;
        ctx.imageSmoothingEnabled = true;
        ctx.drawImage(frame.source, r.x, r.y, r.w, r.h, dx, dy, dw, dh);
      }
      rafId = window.requestAnimationFrame(render);
    };
    rafId = window.requestAnimationFrame(render);
    return () => window.cancelAnimationFrame(rafId);
  }, [pack, activeClip, size, visible]);

  function playClip(clipId: PetClipId, withLine = true) {
    if (!pack) return;
    setActiveClip(clipId);
    clipStartRef.current = performance.now();

    if (revertTimerRef.current) window.clearTimeout(revertTimerRef.current);
    if (clipId !== "idle") {
      const resolved = resolveClipWithFallback(pack, clipId);
      const durationMs =
        resolved && !resolved.loop && resolved.frames.length > 0
          ? Math.max(1200, Math.ceil((resolved.frames.length / Math.max(1, resolved.fps)) * 1000) + 450)
          : 2600;
      revertTimerRef.current = window.setTimeout(() => {
        setActiveClip("idle");
        clipStartRef.current = performance.now();
      }, durationMs);
    }

    if (withLine) {
      const line = pickRandomLine(pack, clipId);
      if (line) {
        setBubble(line);
        if (bubbleTimerRef.current) window.clearTimeout(bubbleTimerRef.current);
        bubbleTimerRef.current = window.setTimeout(() => setBubble(null), 2800);
      }
    }
  }

  const availableClips = pack
    ? pack.declaredClips
      ? PET_CLIP_ORDER.filter((id) => pack.declaredClips!.includes(id))
      : PET_CLIP_ORDER.filter((id) => Boolean(pack.clips[id]?.frames.length))
    : [];

  return (
    <div className="flex flex-col items-center gap-3.5">
      <div className="relative flex min-h-[210px] w-full flex-col items-center justify-end rounded-mio-xl bg-[var(--mio-surface-container)]/55 px-4 pb-3 pt-10">
        {bubble && (
          <Surface slot="pill" radius="pill" className="absolute top-3 max-w-[85%] px-3.5 py-1 text-mio-sm font-medium text-[var(--mio-text)]">
            {bubble}
          </Surface>
        )}

        {!pack && (
          <div className="pointer-events-none absolute inset-0 flex flex-col items-center justify-center gap-2 text-mio-sm text-[var(--mio-text-muted)]">
            <AppIcons.Loading className="h-5 w-5 animate-spin text-[var(--mio-accent)]" />
            <span>加载动画包中…</span>
          </div>
        )}

        <canvas
          ref={canvasRef}
          onClick={pack ? () => playClip("poke", true) : undefined}
          title={pack ? "点我互动~" : undefined}
          style={{ width: size, height: size }}
          className={pack ? "cursor-pointer select-none" : "pointer-events-none select-none opacity-0"}
        />
      </div>

      {showActionChips && availableClips.length > 0 && (
        <div className="flex flex-wrap justify-center gap-1.5">
          {availableClips.map((cid) => {
            const active = activeClip === cid;
            return (
              <ChoiceChip
                key={cid}
                selected={active}
                size="xs"
                className="h-7 px-3"
                onClick={() => playClip(cid, true)}
              >
                {PET_CLIP_LABELS[cid]}
              </ChoiceChip>
            );
          })}
        </div>
      )}
    </div>
  );
}
