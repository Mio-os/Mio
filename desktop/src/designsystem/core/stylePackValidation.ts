import {
  CODE_HIGHLIGHT_KEYS,
  INK_SLOTS,
  type BaseFlowColors,
} from "./colorCatalog";
import { COLOR_POLICIES, type ResolvedStyleColors, type StylePack } from "./stylePack";
import { SURFACE_SLOTS } from "./surfaceEngine";

/**
 * 开放式 StylePack Fail-Closed 强校验器（供注册表、CSS 编译器、DOM 派发器与 v1 外部载荷校验器共享）：
 * 任何缺失字段、非法 ID、非有限数值或 CSS 注入载荷均整包拒载，绝不做静默替换或默认填补。
 */

export interface StylePackValidationIssue {
  readonly path: string;
  readonly code: string;
  readonly message: string;
}

export class StylePackValidationError extends Error {
  readonly issues: readonly StylePackValidationIssue[];

  constructor(message: string, issues: readonly StylePackValidationIssue[]) {
    super(
      `${message}: ${issues.map((i) => `${i.path} (${i.code}: ${i.message})`).join("; ")}`,
    );
    this.name = "StylePackValidationError";
    this.issues = Object.freeze([...issues]);
  }
}

export const SAFE_PACK_VAR_NAME_RE = /^--mio-(?:pack|neu|lg)-[a-z0-9-]+$/i;
export const SAFE_PIN_NAME_RE = /^--mio-[a-z0-9-]+$/i;
const FORBIDDEN_KEYS = new Set(["__proto__", "constructor", "prototype"]);
const RESERVED_STYLE_IDS = new Set(["mio_classic"]);

const VALID_PARADIGMS = new Set(["smooth", "expressive", "stepped", "instant"]);
const VALID_PRESS_FEEDBACK = new Set(["scale", "flip_inset", "hard_offset", "invert_flash", "none"]);
const VALID_POPOVER_TRANSITIONS = new Set(["morph_spring", "fade", "instant"]);
const VALID_CORNER_CURVES = new Set(["circular", "squircle"]);
const VALID_GROUP_CARD_VARIANTS = new Set(["split", "single_etched", "single_hairline_inset"]);
const VALID_CANVAS_MODES = new Set(["ambient", "grain", "solid", "monolith"]);

const REQUIRED_SCALAR_COLOR_KEY_MAP: Readonly<
  Record<Exclude<keyof ResolvedStyleColors, "flow" | "ink" | "codeHighlight" | "packVars">, true>
> = Object.freeze({
  bg: true, surface: true, surfaceLow: true, surfaceContainer: true, surfaceElevated: true,
  border: true, outline: true, text: true, textMuted: true,
  accent: true, accentFg: true, accentSoft: true, accentSoftFg: true,
  userBubble: true, userBubbleFg: true, assistantBubble: true,
  danger: true, dangerFg: true, dangerSoft: true, success: true,
  scrim: true, ambientGradientScrim: true, ambientImageScrim: true,
  switchThumb: true, swatchRing: true, swatchInkFg: true, previewScrim: true, folderTrough: true,
});

export const REQUIRED_SCALAR_COLOR_KEYS: readonly Exclude<
  keyof ResolvedStyleColors,
  "flow" | "ink" | "codeHighlight" | "packVars"
>[] = Object.freeze(
  Object.keys(REQUIRED_SCALAR_COLOR_KEY_MAP) as Exclude<
    keyof ResolvedStyleColors,
    "flow" | "ink" | "codeHighlight" | "packVars"
  >[],
);

const REQUIRED_FLOW_COLOR_KEY_MAP: Readonly<Record<keyof BaseFlowColors, true>> = Object.freeze({
  active: true,
  wait: true,
  thinking: true,
  subagent: true,
  pinActiveShadow: true,
});

export const REQUIRED_FLOW_COLOR_KEYS: readonly (keyof BaseFlowColors)[] = Object.freeze(
  Object.keys(REQUIRED_FLOW_COLOR_KEY_MAP) as (keyof BaseFlowColors)[],
);

