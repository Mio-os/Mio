import { useMemo, type CSSProperties } from "react";
import { Surface } from "../../components/Surface";
import type { StylePackPreviewProps } from "../../core/stylePack";
import { buildCompiledPackSlotCssVars } from "../../core/surfaceEngine";
import { M3E_DARK_PINS, M3E_LIGHT_PINS } from "./m3ePins";
import { compileM3eSurface, resolveM3eColors } from "./m3eSurface";

/**
 * Material 3 Expressive（`mio_m3e`）纯 Props 缩略预览卡（零 store 依赖）：
 * 呈现 M3E 展开式大标题、24px/4px 拼合双色调分组卡与底部浮动胶囊工具栏 + 圆角方动作钮。
 */
export function M3ePreviewCard({ baseInput, tuning }: StylePackPreviewProps) {
  const previewStyle = useMemo<CSSProperties>(() => {
    const resolved = resolveM3eColors(baseInput, tuning ?? {});
    const compiled = compileM3eSurface(resolved, baseInput.isDark, tuning ?? {});
    const slotVars = buildCompiledPackSlotCssVars(compiled);
    const modePins = baseInput.isDark ? M3E_DARK_PINS : M3E_LIGHT_PINS;
    return {
      "--mio-highlight-top": modePins["--mio-highlight-top"],
      "--mio-shadow-card": modePins["--mio-shadow-card"],
      "--mio-shadow-float": modePins["--mio-shadow-float"],
      "--mio-shadow-pill": modePins["--mio-shadow-pill"],
      ...resolved.packVars,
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
      "--mio-accent-soft": resolved.accentSoft,
      "--mio-accent-soft-fg": resolved.accentSoftFg,
      "--mio-border": resolved.border,
      "--mio-hairline": resolved.border,
      "--mio-radius-xs": "4px",
      "--mio-radius-sm": "10px",
      "--mio-radius-md": "14px",
      "--mio-radius-lg": "20px",
      "--mio-radius-pill": "9999px",
      "--mio-border-hairline": "1px",
      backgroundColor: resolved.bg,
      borderColor: resolved.border,
    } as CSSProperties;
  }, [baseInput, tuning]);

  return (
    <div
      aria-hidden="true"
      data-style-pack-preview="mio_m3e"
      data-mode={baseInput.isDark ? "dark" : "light"}
      style={previewStyle}
      className="relative flex h-28 w-full flex-col justify-between overflow-hidden rounded-mio-md border-mio-hairline p-mio-sm"
    >
      <div className="flex items-center justify-between px-0.5">
        <span className="h-2.5 w-16 rounded-mio-pill bg-[var(--mio-text)]/80" />
        <span className="h-2 w-6 rounded-mio-pill bg-[var(--mio-accent-soft)]" />
      </div>

      <div className="flex min-h-0 flex-1 flex-col justify-center gap-mio-2xs py-mio-xs">
        <Surface
          slot="card"
          noBackdrop
          className="flex items-center justify-between rounded-t-mio-md rounded-b-mio-xs border-mio-hairline px-mio-sm py-mio-xs"
        >
          <span className="h-1.5 w-1/2 rounded-mio-pill bg-[var(--mio-text)]/65" />
          <span className="h-2 w-2 rounded-mio-pill bg-[var(--mio-accent)]" />
        </Surface>
        <div className="flex items-center justify-between rounded-t-mio-xs rounded-b-mio-md bg-[var(--mio-accent-soft)] px-mio-sm py-mio-xs">
          <span className="h-1.5 w-3/5 rounded-mio-pill bg-[var(--mio-accent-soft-fg)]/75" />
          <span className="h-1.5 w-4 rounded-mio-pill bg-[var(--mio-accent-soft-fg)]/45" />
        </div>
      </div>

      <div className="flex items-center justify-between gap-mio-xs">
        <Surface
          as="span"
          slot="bottomBar"
          radius="pill"
          noBackdrop
          className="flex h-4 flex-1 items-center gap-1.5 px-mio-sm"
        >
          <span className="h-1.5 w-1.5 rounded-mio-pill bg-[var(--mio-accent)]" />
          <span className="h-1.5 w-8 rounded-mio-pill bg-[var(--mio-text-muted)]/45" />
          <span className="h-1.5 w-5 rounded-mio-pill bg-[var(--mio-text-muted)]/30" />
        </Surface>
        <span className="flex h-4 w-5 shrink-0 items-center justify-center rounded-mio-sm bg-[var(--mio-accent)]">
          <span className="h-1.5 w-1.5 rounded-mio-pill bg-[var(--mio-accent-fg)]" />
        </span>
      </div>
    </div>
  );
}
