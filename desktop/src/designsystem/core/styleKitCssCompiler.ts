import type {
  StyleKitControls,
  StyleKitIcons,
  StyleKitRadii,
  StyleKitSpacing,
  StyleKitTypography,
  StylePack,
} from "./stylePack";
import {
  assertValidStylePackDefinition,
  isSafeStyleKitCssValue,
} from "./stylePackValidation";

export { isSafeStyleKitCssValue };

const TYPOGRAPHY_KEYS: readonly (keyof StyleKitTypography)[] = [
  "2xs",
  "xs",
  "sm",
  "base",
  "md",
  "lg",
  "xl",
  "2xl",
];
const RADII_KEYS: readonly (keyof StyleKitRadii)[] = ["xs", "sm", "md", "lg", "xl", "pill"];
const SPACING_KEYS: readonly (keyof StyleKitSpacing)[] = [
  "2xs",
  "xs",
  "sm",
  "md",
  "compact",
  "base",
  "lg",
  "xl",
  "2xl",
];
const ICON_KEYS: readonly (keyof StyleKitIcons)[] = ["xs", "sm", "md", "lg", "xl"];
const CONTROL_KEYS: readonly (keyof StyleKitControls)[] = ["xs", "sm", "md", "lg"];

function escapeCssDoubleQuotedAttr(raw: string): string {
  let out = "";
  for (let i = 0; i < raw.length; i++) {
    const ch = raw[i];
    const code = raw.charCodeAt(i);
    if (ch === "\\" || ch === '"') {
      out += `\\${ch}`;
    } else if (code <= 0x1f || code === 0x7f) {
      out += `\\${code.toString(16)} `;
    } else {
      out += ch;
    }
  }
  return out;
}

function formatDeclEntries(entries: Iterable<[string, string]>): string[] {
  const lines: string[] = [];
  for (const [pin, val] of entries) {
    lines.push(`  ${pin}: ${val.trim()};`);
  }
  return lines;
}

/**
 * 纯函数将经 Fail-Closed 强校验的 `StylePack` 编译为明暗双态 CSS 规则表：
 * - 任何非法 ID、非有限数值、负时长、恶意 CSS 引脚或缺失 121 项必备引脚一律立即抛 `StylePackValidationError`；
 * - 零 L2A 隐式中性引脚合并：严格仅从 `pack.controlPins`、`pack.lightPins`、`pack.darkPins` 编译输出。
 */