const TYPOGRAPHY_KEYS = ["2xs", "xs", "sm", "base", "md", "lg", "xl", "2xl"] as const;
const RADII_KEYS = ["xs", "sm", "md", "lg", "xl", "pill"] as const;
const SPACING_KEYS = ["2xs", "xs", "sm", "md", "compact", "base", "lg", "xl", "2xl"] as const;
const ICON_KEYS = ["xs", "sm", "md", "lg", "xl"] as const;
const CONTROL_KEYS = ["xs", "sm", "md", "lg"] as const;
const OVERLAY_KEYS = [
  "dialogIdealSm", "dialogIdealMd", "dialogIdealLg", "dialogIdealMaxH",
  "popoverIdealSm", "popoverIdealMd", "popoverIdealLg", "popoverIdealMaxH",
] as const;
const SUSPENSION_KEYS = [
  "suspendWallpaper", "suspendInkPack", "suspendAvatarSurge",
  "suspendMessageBubble", "suspendColorTransition",
] as const;

const SAFE_STYLE_KIT_ID_RE = /^[a-zA-Z0-9][a-zA-Z0-9._-]{0,127}$/;

/** 唯一权威风格包 ID 严格安全标识符白名单：仅允许 `[a-zA-Z0-9][a-zA-Z0-9._-]{0,127}`，同时拦截保留 ID 与原型污染键。 */
export function isSyntacticallySafeStyleKitId(raw: unknown): raw is string {
  if (typeof raw !== "string") return false;
  if (!SAFE_STYLE_KIT_ID_RE.test(raw)) return false;
  return !FORBIDDEN_KEYS.has(raw) && !RESERVED_STYLE_IDS.has(raw);
}

/** 校验 CSS 变量值安全性：严禁分号、大括号、反斜杠、控制符、注释逃逸、外部资源加载与未闭合引号/括号。 */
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

function isPlainObject(v: unknown): v is Record<string, unknown> {
  return Boolean(v && typeof v === "object" && !Array.isArray(v));
}

function pushFinite(
  issues: StylePackValidationIssue[],
  value: unknown,
  path: string,
  opts: { min?: number; max?: number; gtZero?: boolean } = {},
): void {
  if (typeof value !== "number" || !Number.isFinite(value)) {
    issues.push({ path, code: "INVALID_NUMBER", message: "must be a finite number" });
    return;
  }
  if (opts.gtZero && value <= 0) {
    issues.push({ path, code: "OUT_OF_RANGE", message: "must be greater than 0" });
    return;
  }
  if (opts.min !== undefined && value < opts.min) {
    issues.push({ path, code: "OUT_OF_RANGE", message: `must be >= ${opts.min}` });
  }
  if (opts.max !== undefined && value > opts.max) {
    issues.push({ path, code: "OUT_OF_RANGE", message: `must be <= ${opts.max}` });
  }
}

function pushSafeCss(
  issues: StylePackValidationIssue[],
  value: unknown,
  path: string,
): void {
  if (!isSafeStyleKitCssValue(value)) {
    issues.push({
      path,
      code: "UNSAFE_CSS_VALUE",
      message: "must be a non-empty safe CSS value",
    });
  }
}

export function validatePinMap(
  pins: unknown,
  path: string,
  keyPattern: RegExp,
  issues: StylePackValidationIssue[],
): void {
  if (pins === undefined) return;
  if (!isPlainObject(pins)) {
    issues.push({ path, code: "INVALID_TYPE", message: "must be an object map" });
    return;
  }
  for (const [key, val] of Object.entries(pins)) {
    const entryPath = `${path}.${key}`;
    if (FORBIDDEN_KEYS.has(key) || !keyPattern.test(key)) {
      issues.push({
        path: entryPath,
        code: "INVALID_PIN_NAME",
        message: `CSS custom property name "${key}" is forbidden or outside allowed namespace`,
      });
    }
    pushSafeCss(issues, val, entryPath);
  }
}

