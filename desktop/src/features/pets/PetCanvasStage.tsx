import { Surface } from "@/designsystem";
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
    if (!pack || !visible) return;
    const canvas = canvasRef.current;
    if (!canvas) return;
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
      <div className="relative flex min-h-[210px] w-full flex-col items-center justify-end rounded-[18px] bg-[var(--mio-surface-container)]/55 px-4 pb-3 pt-10">
        {bubble && (
          <Surface slot="pill" className="absolute top-3 max-w-[85%] rounded-full px-3.5 py-1 text-[12px] font-medium text-[var(--mio-text)]">
            {bubble}
          </Surface>
        )}

        <canvas
          ref={canvasRef}
          onClick={() => playClip("poke", true)}
          title="点我互动~"
          style={{ width: size, height: size }}
          className="cursor-pointer select-none"
        />
      </div>

      {showActionChips && availableClips.length > 0 && (
        <div className="flex flex-wrap justify-center gap-1.5">
          {availableClips.map((cid) => {
            const active = activeClip === cid;
            return (
              <button
                key={cid}
                type="button"
                onClick={() => playClip(cid, true)}
                className={`mio-tactile h-7 cursor-pointer rounded-full px-3 text-[11.5px] transition-colors ${
                  active
                    ? "bg-[var(--mio-accent)] font-medium text-[var(--mio-accent-fg)]"
                    : "bg-[var(--mio-surface-container)] text-[var(--mio-text-muted)]"
                }`}
              >
                {PET_CLIP_LABELS[cid]}
              </button>
            );
          })}
        </div>
      )}
    </div>
  );
}
