import type { CssPinMap } from "../../core/stylePack";

/**
 * Mio 流体画框（`mio_fluid`）完整自主声明的 121 条 CSS 引脚（94 通用 + 27 明态 + 27 暗态）：
 * 100% 独立自供，不继承任何 L2A 中性基线表，不跨包引用其他风格包。
 */
export const FLUID_CONTROL_PINS: CssPinMap = Object.freeze({
  "--mio-group-etch-dark": "var(--mio-hairline)",
  "--mio-group-etch-light": "color-mix(in srgb, var(--mio-surface) 65%, transparent)",
  "--mio-shell-header-border": "var(--mio-border-hairline) solid transparent",
  "--mio-shell-header-border-image": "none",
  "--mio-shell-wordmark-shadow": "drop-shadow(0 1px 4px rgba(0, 0, 0, 0.35))",
  "--mio-nav-parent-active-bg": "var(--mio-accent)",
  "--mio-nav-parent-active-fg": "var(--mio-accent-fg)",
  "--mio-nav-parent-active-border": "transparent",
  "--mio-nav-active-shadow":
    "0 6px 18px -8px color-mix(in srgb, var(--mio-accent) 65%, transparent)",
  "--mio-action-orb-bg": "color-mix(in srgb, var(--mio-surface-elevated) 90%, transparent)",
  "--mio-action-orb-bg-image": "none",
  "--mio-action-orb-border": "transparent",
  "--mio-action-orb-shadow": "none",
  "--mio-shadow-switch-track":
    "inset 0 1px 2px rgba(0, 0, 0, 0.22), inset 0 0 0 1px var(--mio-hairline)",
  "--mio-shadow-switch-track-checked": "inset 0 1px 1.5px rgba(0, 0, 0, 0.18)",
  "--mio-shadow-switch-thumb":
    "0 1px 3px rgba(0, 0, 0, 0.28), inset 0 1px 0 rgba(255, 255, 255, 0.85)",
  "--mio-indicator-dot-size": "5px",
  "--mio-press-offset-x": "2px",
  "--mio-press-offset-y": "2px",
  "--mio-btn-bg-origin": "padding-box",
  "--mio-btn-bg-clip": "border-box",
  "--mio-btn-primary-bg": "var(--mio-accent)",
  "--mio-btn-primary-bg-image": "none",
  "--mio-btn-primary-bg-hover": "var(--mio-accent)",
  "--mio-btn-primary-hover-filter": "brightness(1.06)",
  "--mio-btn-primary-color": "var(--mio-accent-fg)",
  "--mio-btn-primary-border": "transparent",
  "--mio-btn-primary-shadow":
    "inset 0 1px 0 rgba(255, 255, 255, 0.22), 0 1px 2px rgba(0, 0, 0, 0.14)",
  "--mio-btn-primary-active-bg-image": "none",
  "--mio-btn-primary-active-shadow":
    "inset 0 1px 0 rgba(255, 255, 255, 0.22), 0 1px 2px rgba(0, 0, 0, 0.14)",
  "--mio-btn-secondary-bg": "var(--mio-field-bg)",
  "--mio-btn-secondary-bg-image": "none",
  "--mio-btn-secondary-bg-hover": "var(--mio-hover-fill-strong)",
  "--mio-btn-secondary-border": "var(--mio-hairline)",
  "--mio-btn-secondary-border-hover": "color-mix(in srgb, var(--mio-outline) 55%, transparent)",
  "--mio-btn-secondary-color": "var(--mio-text)",
  "--mio-btn-secondary-shadow": "none",
  "--mio-btn-secondary-active-bg-image": "none",
  "--mio-btn-secondary-active-shadow": "none",
  "--mio-field-border": "var(--mio-hairline)",
  "--mio-field-shadow": "none",
  "--mio-field-focus-border": "color-mix(in srgb, var(--mio-accent) 78%, transparent)",
  "--mio-field-focus-shadow": "0 0 0 3px color-mix(in srgb, var(--mio-accent) 16%, transparent)",
  "--mio-switch-w": "38px",
  "--mio-switch-h": "22px",
  "--mio-switch-pad": "3px",
  "--mio-switch-thumb-size": "16px",
  "--mio-switch-track-bg": "var(--mio-segment-track)",
  "--mio-switch-track-checked-bg": "var(--mio-accent)",
  "--mio-seg-track-bg": "var(--mio-segment-track)",
  "--mio-seg-track-border": "var(--mio-hairline)",
  "--mio-seg-track-radius": "var(--mio-radius-sm)",
  "--mio-seg-track-pad": "var(--mio-space-2xs)",
  "--mio-seg-track-shadow": "none",
  "--mio-seg-tab-radius": "var(--mio-radius-xs)",
  "--mio-seg-tab-active-bg": "var(--mio-segment-active)",
  "--mio-seg-tab-active-color": "var(--mio-text)",
  "--mio-seg-tab-active-weight": "500",
  "--mio-seg-tab-active-shadow": "var(--mio-shadow-control)",
  "--mio-chip-bg": "transparent",
  "--mio-chip-border": "var(--mio-hairline)",
  "--mio-chip-shadow": "none",
  "--mio-chip-selected-border": "color-mix(in srgb, var(--mio-accent) 65%, transparent)",
  "--mio-chip-selected-shadow": "none",
  "--mio-win-btn-hover-bg": "color-mix(in srgb, var(--mio-text) 10%, var(--mio-surface))",
  "--mio-win-btn-hover-bg-image": "none",
  "--mio-win-btn-hover-color": "var(--mio-text)",
  "--mio-modal-scrim-backdrop": "blur(8px)",
  "--mio-mobile-nav-active-bg": "var(--mio-accent)",
  "--mio-mobile-nav-active-color": "var(--mio-accent-fg)",
  "--mio-mobile-nav-active-shadow": "var(--mio-shadow-control)",
  "--mio-slider-track-bg": "var(--mio-segment-track)",
  "--mio-slider-track-shadow": "none",
  "--mio-slider-thumb-bg": "var(--mio-accent)",
  "--mio-slider-thumb-border": "transparent",
  "--mio-slider-thumb-shadow": "var(--mio-shadow-switch-thumb)",
  "--mio-select-surface-shadow":
    "0 12px 32px rgba(0, 0, 0, 0.16), 0 2px 8px rgba(0, 0, 0, 0.08)",
  "--mio-btn-danger-solid-shadow": "0 1px 2px rgba(0, 0, 0, 0.16)",
  "--mio-lock-orb-blur": "72px",
  "--mio-lock-capsule-backdrop": "var(--mio-slot-dialog-surface-backdrop)",
  "--mio-lock-modal-backdrop": "var(--mio-slot-dialog-surface-backdrop)",
  "--mio-lock-scrim-backdrop": "blur(8px)",
  "--mio-lock-capsule-recessed-filter": "blur(5px)",
  "--mio-lock-capsule-recessed-transform": "scale(0.95)",
  "--mio-lock-avatar-shadow":
    "inset 0 2px 10px color-mix(in srgb, var(--mio-text) 10%, transparent), 0 4px 16px -6px color-mix(in srgb, var(--mio-text) 16%, transparent)",
  "--mio-lock-cta-shadow":
    "inset 0 1px 0 color-mix(in srgb, var(--mio-bg) 20%, transparent), 0 10px 24px -10px color-mix(in srgb, var(--mio-text) 48%, transparent)",
  "--mio-lock-cta-hover-shadow":
    "inset 0 1px 0 color-mix(in srgb, var(--mio-bg) 24%, transparent), 0 14px 28px -10px color-mix(in srgb, var(--mio-text) 56%, transparent)",
  "--mio-swatch-deck-filter": "none",
  "--mio-swatch-deck-card-shadow": "0 6px 20px -6px rgba(0, 0, 0, 0.22)",
  "--mio-swatch-deck-pill-shadow":
    "0 4px 10px rgba(0, 0, 0, 0.18), inset 0 1px 0 rgba(255, 255, 255, 0.17)",
  "--mio-swatch-deck-pill-front-shadow":
    "0 10px 20px rgba(0, 0, 0, 0.28), inset 0 1px 0 rgba(255, 255, 255, 0.34)",
  "--mio-swatch-deck-dot-shadow":
    "0 0 0 1.5px rgba(255, 255, 255, 0.32), 0 2px 5px rgba(0, 0, 0, 0.3)",
  "--mio-swatch-deck-wordmark-shadow": "0 1px 6px rgba(0, 0, 0, 0.24)",
  "--mio-swatch-deck-wordmark-active-shadow":
    "0 0 18px color-mix(in srgb, currentColor 58%, transparent), 0 1px 8px rgba(0, 0, 0, 0.34)",
});

