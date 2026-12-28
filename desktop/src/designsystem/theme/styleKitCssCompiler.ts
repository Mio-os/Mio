import type {
  StyleKitControls,
  StyleKitDefinition,
  StyleKitIcons,
  StyleKitRadii,
  StyleKitSpacing,
  StyleKitTypography,
} from "./styleKits";
import type { CssPinMap, StylePack } from "./stylePack";

export type StyleKitCssInput = StyleKitDefinition | StylePack;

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

const SAFE_CUSTOM_PROP_NAME_RE = /^--mio-[a-z0-9-]+$/i;
const DEFAULT_EASE_OUT = "cubic-bezier(0.22, 1, 0.36, 1)";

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

/**
 * 校验用户自定义/导入 `StyleKitDefinition` / `StylePack` 中的 CSS 变量值安全性：
 * 严禁声明分隔符、规则块大括号、换行控制符、注释逃逸、外部资源加载 (`url(` / `@import`) 或未闭合引号/括号。
 */
export function isSafeStyleKitCssValue(raw: unknown): raw is string {
  if (typeof raw !== "string") return false;
  if (/[\x00-\x08\x0a-\x1f\x7f]/.test(raw)) return false;
  const trimmed = raw.trim();
  if (trimmed.length === 0 || trimmed.length > 512) return false;
  if (/[;{}\\]/.test(trimmed)) return false;
  if (trimmed.includes("/*") || trimmed.includes("*/")) return false;
  if (/@import\b|(?:url|image-set|expression)\s*\(|\bsrc\s*\(|<\/style/i.test(trimmed)) {
    return false;
  }

  let parenDepth = 0;
  let quote = "";
  for (let i = 0; i < trimmed.length; i++) {
    const ch = trimmed[i];
    if (quote) {
      if (ch === quote) quote = "";
      continue;
    }
    if (ch === '"' || ch === "'") {
      quote = ch;
    } else if (ch === "(") {
      parenDepth++;
    } else if (ch === ")") {
      parenDepth--;
      if (parenDepth < 0) return false;
    }
  }
  return !quote && parenDepth === 0;
}

function finiteOr(value: unknown, fallback: number): number {
  return typeof value === "number" && Number.isFinite(value) ? value : fallback;
}

function isStylePackInput(input: StyleKitCssInput): input is StylePack {
  return "tokens" in input && "chromeMeta" in input;
}

function compileSafePins(pins: CssPinMap | Readonly<Record<string, string>> | undefined): string[] {
  if (!pins) return [];
  const lines: string[] = [];
  for (const [pin, val] of Object.entries(pins)) {
    if (SAFE_CUSTOM_PROP_NAME_RE.test(pin) && isSafeStyleKitCssValue(val)) {
      lines.push(`  ${pin}: ${val.trim()};`);
    }
  }
  return lines;
}

/**
 * 纯函数将 `StyleKitDefinition` 或开放式 `StylePack` 声明的几何、动效、字体及经安全校验的
 * `controlPins` / `lightPins` / `darkPins` 编译为明暗双态 CSS 规则表：
 * - `:root[data-style-kit="<id>"] { ... }`（公共几何/动效/字体/引脚）
 * - `:root[data-style-kit="<id>"][data-mode="light"] { ... }`（若声明合法 `lightPins`）
 * - `:root[data-style-kit="<id>"][data-mode="dark"] { ... }`（若声明合法 `darkPins`）
 */
export function buildStyleKitCssRule(input: StyleKitCssInput): string {
  const escapedId = escapeCssDoubleQuotedAttr(input.id);

  let density: number;
  let topBarHeightPx: number;
  let frameOuterRadiusPx: number;
  let typography: StyleKitTypography;
  let radii: StyleKitRadii;
  let spacing: StyleKitSpacing;
  let icons: StyleKitIcons;
  let controls: StyleKitControls;
  let overlays: StyleKitDefinition["overlays"];
  let borders: StyleKitDefinition["borders"];
  let motion: StyleKitDefinition["motion"];
  let packMeta: {
    fontFamily: string;
    monoFontFamily: string;
    colorTransitionMs: number;
    suspendColorTransition: boolean;
    isInstantMotion: boolean;
  } | null = null;

  if (isStylePackInput(input)) {
    density = input.tokens.density;
    topBarHeightPx = input.chromeMeta.topBarHeightPx;
    frameOuterRadiusPx = input.chromeMeta.frameOuterRadiusPx;
    typography = input.tokens.typography.scale;
    radii = input.tokens.radii;
    spacing = input.tokens.spacing;
    icons = input.tokens.icons;
    controls = input.tokens.controls;
    overlays = input.tokens.overlays;
    borders = input.tokens.borders;
    motion = input.tokens.motion;
    packMeta = {
      fontFamily: input.tokens.typography.fontFamily,
      monoFontFamily: input.tokens.typography.monoFontFamily,
      colorTransitionMs: input.tokens.motion.colorTransitionMs,
      suspendColorTransition: input.suspensions.suspendColorTransition,
      isInstantMotion: input.tokens.motion.paradigm === "instant",
    };
  } else {
    density = input.density;
    topBarHeightPx = input.chrome.topBarHeightPx;
    frameOuterRadiusPx = input.chrome.frameOuterRadiusPx;
    typography = input.typography;
    radii = input.radii;
    spacing = input.spacing;
    icons = input.icons;
    controls = input.controls;
    overlays = input.overlays;
    borders = input.borders;
    motion = input.motion;
  }

  const lines: string[] = [
    `  --mio-density: ${finiteOr(density, 1)};`,
    `  --mio-top-bar-inset: ${finiteOr(topBarHeightPx, 52)}px;`,
    `  --mio-frame-outer-radius: ${finiteOr(frameOuterRadiusPx, 16)}px;`,
  ];
  for (const k of TYPOGRAPHY_KEYS) {
    const v = typography[k];
    if (typeof v === "number" && Number.isFinite(v)) {
      lines.push(`  --mio-text-${k}: ${v}px;`);
    }
  }
  for (const k of RADII_KEYS) {
    const v = radii[k];
    if (typeof v === "number" && Number.isFinite(v)) {
      lines.push(`  --mio-radius-${k}: ${v}px;`);
    }
  }
  for (const k of SPACING_KEYS) {
    const v = spacing[k];
    if (typeof v === "number" && Number.isFinite(v)) {
      lines.push(`  --mio-space-${k}: calc(${v}px * var(--mio-density));`);
    }
  }
  for (const k of ICON_KEYS) {
    const v = icons[k];
    if (typeof v === "number" && Number.isFinite(v)) {
      lines.push(`  --mio-icon-${k}: ${v}px;`);
    }
  }
  for (const k of CONTROL_KEYS) {
    const v = controls[k];
    if (typeof v === "number" && Number.isFinite(v)) {
      lines.push(`  --mio-control-h-${k}: ${v}px;`);
    }
  }

  const safeEaseOut = isSafeStyleKitCssValue(motion.easeOut)
    ? motion.easeOut.trim()
    : DEFAULT_EASE_OUT;

  const isInstantMotion = Boolean(packMeta?.isInstantMotion);

  lines.push(
    `  --mio-dialog-ideal-sm: ${finiteOr(overlays.dialogIdealSm, 400)}px;`,
    `  --mio-dialog-ideal-md: ${finiteOr(overlays.dialogIdealMd, 480)}px;`,
    `  --mio-dialog-ideal-lg: ${finiteOr(overlays.dialogIdealLg, 640)}px;`,
    `  --mio-dialog-ideal-max-h: ${finiteOr(overlays.dialogIdealMaxH, 720)}px;`,
    `  --mio-popover-ideal-sm: ${finiteOr(overlays.popoverIdealSm, 240)}px;`,
    `  --mio-popover-ideal-md: ${finiteOr(overlays.popoverIdealMd, 280)}px;`,
    `  --mio-popover-ideal-lg: ${finiteOr(overlays.popoverIdealLg, 340)}px;`,
    `  --mio-popover-ideal-max-h: ${finiteOr(overlays.popoverIdealMaxH, 420)}px;`,
    `  --mio-border-hairline: ${finiteOr(borders.hairline, 1)}px;`,
    `  --mio-border-strong: ${finiteOr(borders.strong, 2)}px;`,
    `  --mio-ease-out: ${safeEaseOut};`,
    `  --mio-press-duration: ${isInstantMotion ? 0 : finiteOr(motion.pressDurationMs, 140)}ms;`,
    `  --mio-press-scale: ${finiteOr(motion.pressScale, 0.985)};`,
    `  --mio-view-fade-duration: ${isInstantMotion ? 0 : finiteOr(motion.viewFadeDurationMs, 160)}ms;`,
  );

  if (packMeta) {
    if (isSafeStyleKitCssValue(packMeta.fontFamily)) {
      lines.push(`  --mio-font-ui: ${packMeta.fontFamily.trim()};`);
    }
    if (isSafeStyleKitCssValue(packMeta.monoFontFamily)) {
      lines.push(`  --mio-font-mono: ${packMeta.monoFontFamily.trim()};`);
    }
    const colorTransMs =
      packMeta.suspendColorTransition || packMeta.isInstantMotion
        ? 0
        : Math.max(0, Math.round(finiteOr(packMeta.colorTransitionMs, 220)));
    lines.push(`  --mio-color-transition-duration: ${colorTransMs}ms;`);
  }

  lines.push(...compileSafePins(input.controlPins));

  const blocks: string[] = [`:root[data-style-kit="${escapedId}"] {\n${lines.join("\n")}\n}`];

  const lightLines = compileSafePins(input.lightPins);
  if (lightLines.length > 0) {
    blocks.push(
      `:root[data-style-kit="${escapedId}"][data-mode="light"] {\n${lightLines.join("\n")}\n}`,
    );
  }

  const darkLines = compileSafePins(input.darkPins);
  if (darkLines.length > 0) {
    blocks.push(
      `:root[data-style-kit="${escapedId}"][data-mode="dark"] {\n${darkLines.join("\n")}\n}`,
    );
  }

  return blocks.join("\n\n");
}
