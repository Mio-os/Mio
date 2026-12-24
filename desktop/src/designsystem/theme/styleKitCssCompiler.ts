import type {
  StyleKitControls,
  StyleKitDefinition,
  StyleKitIcons,
  StyleKitRadii,
  StyleKitSpacing,
  StyleKitTypography,
} from "./styleKits";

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
 * 校验用户自定义/导入 `StyleKitDefinition` 中的 CSS 变量值安全性：
 * 严禁声明分隔符、规则块大括号、换行控制符、注释逃逸、外部资源加载 (`url(` / `@import`) 或未闭合引号/括号。
 */
export function isSafeStyleKitCssValue(raw: unknown): raw is string {
  if (typeof raw !== "string") return false;
  const trimmed = raw.trim();
  if (trimmed.length === 0 || trimmed.length > 512) return false;
  if (/[;{}\r\n\f\\]/.test(trimmed)) return false;
  if (trimmed.includes("/*") || trimmed.includes("*/")) return false;
  if (/@import\b|url\s*\(|expression\s*\(|<\/style/i.test(trimmed)) return false;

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

/**
 * 纯函数将 `StyleKitDefinition` 声明的 G1~G7 几何、密度、外壳、动效及经安全校验的 `controlPins`
 * 编译为 `:root[data-style-kit="<id>"]` 样式表规则（与内置 `kits/*.css` 槽位 1:1 同构，零内联 `root.style` 污染）。
 */
export function buildStyleKitCssRule(kit: StyleKitDefinition): string {
  const escapedId = escapeCssDoubleQuotedAttr(kit.id);
  const lines: string[] = [
    `  --mio-density: ${finiteOr(kit.density, 1)};`,
    `  --mio-top-bar-inset: ${finiteOr(kit.chrome.topBarHeightPx, 52)}px;`,
    `  --mio-frame-outer-radius: ${finiteOr(kit.chrome.frameOuterRadiusPx, 16)}px;`,
  ];
  for (const k of TYPOGRAPHY_KEYS) {
    const v = kit.typography[k];
    if (typeof v === "number" && Number.isFinite(v)) {
      lines.push(`  --mio-text-${k}: ${v}px;`);
    }
  }
  for (const k of RADII_KEYS) {
    const v = kit.radii[k];
    if (typeof v === "number" && Number.isFinite(v)) {
      lines.push(`  --mio-radius-${k}: ${v}px;`);
    }
  }
  for (const k of SPACING_KEYS) {
    const v = kit.spacing[k];
    if (typeof v === "number" && Number.isFinite(v)) {
      lines.push(`  --mio-space-${k}: calc(${v}px * var(--mio-density));`);
    }
  }
  for (const k of ICON_KEYS) {
    const v = kit.icons[k];
    if (typeof v === "number" && Number.isFinite(v)) {
      lines.push(`  --mio-icon-${k}: ${v}px;`);
    }
  }
  for (const k of CONTROL_KEYS) {
    const v = kit.controls[k];
    if (typeof v === "number" && Number.isFinite(v)) {
      lines.push(`  --mio-control-h-${k}: ${v}px;`);
    }
  }
  const safeEaseOut = isSafeStyleKitCssValue(kit.motion.easeOut)
    ? kit.motion.easeOut.trim()
    : DEFAULT_EASE_OUT;
  lines.push(
    `  --mio-dialog-ideal-sm: ${finiteOr(kit.overlays.dialogIdealSm, 400)}px;`,
    `  --mio-dialog-ideal-md: ${finiteOr(kit.overlays.dialogIdealMd, 480)}px;`,
    `  --mio-dialog-ideal-lg: ${finiteOr(kit.overlays.dialogIdealLg, 640)}px;`,
    `  --mio-dialog-ideal-max-h: ${finiteOr(kit.overlays.dialogIdealMaxH, 720)}px;`,
    `  --mio-popover-ideal-sm: ${finiteOr(kit.overlays.popoverIdealSm, 240)}px;`,
    `  --mio-popover-ideal-md: ${finiteOr(kit.overlays.popoverIdealMd, 280)}px;`,
    `  --mio-popover-ideal-lg: ${finiteOr(kit.overlays.popoverIdealLg, 340)}px;`,
    `  --mio-popover-ideal-max-h: ${finiteOr(kit.overlays.popoverIdealMaxH, 420)}px;`,
    `  --mio-border-hairline: ${finiteOr(kit.borders.hairline, 1)}px;`,
    `  --mio-border-strong: ${finiteOr(kit.borders.strong, 2)}px;`,
    `  --mio-ease-out: ${safeEaseOut};`,
    `  --mio-press-duration: ${finiteOr(kit.motion.pressDurationMs, 140)}ms;`,
    `  --mio-press-scale: ${finiteOr(kit.motion.pressScale, 0.985)};`,
    `  --mio-view-fade-duration: ${finiteOr(kit.motion.viewFadeDurationMs, 160)}ms;`,
  );
  if (kit.controlPins) {
    for (const [pin, val] of Object.entries(kit.controlPins)) {
      if (SAFE_CUSTOM_PROP_NAME_RE.test(pin) && isSafeStyleKitCssValue(val)) {
        lines.push(`  ${pin}: ${val.trim()};`);
      }
    }
  }
  return `:root[data-style-kit="${escapedId}"] {\n${lines.join("\n")}\n}`;
}