export const FLUID_LIGHT_PINS: CssPinMap = Object.freeze({
  "--mio-highlight-top": "inset 0 1px 0 rgba(255, 255, 255, 0.72)",
  "--mio-hairline": "color-mix(in srgb, var(--mio-border) 68%, transparent)",
  "--mio-field-bg": "color-mix(in srgb, var(--mio-surface) 78%, var(--mio-surface-container))",
  "--mio-field-bg-hover": "color-mix(in srgb, var(--mio-surface) 92%, var(--mio-surface-container))",
  "--mio-segment-track": "color-mix(in srgb, var(--mio-text) 5.5%, transparent)",
  "--mio-segment-active": "var(--mio-surface)",
  "--mio-hover-fill": "color-mix(in srgb, var(--mio-text) 5%, transparent)",
  "--mio-hover-fill-strong": "color-mix(in srgb, var(--mio-text) 9%, transparent)",
  "--mio-nav-guide": "color-mix(in srgb, var(--mio-border) 88%, var(--mio-text-muted) 12%)",
  "--mio-nav-active-bg": "var(--mio-surface)",
  "--mio-nav-active-border": "color-mix(in srgb, var(--mio-border) 72%, transparent)",
  "--mio-shadow-card": "0 1px 2px rgba(20, 18, 15, 0.045), 0 6px 20px -6px rgba(20, 18, 15, 0.06)",
  "--mio-shadow-float": "0 2px 6px rgba(20, 18, 15, 0.06), 0 16px 40px -12px rgba(20, 18, 15, 0.14)",
  "--mio-shadow-pill": "0 2px 10px -2px rgba(20, 18, 15, 0.08)",
  "--mio-shadow-control": "inset 0 1px 0 rgba(255, 255, 255, 0.72), 0 1px 3px rgba(0, 0, 0, 0.14)",
  "--mio-shadow-icon": "inset 0 1px 0 rgba(255, 255, 255, 0.72), 0 1px 4px rgba(0, 0, 0, 0.08)",
  "--mio-surface-opaque-float-shadow":
    "inset 0 1px 0 rgba(255, 255, 255, 0.72), 0 2px 6px rgba(20, 18, 15, 0.06), 0 16px 40px -12px rgba(20, 18, 15, 0.14)",
  "--mio-surface-opaque-pill-shadow":
    "inset 0 1px 0 rgba(255, 255, 255, 0.72), 0 2px 10px -2px rgba(20, 18, 15, 0.08)",
  "--mio-shadow-nav-parent":
    "inset 0 1px 0 rgba(255, 255, 255, 0.24), 0 4px 14px -4px color-mix(in srgb, var(--mio-accent) 48%, rgba(20, 18, 15, 0.22))",
  "--mio-shadow-nav-child":
    "inset 0 1px 0 rgba(255, 255, 255, 0.72), 0 1px 3px rgba(20, 18, 15, 0.06), 0 4px 12px -4px rgba(20, 18, 15, 0.09)",
  "--mio-canvas-bg":
    "radial-gradient(760px 440px at 80% 42%, color-mix(in srgb, var(--mio-accent) 6%, transparent), transparent 66%), radial-gradient(720px 440px at 18% 108%, color-mix(in srgb, var(--mio-accent-soft) 28%, transparent), transparent 66%), var(--mio-bg)",
  "--mio-surface-opaque-bg": "var(--mio-surface)",
  "--mio-surface-opaque-border": "var(--mio-border)",
  "--mio-lock-capsule-bg":
    "linear-gradient(180deg, color-mix(in srgb, var(--mio-surface) 48%, transparent) 0%, color-mix(in srgb, var(--mio-surface) 28%, transparent) 50%, color-mix(in srgb, var(--mio-surface) 44%, transparent) 100%)",
  "--mio-lock-capsule-border": "color-mix(in srgb, var(--mio-surface) 58%, var(--mio-border) 42%)",
  "--mio-lock-capsule-shadow":
    "inset 0 1px 1px color-mix(in srgb, var(--mio-surface) 74%, transparent), inset 0 -1px 1px color-mix(in srgb, var(--mio-text) 5%, transparent), 0 24px 60px -18px color-mix(in srgb, var(--mio-text) 18%, transparent), 0 6px 20px -8px color-mix(in srgb, var(--mio-text) 8%, transparent)",
  "--mio-lock-modal-shadow":
    "inset 0 1px 0 color-mix(in srgb, var(--mio-surface) 72%, transparent), 0 24px 64px -16px color-mix(in srgb, var(--mio-text) 24%, transparent)",
});