export function validateStylePackTokensAndMeta(
  raw: Record<string, unknown>,
  issues: StylePackValidationIssue[],
): void {
  if (!isSyntacticallySafeStyleKitId(raw.id)) {
    issues.push({ path: "id", code: "INVALID_ID", message: "invalid or forbidden StylePack id" });
  }
  if (typeof raw.label !== "string" || raw.label.trim().length === 0) {
    issues.push({ path: "label", code: "MISSING_FIELD", message: "label must be a non-empty string" });
  }
  if (typeof raw.description !== "string" || raw.description.trim().length === 0) {
    issues.push({
      path: "description",
      code: "MISSING_FIELD",
      message: "description must be a non-empty string",
    });
  }
  if (typeof raw.colorPolicy !== "string" || !COLOR_POLICIES.includes(raw.colorPolicy as never)) {
    issues.push({
      path: "colorPolicy",
      code: "INVALID_COLOR_POLICY",
      message: `colorPolicy must be one of ${COLOR_POLICIES.join(", ")}`,
    });
  }

  if (!isPlainObject(raw.suspensions)) {
    issues.push({ path: "suspensions", code: "MISSING_FIELD", message: "suspensions object required" });
  } else {
    for (const key of SUSPENSION_KEYS) {
      if (typeof raw.suspensions[key] !== "boolean") {
        issues.push({
          path: `suspensions.${key}`,
          code: "INVALID_TYPE",
          message: "must be a boolean",
        });
      }
    }
  }

  if (!isPlainObject(raw.chromeMeta)) {
    issues.push({ path: "chromeMeta", code: "MISSING_FIELD", message: "chromeMeta object required" });
  } else {
    pushFinite(issues, raw.chromeMeta.topBarHeightPx, "chromeMeta.topBarHeightPx", { min: 0 });
    pushFinite(issues, raw.chromeMeta.frameOuterRadiusPx, "chromeMeta.frameOuterRadiusPx", {
      min: 0,
    });
    if (typeof raw.chromeMeta.bleedsLiveContent !== "boolean") {
      issues.push({
        path: "chromeMeta.bleedsLiveContent",
        code: "INVALID_TYPE",
        message: "must be a boolean",
      });
    }
  }

  if (!isPlainObject(raw.tokens)) {
    issues.push({ path: "tokens", code: "MISSING_FIELD", message: "tokens object required" });
  } else {
    const tokens = raw.tokens;
    pushFinite(issues, tokens.density, "tokens.density", { gtZero: true });

    const checkNumberGroup = (
      obj: unknown,
      keys: readonly string[],
      prefix: string,
      opts: { min?: number; gtZero?: boolean },
    ) => {
      if (!isPlainObject(obj)) {
        issues.push({ path: prefix, code: "MISSING_FIELD", message: `${prefix} object required` });
        return;
      }
      for (const k of keys) pushFinite(issues, obj[k], `${prefix}.${k}`, opts);
    };

    checkNumberGroup(tokens.radii, RADII_KEYS, "tokens.radii", { min: 0 });
    checkNumberGroup(tokens.spacing, SPACING_KEYS, "tokens.spacing", { min: 0 });
    checkNumberGroup(tokens.icons, ICON_KEYS, "tokens.icons", { gtZero: true });
    checkNumberGroup(tokens.controls, CONTROL_KEYS, "tokens.controls", { gtZero: true });
    checkNumberGroup(tokens.overlays, OVERLAY_KEYS, "tokens.overlays", { gtZero: true });
    checkNumberGroup(tokens.borders, ["hairline", "strong"], "tokens.borders", { min: 0 });

    if (!isPlainObject(tokens.typography)) {
      issues.push({
        path: "tokens.typography",
        code: "MISSING_FIELD",
        message: "tokens.typography required",
      });
    } else {
      pushSafeCss(issues, tokens.typography.fontFamily, "tokens.typography.fontFamily");
      pushSafeCss(issues, tokens.typography.monoFontFamily, "tokens.typography.monoFontFamily");
      checkNumberGroup(tokens.typography.scale, TYPOGRAPHY_KEYS, "tokens.typography.scale", {
        gtZero: true,
      });
    }

    if (!isPlainObject(tokens.motion)) {
      issues.push({ path: "tokens.motion", code: "MISSING_FIELD", message: "tokens.motion required" });
    } else {
      const m = tokens.motion;
      if (typeof m.paradigm !== "string" || !VALID_PARADIGMS.has(m.paradigm)) {
        issues.push({ path: "tokens.motion.paradigm", code: "INVALID_ENUM", message: "invalid motion paradigm" });
      }
      if (typeof m.pressFeedback !== "string" || !VALID_PRESS_FEEDBACK.has(m.pressFeedback)) {
        issues.push({ path: "tokens.motion.pressFeedback", code: "INVALID_ENUM", message: "invalid pressFeedback" });
      }
      if (typeof m.popoverTransition !== "string" || !VALID_POPOVER_TRANSITIONS.has(m.popoverTransition)) {
        issues.push({ path: "tokens.motion.popoverTransition", code: "INVALID_ENUM", message: "invalid popoverTransition" });
      }
      pushSafeCss(issues, m.easeOut, "tokens.motion.easeOut");
      pushFinite(issues, m.colorTransitionMs, "tokens.motion.colorTransitionMs", { min: 0 });
      pushFinite(issues, m.pressDurationMs, "tokens.motion.pressDurationMs", { min: 0 });
      pushFinite(issues, m.pressScale, "tokens.motion.pressScale", { gtZero: true });
      pushFinite(issues, m.viewFadeDurationMs, "tokens.motion.viewFadeDurationMs", { min: 0 });
      pushFinite(issues, m.fastMs, "tokens.motion.fastMs", { min: 0 });
      pushFinite(issues, m.normalMs, "tokens.motion.normalMs", { min: 0 });
      pushFinite(issues, m.slowMs, "tokens.motion.slowMs", { min: 0 });
    }

    if (typeof tokens.cornerCurve !== "string" || !VALID_CORNER_CURVES.has(tokens.cornerCurve)) {
      issues.push({ path: "tokens.cornerCurve", code: "INVALID_ENUM", message: "invalid cornerCurve" });
    }
    if (
      typeof tokens.groupCardVariant !== "string" ||
      !VALID_GROUP_CARD_VARIANTS.has(tokens.groupCardVariant)
    ) {
      issues.push({
        path: "tokens.groupCardVariant",
        code: "INVALID_ENUM",
        message: "invalid groupCardVariant",
      });
    }
  }

  validatePinMap(raw.controlPins, "controlPins", SAFE_PIN_NAME_RE, issues);
  validatePinMap(raw.lightPins, "lightPins", SAFE_PIN_NAME_RE, issues);
  validatePinMap(raw.darkPins, "darkPins", SAFE_PIN_NAME_RE, issues);
}

