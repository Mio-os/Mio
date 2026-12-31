import { useMemo, type CSSProperties } from "react";
import { Surface } from "../../components/Surface";
import type { StylePackPreviewProps } from "../../core/stylePack";
import { sanitizeTuningValues } from "../../core/styleTuning";
import { buildCompiledPackSlotCssVars } from "../../core/surfaceEngine";
import { FLUID_DARK_PINS, FLUID_LIGHT_PINS } from "./fluidPins";
import {
  compileFluidSurface,
  FLUID_TUNING_SCHEMA,
  resolveFluidColors,
} from "./fluidSurface";

/**
 * Mio 流体画框（`mio_fluid`）纯 Props 缩略预览卡（零 store 依赖）：
 * 直接由传入 `baseInput / tuning` 局部编译全部槽位变量，呈现双凸耳画框与毛玻璃层级卡。
 */
export function FluidPreviewCard({ baseInput, tuning }: StylePackPreviewProps) {
  const previewStyle = useMemo<CSSProperties>(() => {
    const clean = sanitizeTuningValues(FLUID_TUNING_SCHEMA, tuning);
    const resolved = resolveFluidColors(baseInput, clean);
    const compiled = compileFluidSurface(resolved, baseInput.isDark, clean);
    const slotVars = buildCompiledPackSlotCssVars(compiled);
    const modePins = baseInput.isDark ? FLUID_DARK_PINS : FLUID_LIGHT_PINS;
    return {
      "--mio-highlight-top": modePins["--mio-highlight-top"],
      "--mio-shadow-card": modePins["--mio-shadow-card"],
      "--mio-shadow-float": modePins["--mio-shadow-float"],
      "--mio-shadow-pill": modePins["--mio-shadow-pill"],
      ...slotVars,
      "--mio-bg": resolved.bg,
      "--mio-surface": resolved.surface,
      "--mio-surface-low": resolved.surfaceLow,
      "--mio-surface-container": resolved.surfaceContainer,
      "--mio-surface-elevated": resolved.surfaceElevated,
      "--mio-assistant-bubble": resolved.assistantBubble,
      "--mio-user-bubble": resolved.userBubble,
      "--mio-text": resolved.text,
      "--mio-text-muted": resolved.textMuted,
      "--mio-accent": resolved.accent,
      "--mio-accent-fg": resolved.accentFg,
      "--mio-border": resolved.border,
      "--mio-hairline": resolved.border,
      "--mio-radius-xs": "6px",
      "--mio-radius-sm": "8px",
      "--mio-radius-md": "11px",
      "--mio-radius-pill": "9999px",
      "--mio-border-hairline": "1px",
      backgroundColor: resolved.bg,
      borderColor: compiled.frameBorder === "transparent" ? resolved.border : compiled.frameBorder,
    } as CSSProperties;
  }, [baseInput, tuning]);

  return (
    <div
      aria-hidden="true"
      data-style-pack-preview="mio_fluid"
      data-preview-canvas="ambient"
      data-mode={baseInput.isDark ? "dark" : "light"}
      style={previewStyle}
      className="relative flex h-[112px] w-full flex-col overflow-hidden rounded-mio-md border-mio-hairline p-mio-sm"
    >
      <div className="mb-mio-sm flex h-4.5 shrink-0 items-center justify-between gap-mio-xs px-0.5">
        <Surface as="span" slot="controlRaised" radius="pill" noBackdrop className="h-2.5 w-10" />
        <Surface
          as="span"
          slot="pill"
          radius="pill"
          noBackdrop
          className="flex items-center gap-1 px-1.5 py-0.5"
        >
          <span className="h-1.5 w-1.5 rounded-mio-pill bg-[var(--mio-accent)]" />
          <span className="h-1.5 w-3 rounded-mio-pill bg-[var(--mio-text-muted)]/35" />
        </Surface>
        <Surface
          as="span"
          slot="pill"
          radius="pill"
          noBackdrop
          className="flex items-center gap-0.5 px-1 py-0.5"
        >
          <span className="h-1.5 w-1.5 rounded-mio-pill bg-[var(--mio-text-muted)]/40" />
          <span className="h-1.5 w-1.5 rounded-mio-pill bg-[var(--mio-accent)]/70" />
        </Surface>
      </div>

      <div className="flex min-h-0 flex-1 gap-mio-xs">
        <Surface
          slot="controlRaised"
          radius="sm"
          noBackdrop
          className="flex w-[32%] shrink-0 flex-col justify-between p-1.5"
        >
          <span className="h-1.5 w-4/5 rounded-mio-pill bg-[var(--mio-accent)]/80" />
          <span className="h-2 w-4/5 rounded-mio-pill bg-[var(--mio-surface-container)]" />
          <span className="h-1.5 w-3/5 rounded-mio-pill bg-[var(--mio-text-muted)]/35" />
        </Surface>

        <div className="flex min-w-0 flex-1 flex-col justify-between gap-1.5">
          <div className="flex justify-end">
            <Surface
              as="span"
              slot="userBubble"
              radius="xs"
              noBackdrop
              className="h-3.5 w-[54%]"
            />
          </div>
          <Surface
            slot="assistantBubble"
            radius="sm"
            noBackdrop
            className="flex flex-1 flex-col justify-center gap-1 p-1.5"
          >
            <span className="h-1.5 w-4/5 rounded-mio-pill bg-[var(--mio-text)]/40" />
            <Surface as="span" slot="codeBlock" noBackdrop className="h-3 w-full rounded-mio-xs" />
          </Surface>
        </div>
      </div>
    </div>
  );
}
