import {
  REQUIRED_FLOW_COLOR_KEYS,
  REQUIRED_SCALAR_COLOR_KEYS,
  validateResolvedStyleColors148,
} from "./styleColorValidation";
import {
  COLOR_POLICIES,
  STYLE_CAPABILITIES,
  type ResolvedStyleColors,
  type StylePack,
} from "./stylePack";
import {
  isValidReactComponent,
  validateStylePackRenderers,
} from "./stylePackRendererValidation";
import { validateRequiredStylePackPinMaps } from "./stylePackPinValidation";
import { SURFACE_SLOTS } from "./surfaceEngine";

export { REQUIRED_FLOW_COLOR_KEYS, REQUIRED_SCALAR_COLOR_KEYS };

/**
 * 开放式 StylePack Fail-Closed 强校验器（供注册表、CSS 编译器与 DOM 派发器共享）：
 * 任何缺失字段、非法 ID、非有限数值、148 槽颜色残缺或 CSS 注入载荷均整包拒载，绝不做静默替换或默认填补。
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

const TYPOGRAPHY_KEYS = ["2xs", "xs", "sm", "base", "md", "lg", "xl", "2xl"] as const;
const RADII_KEYS = ["xs", "sm", "md", "lg", "xl", "pill"] as const;
const SPACING_KEYS = ["2xs", "xs", "sm", "md", "compact", "base", "lg", "xl", "2xl"] as const;
const ICON_KEYS = ["xs", "sm", "md", "lg", "xl"] as const;
const CONTROL_KEYS = ["xs", "sm", "md", "lg"] as const;
const VALID_TUNING_SECTIONS = new Set(["surface", "chat", "motion", "display"]);
const VALID_SURFACE_SLOT_SET = new Set<string>(SURFACE_SLOTS);
const OVERLAY_KEYS = [
  "dialogIdealSm", "dialogIdealMd", "dialogIdealLg", "dialogIdealMaxH",
  "popoverIdealSm", "popoverIdealMd", "popoverIdealLg", "popoverIdealMaxH",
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

function pushSafeCss(issues: StylePackValidationIssue[], value: unknown, path: string): void {
  if (!isSafeStyleKitCssValue(value)) {
    issues.push({ path, code: "UNSAFE_CSS_VALUE", message: "must be a non-empty safe CSS value" });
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

  if (!Array.isArray(raw.capabilities)) {
    issues.push({
      path: "capabilities",
      code: "MISSING_FIELD",
      message: "capabilities array required",
    });
  } else {
    const seenCaps = new Set<string>();
    for (let i = 0; i < raw.capabilities.length; i++) {
      const cap = raw.capabilities[i];
      if (typeof cap !== "string" || !STYLE_CAPABILITIES.includes(cap as never)) {
        issues.push({
          path: `capabilities[${i}]`,
          code: "INVALID_CAPABILITY",
          message: `capability must be one of ${STYLE_CAPABILITIES.join(", ")}`,
        });
      } else if (seenCaps.has(cap)) {
        issues.push({
          path: `capabilities[${i}]`,
          code: "DUPLICATE_CAPABILITY",
          message: `duplicate capability "${cap}"`,
        });
      } else {
        seenCaps.add(cap);
      }
    }
    if (raw.colorPolicy === "locked" && seenCaps.has("ink_pack")) {
      issues.push({
        path: "capabilities",
        code: "LOCKED_COLOR_FORBIDS_INK_PACK",
        message: 'colorPolicy "locked" must not declare "ink_pack" capability',
      });
    }
  }

  if (!isPlainObject(raw.chromeMeta)) {
    issues.push({ path: "chromeMeta", code: "MISSING_FIELD", message: "chromeMeta object required" });
  } else {
    pushFinite(issues, raw.chromeMeta.topBarHeightPx, "chromeMeta.topBarHeightPx", { min: 0 });
    pushFinite(issues, raw.chromeMeta.frameOuterRadiusPx, "chromeMeta.frameOuterRadiusPx", { min: 0 });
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

    if (!isPlainObject(tokens.baselines)) {
      issues.push({
        path: "tokens.baselines",
        code: "MISSING_FIELD",
        message: "tokens.baselines object required",
      });
    } else {
      const b = tokens.baselines;
      pushFinite(issues, b.touchTargetMinPx, "tokens.baselines.touchTargetMinPx", { min: 44 });
      pushFinite(issues, b.dialogMinWidthPx, "tokens.baselines.dialogMinWidthPx", { min: 240 });
      pushFinite(issues, b.pageSideInsetPx, "tokens.baselines.pageSideInsetPx", { min: 0 });
      pushFinite(issues, b.anchorGapPx, "tokens.baselines.anchorGapPx", { min: 0 });
      pushFinite(issues, b.viewportEdgeGapPx, "tokens.baselines.viewportEdgeGapPx", { min: 4 });
      pushFinite(issues, b.avatarSizePx, "tokens.baselines.avatarSizePx", { min: 24 });
      pushFinite(issues, b.chatAvatarSizePx, "tokens.baselines.chatAvatarSizePx", { min: 16 });
    }

    if (!isPlainObject(tokens.typography)) {
      issues.push({ path: "tokens.typography", code: "MISSING_FIELD", message: "tokens.typography required" });
    } else {
      pushSafeCss(issues, tokens.typography.fontFamily, "tokens.typography.fontFamily");
      pushSafeCss(issues, tokens.typography.monoFontFamily, "tokens.typography.monoFontFamily");
      checkNumberGroup(tokens.typography.scale, TYPOGRAPHY_KEYS, "tokens.typography.scale", { gtZero: true });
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

  validateRequiredStylePackPinMaps(raw, SAFE_PIN_NAME_RE, validatePinMap, issues);
}

function validateTuningSchema(schema: unknown, issues: StylePackValidationIssue[]): void {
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
    if (
      entry.section !== undefined &&
      (typeof entry.section !== "string" || !VALID_TUNING_SECTIONS.has(entry.section))
    ) {
      issues.push({
        path: `${p}.section`,
        code: "INVALID_ENUM",
        message: "section must be surface, chat, motion, or display",
      });
    }
    if (entry.visibleWhen !== undefined) {
      if (!isPlainObject(entry.visibleWhen)) {
        issues.push({ path: `${p}.visibleWhen`, code: "INVALID_TYPE", message: "visibleWhen must be an object" });
      } else {
        const vwKey = entry.visibleWhen.key;
        const vwEq = entry.visibleWhen.equals;
        if (typeof vwKey !== "string" || vwKey.trim().length === 0 || FORBIDDEN_KEYS.has(vwKey)) {
          issues.push({ path: `${p}.visibleWhen.key`, code: "INVALID_KEY", message: "invalid visibleWhen key" });
        }
        const eqOk =
          typeof vwEq === "boolean" ||
          typeof vwEq === "string" ||
          (typeof vwEq === "number" && Number.isFinite(vwEq));
        if (!eqOk) {
          issues.push({ path: `${p}.visibleWhen.equals`, code: "INVALID_TYPE", message: "invalid visibleWhen equals" });
        }
      }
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

  for (let i = 0; i < schema.length; i++) {
    const entry = schema[i];
    if (!isPlainObject(entry) || !isPlainObject(entry.visibleWhen)) continue;
    const vwKey = entry.visibleWhen.key;
    if (typeof vwKey !== "string" || vwKey.trim().length === 0 || FORBIDDEN_KEYS.has(vwKey)) {
      continue;
    }
    const p = `tuningSchema[${i}].visibleWhen.key`;
    if (typeof entry.key === "string" && vwKey === entry.key) {
      issues.push({
        path: p,
        code: "INVALID_KEY",
        message: `visibleWhen key "${vwKey}" must not reference itself`,
      });
    } else if (!seenKeys.has(vwKey)) {
      issues.push({
        path: p,
        code: "UNKNOWN_KEY",
        message: `visibleWhen key "${vwKey}" is not declared in tuningSchema`,
      });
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
  validateStylePackRenderers(pack as unknown as Record<string, unknown>, issues);
  if (typeof pack.resolveColors !== "function") {
    issues.push({ path: "resolveColors", code: "MISSING_FIELD", message: "resolveColors must be a function" });
  }
  if (typeof pack.compileSurfaces !== "function") {
    issues.push({ path: "compileSurfaces", code: "MISSING_FIELD", message: "compileSurfaces must be a function" });
  }
  if (!isValidReactComponent(pack.PreviewCard)) {
    issues.push({ path: "PreviewCard", code: "MISSING_FIELD", message: "PreviewCard must be a component" });
  }
  return issues;
}

export function validateResolvedStyleColors(
  colors: unknown,
  pathPrefix = "resolvedColors",
): readonly StylePackValidationIssue[] {
  return validateResolvedStyleColors148(
    colors,
    pathPrefix,
    isSafeStyleKitCssValue,
    (pins, path, issues) => validatePinMap(pins, path, SAFE_PACK_VAR_NAME_RE, issues),
  );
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
    issues.push({ path: `${pathPrefix}.canvasMode`, code: "INVALID_ENUM", message: "invalid canvasMode" });
  }
  pushSafeCss(issues, surface.frameBorder, `${pathPrefix}.frameBorder`);
  if (typeof surface.userBubbleUsesAccentFill !== "boolean") {
    issues.push({ path: `${pathPrefix}.userBubbleUsesAccentFill`, code: "INVALID_TYPE", message: "must be a boolean" });
  }
  if (surface.fallbackGrainOpacity !== undefined) {
    pushFinite(issues, surface.fallbackGrainOpacity, `${pathPrefix}.fallbackGrainOpacity`, { min: 0, max: 1 });
  }
  if (!isPlainObject(surface.slots)) {
    issues.push({ path: `${pathPrefix}.slots`, code: "MISSING_FIELD", message: "slots map required" });
    return issues;
  }

  for (const key of Object.keys(surface.slots)) {
    if (!VALID_SURFACE_SLOT_SET.has(key)) {
      issues.push({
        path: `${pathPrefix}.slots.${key}`,
        code: "UNKNOWN_SLOT",
        message: `unexpected or retired SurfaceSlot "${key}"`,
      });
    }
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