function validateTuningSchema(
  schema: unknown,
  issues: StylePackValidationIssue[],
): void {
  if (!Array.isArray(schema)) {
    issues.push({ path: "tuningSchema", code: "INVALID_TYPE", message: "tuningSchema must be an array" });
    return;
  }
  const seenKeys = new Set<string>();
  for (let i = 0; i < schema.length; i++) {
    const entry = schema[i];
    const p = `tuningSchema[${i}]`;
    if (!isPlainObject(entry)) {
      issues.push({ path: p, code: "INVALID_TYPE", message: "tuning param must be an object" });
      continue;
    }
    if (typeof entry.key !== "string" || entry.key.trim().length === 0 || FORBIDDEN_KEYS.has(entry.key)) {
      issues.push({ path: `${p}.key`, code: "INVALID_KEY", message: "invalid or forbidden tuning key" });
    } else if (seenKeys.has(entry.key)) {
      issues.push({ path: `${p}.key`, code: "DUPLICATE_KEY", message: `duplicate tuning key "${entry.key}"` });
    } else {
      seenKeys.add(entry.key);
    }
    if (typeof entry.label !== "string" || entry.label.trim().length === 0) {
      issues.push({ path: `${p}.label`, code: "MISSING_FIELD", message: "tuning label must be non-empty" });
    }
    if (entry.kind === "float_range") {
      pushFinite(issues, entry.min, `${p}.min`);
      pushFinite(issues, entry.max, `${p}.max`);
      pushFinite(issues, entry.step, `${p}.step`, { gtZero: true });
      pushFinite(issues, entry.defaultValue, `${p}.defaultValue`);
      if (
        typeof entry.min === "number" &&
        typeof entry.max === "number" &&
        Number.isFinite(entry.min) &&
        Number.isFinite(entry.max) &&
        entry.min > entry.max
      ) {
        issues.push({ path: `${p}.min`, code: "OUT_OF_RANGE", message: "min must be <= max" });
      }
    } else if (entry.kind === "boolean") {
      if (typeof entry.defaultValue !== "boolean") {
        issues.push({ path: `${p}.defaultValue`, code: "INVALID_TYPE", message: "boolean defaultValue required" });
      }
    } else if (entry.kind === "enum") {
      if (!Array.isArray(entry.options) || entry.options.length === 0) {
        issues.push({ path: `${p}.options`, code: "MISSING_FIELD", message: "enum options must be non-empty" });
      } else {
        const optionVals = new Set<string>();
        for (let j = 0; j < entry.options.length; j++) {
          const opt = entry.options[j];
          if (
            !isPlainObject(opt) ||
            typeof opt.value !== "string" ||
            opt.value.length === 0 ||
            typeof opt.label !== "string" ||
            opt.label.trim().length === 0
          ) {
            issues.push({ path: `${p}.options[${j}]`, code: "INVALID_TYPE", message: "invalid enum option" });
          } else {
            optionVals.add(opt.value);
          }
        }
        if (typeof entry.defaultValue !== "string" || !optionVals.has(entry.defaultValue)) {
          issues.push({ path: `${p}.defaultValue`, code: "INVALID_ENUM", message: "defaultValue must match an option" });
        }
      }
    } else {
      issues.push({ path: `${p}.kind`, code: "INVALID_ENUM", message: "invalid tuning param kind" });
    }
  }
}