export function buildStyleKitCssRule(pack: StylePack): string {
  assertValidStylePackDefinition(pack);

  const escapedId = escapeCssDoubleQuotedAttr(pack.id);
  const {
    density,
    radii,
    spacing,
    icons,
    controls,
    overlays,
    borders,
    baselines,
    typography,
    motion,
  } = pack.tokens;
  const { topBarHeightPx, frameOuterRadiusPx } = pack.chromeMeta;
  const isInstantMotion = motion.paradigm === "instant";

  const fastMs = isInstantMotion ? 0 : Math.round(motion.fastMs);
  const normalMs = isInstantMotion ? 0 : Math.round(motion.normalMs);
  const slowMs = isInstantMotion ? 0 : Math.round(motion.slowMs);
  const pressMs = isInstantMotion ? 0 : Math.round(motion.pressDurationMs);
  const viewFadeMs = isInstantMotion ? 0 : Math.round(motion.viewFadeDurationMs);
  const colorTransMs = isInstantMotion ? 0 : Math.round(motion.colorTransitionMs);

  const baseDecls = new Map<string, string>();
  baseDecls.set("--mio-density", String(density));
  baseDecls.set("--mio-top-bar-inset", `${topBarHeightPx}px`);
  baseDecls.set("--mio-frame-outer-radius", `${frameOuterRadiusPx}px`);

  for (const k of TYPOGRAPHY_KEYS) {
    baseDecls.set(`--mio-text-${k}`, `${typography.scale[k]}px`);
  }
  for (const k of RADII_KEYS) {
    baseDecls.set(`--mio-radius-${k}`, `${radii[k]}px`);
  }
  for (const k of SPACING_KEYS) {
    baseDecls.set(`--mio-space-${k}`, `calc(${spacing[k]}px * var(--mio-density))`);
  }
  for (const k of ICON_KEYS) {
    baseDecls.set(`--mio-icon-${k}`, `${icons[k]}px`);
  }
  for (const k of CONTROL_KEYS) {
    baseDecls.set(`--mio-control-h-${k}`, `${controls[k]}px`);
  }

  baseDecls.set("--mio-dialog-ideal-sm", `${overlays.dialogIdealSm}px`);
  baseDecls.set("--mio-dialog-ideal-md", `${overlays.dialogIdealMd}px`);
  baseDecls.set("--mio-dialog-ideal-lg", `${overlays.dialogIdealLg}px`);
  baseDecls.set("--mio-dialog-ideal-max-h", `${overlays.dialogIdealMaxH}px`);
  baseDecls.set("--mio-popover-ideal-sm", `${overlays.popoverIdealSm}px`);
  baseDecls.set("--mio-popover-ideal-md", `${overlays.popoverIdealMd}px`);
  baseDecls.set("--mio-popover-ideal-lg", `${overlays.popoverIdealLg}px`);
  baseDecls.set("--mio-popover-ideal-max-h", `${overlays.popoverIdealMaxH}px`);
  baseDecls.set("--mio-border-hairline", `${borders.hairline}px`);
  baseDecls.set("--mio-border-strong", `${borders.strong}px`);
  baseDecls.set("--mio-touch-min", `${baselines.touchTargetMinPx}px`);
  baseDecls.set(
    "--mio-dialog-min-w",
    `min(calc(100vw - var(--mio-space-2xl)), ${baselines.dialogMinWidthPx}px)`,
  );
  baseDecls.set("--mio-page-side-inset", `${baselines.pageSideInsetPx}px`);
  baseDecls.set("--mio-anchor-gap", `${baselines.anchorGapPx}px`);
  baseDecls.set("--mio-viewport-edge-gap", `${baselines.viewportEdgeGapPx}px`);
  baseDecls.set("--mio-avatar-size", `${baselines.avatarSizePx}px`);
  baseDecls.set("--mio-chat-avatar-size", `${baselines.chatAvatarSizePx}px`);
  baseDecls.set("--mio-ease-out", motion.easeOut.trim());
  baseDecls.set("--mio-motion-fast", `${fastMs}ms`);
  baseDecls.set("--mio-motion-normal", `${normalMs}ms`);
  baseDecls.set("--mio-motion-slow", `${slowMs}ms`);
  baseDecls.set("--mio-press-duration", `${pressMs}ms`);
  baseDecls.set("--mio-press-scale", String(motion.pressScale));
  baseDecls.set("--mio-view-fade-duration", `${viewFadeMs}ms`);
  baseDecls.set("--mio-font-ui", typography.fontFamily.trim());
  baseDecls.set("--mio-font-mono", typography.monoFontFamily.trim());
  baseDecls.set("--mio-color-transition-duration", `${colorTransMs}ms`);

  for (const [pin, val] of Object.entries(pack.controlPins)) {
    baseDecls.set(pin, val.trim());
  }

  const lightDecls = new Map<string, string>();
  for (const [pin, val] of Object.entries(pack.lightPins)) {
    lightDecls.set(pin, val.trim());
  }

  const darkDecls = new Map<string, string>();
  for (const [pin, val] of Object.entries(pack.darkPins)) {
    darkDecls.set(pin, val.trim());
  }

  const blocks: string[] = [
    `:root[data-style-kit="${escapedId}"] {\n${formatDeclEntries(baseDecls).join("\n")}\n}`,
  ];
  if (lightDecls.size > 0) {
    blocks.push(
      `:root[data-style-kit="${escapedId}"][data-mode="light"] {\n${formatDeclEntries(lightDecls).join("\n")}\n}`,
    );
  }
  if (darkDecls.size > 0) {
    blocks.push(
      `:root[data-style-kit="${escapedId}"][data-mode="dark"] {\n${formatDeclEntries(darkDecls).join("\n")}\n}`,
    );
  }

  return blocks.join("\n\n");
}
