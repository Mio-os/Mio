import { useMemo, type CSSProperties } from "react";
import { Surface } from "../../components/Surface";
import type { StylePackPreviewProps } from "../../core/stylePack";
import { sanitizeTuningValues } from "../../core/styleTuning";
import { buildCompiledPackSlotCssVars } from "../../core/surfaceEngine";
import {
  compileLiquidGlassSurface,
  LIQUID_GLASS_TUNING_SCHEMA,
  resolveLiquidGlassColors,
} from "./liquidGlassPalette";

/**
 * 液态玻璃（`mio_liquid_glass`）纯 Props 缩略预览卡（零 store 依赖）：
 * 在局部内联注入 LiquidGlass 水晶变量（暗色真 OLED `#000000`），精准呈现分离悬浮三岛与 0.5px 缩进发丝线。
 */
export function LiquidGlassPreviewCard({ baseInput, tuning }: StylePackPreviewProps) {
  const previewStyle = useMemo<CSSProperties>(() => {
    const clean = sanitizeTuningValues(LIQUID_GLASS_TUNING_SCHEMA, tuning);
    const resolved = resolveLiquidGlassColors(baseInput, clean);
    const compiled = compileLiquidGlassSurface(resolved, baseInput.isDark, clean);
    const slotVars = buildCompiledPackSlotCssVars(compiled);
    return {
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
      "--mio-border": resolved.border,
      "--mio-hairline": resolved.border,
      "--mio-radius-xs": "7px",
      "--mio-radius-sm": "8px",
      "--mio-radius-md": "10px",
      "--mio-radius-pill": "9999px",
      "--mio-border-hairline": "0.5px",
      backgroundColor: resolved.bg,
      borderColor: resolved.border,
    } as CSSProperties;
  }, [baseInput, tuning]);

  return (
    <div
      aria-hidden="true"
      data-style-pack-preview="mio_liquid_glass"
      data-preview-corner-curve="squircle"
      data-mode={baseInput.isDark ? "dark" : "light"}
      style={previewStyle}
      className="relative flex h-[112px] w-full flex-col overflow-hidden rounded-mio-md border-mio-hairline p-mio-sm"
    >
      <div className="mb-mio-sm flex h-4.5 shrink-0 items-center justify-between gap-mio-xs px-0.5">
        <Surface
          as="span"
          slot="pill"
          radius="pill"
          noBackdrop
          className="flex h-3.5 w-9 items-center justify-center px-1"
        >
          <span className="h-1.5 w-6 rounded-mio-pill bg-[var(--mio-text)]/45" />
        </Surface>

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
          <span className="ml-2 h-px w-[calc(100%-8px)] bg-[var(--mio-border)]" />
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