export function validateStylePackDefinition(pack: StylePack): readonly StylePackValidationIssue[] {
  const issues: StylePackValidationIssue[] = [];
  if (!isPlainObject(pack)) {
    return [{ path: "$", code: "INVALID_TYPE", message: "StylePack must be an object" }];
  }
  validateStylePackTokensAndMeta(pack as unknown as Record<string, unknown>, issues);
  validateTuningSchema(pack.tuningSchema, issues);
  if (typeof pack.resolveColors !== "function") {
    issues.push({ path: "resolveColors", code: "MISSING_FIELD", message: "resolveColors must be a function" });
  }
  if (typeof pack.compileSurfaces !== "function") {
    issues.push({ path: "compileSurfaces", code: "MISSING_FIELD", message: "compileSurfaces must be a function" });
  }
  if (typeof pack.PreviewCard !== "function") {
    issues.push({ path: "PreviewCard", code: "MISSING_FIELD", message: "PreviewCard must be a component" });
  }
  return issues;
}

export function validateResolvedStyleColors(
  colors: unknown,
  pathPrefix = "resolvedColors",
): readonly StylePackValidationIssue[] {
  const issues: StylePackValidationIssue[] = [];
  if (!isPlainObject(colors)) {
    return [{ path: pathPrefix, code: "INVALID_TYPE", message: "must be an object" }];
  }

  for (const key of REQUIRED_SCALAR_COLOR_KEYS) {
    pushSafeCss(issues, colors[key], `${pathPrefix}.${key}`);
  }

  if (!isPlainObject(colors.flow)) {
    issues.push({ path: `${pathPrefix}.flow`, code: "MISSING_FIELD", message: "flow color table required" });
  } else {
    for (const key of REQUIRED_FLOW_COLOR_KEYS) {
      pushSafeCss(issues, colors.flow[key], `${pathPrefix}.flow.${key}`);
    }
  }

  if (!isPlainObject(colors.ink)) {
    issues.push({ path: `${pathPrefix}.ink`, code: "MISSING_FIELD", message: "ink slot map required" });
  } else {
    for (const slot of INK_SLOTS) {
      const fill = colors.ink[slot];
      const slotPath = `${pathPrefix}.ink.${slot}`;
      if (!isPlainObject(fill)) {
        issues.push({ path: slotPath, code: "MISSING_FIELD", message: "ink fill required" });
        continue;
      }
      if (fill.kind === "solid") {
        pushSafeCss(issues, fill.color, `${slotPath}.color`);
      } else if (fill.kind === "gradient") {
        pushSafeCss(issues, fill.css, `${slotPath}.css`);
        pushSafeCss(issues, fill.fallback, `${slotPath}.fallback`);
      } else {
        issues.push({ path: `${slotPath}.kind`, code: "INVALID_ENUM", message: 'must be "solid" or "gradient"' });
      }
    }
  }

  if (!isPlainObject(colors.codeHighlight)) {
    issues.push({
      path: `${pathPrefix}.codeHighlight`,
      code: "MISSING_FIELD",
      message: "codeHighlight color table required",
    });
  } else {
    for (const key of CODE_HIGHLIGHT_KEYS) {
      pushSafeCss(issues, colors.codeHighlight[key], `${pathPrefix}.codeHighlight.${key}`);
    }
  }

  if (colors.packVars === undefined) {
    issues.push({ path: `${pathPrefix}.packVars`, code: "MISSING_FIELD", message: "packVars map required" });
  } else {
    validatePinMap(colors.packVars, `${pathPrefix}.packVars`, SAFE_PACK_VAR_NAME_RE, issues);
  }

  return issues;
}