export const FLUID_DARK_PINS: CssPinMap = Object.freeze({
  "--mio-highlight-top": "inset 0 1px 0 rgba(255, 255, 255, 0.065)",
  "--mio-hairline": "rgba(255, 255, 255, 0.075)",
  "--mio-field-bg": "rgba(0, 0, 0, 0.24)",
  "--mio-field-bg-hover": "rgba(0, 0, 0, 0.32)",
  "--mio-segment-track": "rgba(0, 0, 0, 0.26)",
  "--mio-segment-active":
    "color-mix(in srgb, var(--mio-surface-elevated) 92%, rgba(255, 255, 255, 0.06))",
  "--mio-hover-fill": "rgba(255, 255, 255, 0.055)",
  "--mio-hover-fill-strong": "rgba(255, 255, 255, 0.095)",
  "--mio-nav-guide": "color-mix(in srgb, var(--mio-border) 78%, rgba(255, 255, 255, 0.14))",
  "--mio-nav-active-bg":
    "color-mix(in srgb, var(--mio-surface-elevated) 94%, rgba(255, 255, 255, 0.08))",
  "--mio-nav-active-border": "rgba(255, 255, 255, 0.09)",
  "--mio-shadow-card": "0 1px 2px rgba(0, 0, 0, 0.26), 0 8px 24px -10px rgba(0, 0, 0, 0.42)",
  "--mio-shadow-float": "0 4px 12px rgba(0, 0, 0, 0.36), 0 20px 48px -12px rgba(0, 0, 0, 0.65)",
  "--mio-shadow-pill": "0 2px 10px -2px rgba(0, 0, 0, 0.28)",
  "--mio-shadow-control": "inset 0 1px 0 rgba(255, 255, 255, 0.065), 0 1px 3px rgba(0, 0, 0, 0.14)",
  "--mio-shadow-icon": "inset 0 1px 0 rgba(255, 255, 255, 0.065), 0 1px 4px rgba(0, 0, 0, 0.08)",
  "--mio-surface-opaque-float-shadow":
    "inset 0 1px 0 rgba(255, 255, 255, 0.065), 0 4px 12px rgba(0, 0, 0, 0.36), 0 20px 48px -12px rgba(0, 0, 0, 0.65)",
  "--mio-surface-opaque-pill-shadow":
    "inset 0 1px 0 rgba(255, 255, 255, 0.065), 0 2px 10px -2px rgba(0, 0, 0, 0.28)",
  "--mio-shadow-nav-parent":
    "inset 0 1px 0 rgba(255, 255, 255, 0.16), 0 6px 18px -6px rgba(0, 0, 0, 0.52)",
  "--mio-shadow-nav-child":
    "inset 0 1px 0 rgba(255, 255, 255, 0.08), 0 2px 8px -2px rgba(0, 0, 0, 0.42)",
  "--mio-canvas-bg":
    "radial-gradient(760px 440px at 80% 42%, color-mix(in srgb, var(--mio-accent) 7%, transparent), transparent 66%), radial-gradient(680px 420px at 16% 108%, color-mix(in srgb, var(--mio-accent-soft) 14%, transparent), transparent 64%), var(--mio-bg)",
  "--mio-surface-opaque-bg": "var(--mio-surface-elevated)",
  "--mio-surface-opaque-border": "color-mix(in srgb, var(--mio-outline) 38%, var(--mio-border))",
  "--mio-lock-capsule-bg":
    "linear-gradient(180deg, color-mix(in srgb, var(--mio-surface) 52%, transparent) 0%, color-mix(in srgb, var(--mio-surface) 30%, transparent) 52%, color-mix(in srgb, var(--mio-surface) 48%, transparent) 100%)",
  "--mio-lock-capsule-border": "color-mix(in srgb, var(--mio-border) 64%, transparent)",
  "--mio-lock-capsule-shadow":
    "inset 0 1px 0.5px color-mix(in srgb, var(--mio-text) 14%, transparent), 0 28px 68px -18px rgba(0, 0, 0, 0.52), 0 8px 24px -8px rgba(0, 0, 0, 0.32)",
  "--mio-lock-modal-shadow":
    "inset 0 1px 0 color-mix(in srgb, var(--mio-text) 12%, transparent), 0 28px 68px -16px rgba(0, 0, 0, 0.62)",
});