export function validateCompiledPackSurface(
  surface: unknown,
  pathPrefix = "compiledSurface",
): readonly StylePackValidationIssue[] {
  const issues: StylePackValidationIssue[] = [];
  if (!isPlainObject(surface)) {
    return [{ path: pathPrefix, code: "INVALID_TYPE", message: "must be an object" }];
  }
  if (typeof surface.canvasMode !== "string" || !VALID_CANVAS_MODES.has(surface.canvasMode)) {
    issues.push({
      path: `${pathPrefix}.canvasMode`,
      code: "INVALID_ENUM",
      message: "invalid canvasMode",
    });
  }
  pushSafeCss(issues, surface.frameBorder, `${pathPrefix}.frameBorder`);
  if (typeof surface.userBubbleUsesAccentFill !== "boolean") {
    issues.push({
      path: `${pathPrefix}.userBubbleUsesAccentFill`,
      code: "INVALID_TYPE",
      message: "must be a boolean",
    });
  }
  if (surface.fallbackGrainOpacity !== undefined) {
    pushFinite(issues, surface.fallbackGrainOpacity, `${pathPrefix}.fallbackGrainOpacity`, {
      min: 0,
      max: 1,
    });
  }

  if (!isPlainObject(surface.slots)) {
    issues.push({ path: `${pathPrefix}.slots`, code: "MISSING_FIELD", message: "slots map required" });
    return issues;
  }

  for (const slot of SURFACE_SLOTS) {
    const spec = surface.slots[slot];
    const slotPath = `${pathPrefix}.slots.${slot}`;
    if (!isPlainObject(spec)) {
      issues.push({ path: slotPath, code: "MISSING_SLOT", message: `missing required SurfaceSlot "${slot}"` });
      continue;
    }
    pushSafeCss(issues, spec.bg, `${slotPath}.bg`);
    pushSafeCss(issues, spec.opaqueBg, `${slotPath}.opaqueBg`);
    pushSafeCss(issues, spec.border, `${slotPath}.border`);
    pushSafeCss(issues, spec.shadow, `${slotPath}.shadow`);
    pushFinite(issues, spec.blurPx, `${slotPath}.blurPx`, { min: 0 });
    if (spec.saturatePct !== undefined) {
      pushFinite(issues, spec.saturatePct, `${slotPath}.saturatePct`, { min: 0 });
    }
    pushFinite(issues, spec.grainOpacity, `${slotPath}.grainOpacity`, { min: 0, max: 1 });
    if (spec.bgImage !== undefined) {
      pushSafeCss(issues, spec.bgImage, `${slotPath}.bgImage`);
    }
  }

  return issues;
}

export function assertValidStylePackDefinition(pack: StylePack): void {
  const issues = validateStylePackDefinition(pack);
  if (issues.length > 0) {
    throw new StylePackValidationError(`Invalid StylePack "${String((pack as { id?: unknown })?.id ?? "")}"`, issues);
  }
}

export function assertValidResolvedStyleColors(
  colors: unknown,
  packId: string,
  pathPrefix = "resolvedColors",
): asserts colors is ResolvedStyleColors {
  const issues = validateResolvedStyleColors(colors, pathPrefix);
  if (issues.length > 0) {
    throw new StylePackValidationError(`Invalid ResolvedStyleColors from StylePack "${packId}"`, issues);
  }
}

export function assertValidCompiledPackSurface(
  surface: unknown,
  packId: string,
  pathPrefix = "compiledSurface",
): void {
  const issues = validateCompiledPackSurface(surface, pathPrefix);
  if (issues.length > 0) {
    throw new StylePackValidationError(`Invalid CompiledPackSurface from StylePack "${packId}"`, issues);
  }
}
