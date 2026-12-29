import {
  INK_SLOTS,
  StyleSystemNotInitializedError,
  type BaseColorInput,
} from "./colorCatalog";
import type {
  CompiledPackSurface,
  ResolvedStyleColors,
  StylePack,
} from "./stylePack";
import {
  assertValidCompiledPackSurface,
  assertValidResolvedStyleColors,
  assertValidStylePackDefinition,
  SAFE_PACK_VAR_NAME_RE,
} from "./stylePackValidation";
import {
  defaultTuningValues,
  sanitizeTuningValues,
  type StyleTuningValue,
  type StyleTuningValues,
} from "./styleTuning";
import { buildCompiledPackSlotCssVars } from "./surfaceEngine";

export { SAFE_PACK_VAR_NAME_RE };

/**
 * 开放式 StylePack 唯一 DOM 派发咽喉（全量强校验 Fail-Closed + 零静默回退 + 切包零残留）：
 * - 所有 33 项语义色/流色/文字墨水与 9 槽表面规格均在写入 DOM 前执行原子完整性与安全校验；
 * - 彻底移除历史 `safeCssOr` / `sanitizeCompiledSurface` / 9 处 Claude 硬编码 hex 与 `applyInkPackToDocument` 旁路。
 */

export interface ActiveStylePackSnapshot {
  readonly pack: StylePack;
  readonly tuning: StyleTuningValues;
}

type ActiveStylePackListener = () => void;

const ACTIVE_STYLE_PACK_LISTENERS = new Set<ActiveStylePackListener>();
const ACTIVE_STYLE_PACK_STATE_LISTENERS = new Set<ActiveStylePackListener>();

let appliedPackVarKeys = new Set<string>();
let dynamicCssSyncHandler: ((pack: StylePack) => void) | null = null;
let primaryStylePack: StylePack | null = null;
let activeAppliedStylePack: StylePack | null = null;
let activeAppliedTuning: StyleTuningValues = Object.freeze({});
let activeAppliedSnapshot: ActiveStylePackSnapshot | null = null;
let lastAppliedSession: {
  packId: string;
  baseInput: BaseColorInput;
} | null = null;

function areTuningValuesEqual(a: StyleTuningValues, b: StyleTuningValues): boolean {
  if (a === b) return true;
  const aKeys = Object.keys(a);
  const bKeys = Object.keys(b);
  if (aKeys.length !== bKeys.length) return false;
  for (const key of aKeys) {
    if (a[key] !== b[key]) return false;
  }
  return true;
}

function notifyListenerSet(set: ReadonlySet<ActiveStylePackListener>): void {
  for (const listener of set) {
    try {
      listener();
    } catch {
      // 单个订阅方异常不得阻断其余控件或图标视图同步
    }
  }
}

function commitActiveAppliedStylePack(
  nextPack: StylePack,
  nextRawTuning?: StyleTuningValues,
): void {
  const packChanged = activeAppliedStylePack !== nextPack;
  const candidateTuning =
    nextRawTuning !== undefined
      ? nextRawTuning
      : packChanged
        ? defaultTuningValues(nextPack.tuningSchema)
        : activeAppliedTuning;
  const tuningChanged = !areTuningValuesEqual(activeAppliedTuning, candidateTuning);
  if (!packChanged && !tuningChanged && activeAppliedSnapshot !== null) {
    return;
  }

  activeAppliedStylePack = nextPack;
  if (tuningChanged || activeAppliedSnapshot === null) {
    activeAppliedTuning = Object.freeze({ ...candidateTuning });
  }
  activeAppliedSnapshot = Object.freeze({
    pack: activeAppliedStylePack,
    tuning: activeAppliedTuning,
  });

  if (packChanged) {
    notifyListenerSet(ACTIVE_STYLE_PACK_LISTENERS);
  }
  notifyListenerSet(ACTIVE_STYLE_PACK_STATE_LISTENERS);
}

/** 由 `bootstrapStyleSystem` 注册主回退风格包，保持 `core/` 零具体包静态依赖。 */
export function registerPrimaryStylePack(pack: StylePack): void {
  primaryStylePack = pack;
  if (activeAppliedStylePack === null) {
    activeAppliedStylePack = pack;
    activeAppliedTuning = Object.freeze(defaultTuningValues(pack.tuningSchema));
    activeAppliedSnapshot = Object.freeze({
      pack,
      tuning: activeAppliedTuning,
    });
  }
}

/** 仅测试重置用：清空全部主包与激活态，使后续未装配调用触发 Fail-Fast。 */
export function resetAppliedStylePackStateForTest(): void {
  primaryStylePack = null;
  activeAppliedStylePack = null;
  activeAppliedTuning = Object.freeze({});
  activeAppliedSnapshot = null;
  lastAppliedSession = null;
  appliedPackVarKeys = new Set<string>();
  dynamicCssSyncHandler = null;
}

/** 读取当前已激活的 StylePack 引用（未装配时立即抛 `StyleSystemNotInitializedError`）。 */
export function getActiveAppliedStylePack(): StylePack {
  const pack = activeAppliedStylePack ?? primaryStylePack;
  if (!pack) {
    throw new StyleSystemNotInitializedError(
      "Active StylePack is not initialized. Call bootstrapStyleSystem() before rendering.",
    );
  }
  return pack;
}

/** 读取当前已激活的 StylePack 与微调参数快照（未装配时立即抛 `StyleSystemNotInitializedError`）。 */
export function getActiveAppliedStylePackSnapshot(): ActiveStylePackSnapshot {
  if (activeAppliedSnapshot) return activeAppliedSnapshot;
  const pack = getActiveAppliedStylePack();
  activeAppliedTuning = Object.freeze(defaultTuningValues(pack.tuningSchema));
  activeAppliedSnapshot = Object.freeze({ pack, tuning: activeAppliedTuning });
  return activeAppliedSnapshot;
}

export function subscribeActiveStylePack(listener: ActiveStylePackListener): () => void {
  ACTIVE_STYLE_PACK_LISTENERS.add(listener);
  return () => {
    ACTIVE_STYLE_PACK_LISTENERS.delete(listener);
  };
}

export function subscribeActiveStylePackState(listener: ActiveStylePackListener): () => void {
  ACTIVE_STYLE_PACK_STATE_LISTENERS.add(listener);
  return () => {
    ACTIVE_STYLE_PACK_STATE_LISTENERS.delete(listener);
  };
}

export function registerDynamicStyleSheetSync(handler: (pack: StylePack) => void): void {
  dynamicCssSyncHandler = handler;
}

function syncValidatedPackVars(
  root: HTMLElement,
  nextPackVars: Readonly<Record<string, string>>,
): void {
  const nextKeys = new Set<string>(Object.keys(nextPackVars));

  for (const prevKey of appliedPackVarKeys) {
    if (SAFE_PACK_VAR_NAME_RE.test(prevKey) && !nextKeys.has(prevKey)) {
      root.style.removeProperty(prevKey);
    }
  }

  for (let i = root.style.length - 1; i >= 0; i--) {
    const prop = root.style.item(i);
    if (SAFE_PACK_VAR_NAME_RE.test(prop) && !nextKeys.has(prop)) {
      root.style.removeProperty(prop);
    }
  }

  for (const [key, val] of Object.entries(nextPackVars)) {
    root.style.setProperty(key, val.trim());
  }
  appliedPackVarKeys = nextKeys;
}

function writeResolvedStyleColorsToDocument(
  root: HTMLElement,
  pack: StylePack,
  colors: ResolvedStyleColors,
  baseInput: BaseColorInput,
): void {
  root.dataset.mode = baseInput.isDark ? "dark" : "light";
  root.style.colorScheme = baseInput.isDark ? "dark" : "light";

  root.style.setProperty("--mio-bg", colors.bg.trim());
  root.style.setProperty("--mio-surface", colors.surface.trim());
  root.style.setProperty("--mio-surface-low", colors.surfaceLow.trim());
  root.style.setProperty("--mio-surface-container", colors.surfaceContainer.trim());
  root.style.setProperty("--mio-surface-elevated", colors.surfaceElevated.trim());
  root.style.setProperty("--mio-border", colors.border.trim());
  root.style.setProperty("--mio-outline", colors.outline.trim());
  root.style.setProperty("--mio-text", colors.text.trim());
  root.style.setProperty("--mio-text-muted", colors.textMuted.trim());
  root.style.setProperty("--mio-accent", colors.accent.trim());
  root.style.setProperty("--mio-accent-fg", colors.accentFg.trim());
  root.style.setProperty("--mio-accent-soft", colors.accentSoft.trim());
  root.style.setProperty("--mio-accent-soft-fg", colors.accentSoftFg.trim());
  root.style.setProperty("--mio-user-bubble", colors.userBubble.trim());
  root.style.setProperty("--mio-user-bubble-fg", colors.userBubbleFg.trim());
  root.style.setProperty("--mio-assistant-bubble", colors.assistantBubble.trim());
  root.style.setProperty("--mio-danger", colors.danger.trim());
  root.style.setProperty("--mio-danger-fg", colors.dangerFg.trim());
  root.style.setProperty("--mio-danger-soft", colors.dangerSoft.trim());
  root.style.setProperty("--mio-success", colors.success.trim());
  root.style.setProperty("--mio-scrim", colors.scrim.trim());
  root.style.setProperty("--mio-ambient-gradient-scrim", colors.ambientGradientScrim.trim());
  root.style.setProperty("--mio-ambient-image-scrim", colors.ambientImageScrim.trim());
  root.style.setProperty("--mio-switch-thumb", colors.switchThumb.trim());
  root.style.setProperty("--mio-swatch-ring", colors.swatchRing.trim());
  root.style.setProperty("--mio-preview-scrim", colors.previewScrim.trim());
  root.style.setProperty("--mio-folder-trough", colors.folderTrough.trim());

  root.style.setProperty("--mio-flow-active", colors.flow.active.trim());
  root.style.setProperty("--mio-flow-wait", colors.flow.wait.trim());
  root.style.setProperty("--mio-flow-thinking", colors.flow.thinking.trim());
  root.style.setProperty("--mio-flow-subagent", colors.flow.subagent.trim());
  root.style.setProperty("--mio-flow-pin-active-shadow", colors.flow.pinActiveShadow.trim());

  const effectiveInkId =
    pack.colorPolicy === "locked" || pack.suspensions.suspendInkPack
      ? "standard"
      : baseInput.ink.id;
  root.dataset.inkPack = effectiveInkId;
  for (const slot of INK_SLOTS) {
    const fill = colors.ink[slot];
    const datasetKey = `ink${slot[0].toUpperCase()}${slot.slice(1)}Mode`;
    if (fill.kind === "gradient") {
      root.style.setProperty(`--mio-ink-${slot}-color`, fill.fallback.trim());
      root.style.setProperty(`--mio-ink-${slot}-bg`, fill.css.trim());
      root.dataset[datasetKey] = "gradient";
    } else {
      root.style.setProperty(`--mio-ink-${slot}-color`, fill.color.trim());
      root.style.setProperty(`--mio-ink-${slot}-bg`, "none");
      root.dataset[datasetKey] = "solid";
    }
  }

  const uiFont = pack.tokens.typography.fontFamily.trim();
  const monoFont = pack.tokens.typography.monoFontFamily.trim();
  const colorTransitionMs =
    pack.suspensions.suspendColorTransition || pack.tokens.motion.paradigm === "instant"
      ? 0
      : Math.round(pack.tokens.motion.colorTransitionMs);

  root.style.setProperty("--mio-font-ui", uiFont);
  root.style.setProperty("--mio-font-mono", monoFont);
  root.style.setProperty("--mio-chat-font-family", uiFont);
  root.style.setProperty("--mio-color-transition-duration", `${colorTransitionMs}ms`);

  root.dataset.colorPolicy = pack.colorPolicy;
  root.dataset.motionMode = pack.tokens.motion.paradigm;
  root.dataset.pressFeedback = pack.tokens.motion.pressFeedback;
  root.dataset.suspendsWallpaper = pack.suspensions.suspendWallpaper ? "true" : "false";
  root.dataset.suspendsInkPack =
    pack.suspensions.suspendInkPack || pack.colorPolicy === "locked" ? "true" : "false";
  root.dataset.suspendsAvatarSurge = pack.suspensions.suspendAvatarSurge ? "true" : "false";
  root.dataset.suspendsMessageBubble = pack.suspensions.suspendMessageBubble ? "true" : "false";
  root.dataset.bleedsLiveContent = pack.chromeMeta.bleedsLiveContent ? "true" : "false";
}

function writeStylePackDatasetAttributes(
  root: HTMLElement,
  pack: StylePack,
  canvasMode: CompiledPackSurface["canvasMode"],
): void {
  root.dataset.styleKit = pack.id;
  root.dataset.groupCard = pack.tokens.groupCardVariant;
  root.dataset.cornerCurve = pack.tokens.cornerCurve;
  root.dataset.chromeBlur = pack.chromeMeta.bleedsLiveContent
    ? "live_content"
    : pack.suspensions.suspendWallpaper
      ? "none"
      : "background_only";
  root.dataset.surfacePack = pack.id;
  root.dataset.surfaceCanvas = canvasMode;
}

/**
 * 开放式 StylePack 唯一 DOM 派发管线（全量 Fail-Closed 校验在前，DOM 原子写入在后）：
 */
export function applyResolvedStylePackToDocument(
  pack: StylePack,
  baseInput: BaseColorInput,
  rawTuning?: Record<string, unknown> | null,
): {
  tuning: Record<string, StyleTuningValue>;
  resolvedColors: ResolvedStyleColors;
  compiledSurface: CompiledPackSurface;
} {
  assertValidStylePackDefinition(pack);
  const tuning = sanitizeTuningValues(pack.tuningSchema, rawTuning);
  const resolvedColors = pack.resolveColors(baseInput, tuning);
  assertValidResolvedStyleColors(resolvedColors, pack.id);
  const compiledSurface = pack.compileSurfaces(resolvedColors, baseInput.isDark, tuning);
  assertValidCompiledPackSurface(compiledSurface, pack.id);

  const root = document.documentElement;
  dynamicCssSyncHandler?.(pack);

  writeStylePackDatasetAttributes(root, pack, compiledSurface.canvasMode);
  syncValidatedPackVars(root, resolvedColors.packVars);
  writeResolvedStyleColorsToDocument(root, pack, resolvedColors, baseInput);

  const slotVars = buildCompiledPackSlotCssVars(compiledSurface);
  for (const [k, v] of Object.entries(slotVars)) {
    root.style.setProperty(k, v);
  }

  lastAppliedSession = {
    packId: pack.id,
    baseInput,
  };
  commitActiveAppliedStylePack(pack, tuning);

  return { tuning, resolvedColors, compiledSurface };
}

/** 热注销已激活风格包时的完整 DOM 回退清理（不读写任何持久化存储）。 */
export function resetDocumentToFallbackStylePack(
  unregisteredId: string,
  fallbackPack: StylePack,
): void {
  if (typeof document === "undefined") {
    if (activeAppliedStylePack?.id === unregisteredId) {
      commitActiveAppliedStylePack(fallbackPack);
    }
    return;
  }
  const root = document.documentElement;
  if (root.dataset.styleKit !== unregisteredId) {
    if (activeAppliedStylePack?.id === unregisteredId) {
      commitActiveAppliedStylePack(fallbackPack);
    }
    return;
  }

  if (lastAppliedSession && lastAppliedSession.packId === unregisteredId) {
    const { baseInput } = lastAppliedSession;
    applyResolvedStylePackToDocument(fallbackPack, baseInput, null);
    return;
  }

  writeStylePackDatasetAttributes(root, fallbackPack, "ambient");
  root.dataset.colorPolicy = fallbackPack.colorPolicy;
  root.dataset.motionMode = fallbackPack.tokens.motion.paradigm;
  root.dataset.pressFeedback = fallbackPack.tokens.motion.pressFeedback;
  root.dataset.suspendsWallpaper = fallbackPack.suspensions.suspendWallpaper ? "true" : "false";
  root.dataset.suspendsInkPack =
    fallbackPack.suspensions.suspendInkPack || fallbackPack.colorPolicy === "locked"
      ? "true"
      : "false";
  root.dataset.suspendsAvatarSurge = fallbackPack.suspensions.suspendAvatarSurge ? "true" : "false";
  root.dataset.suspendsMessageBubble = fallbackPack.suspensions.suspendMessageBubble
    ? "true"
    : "false";
  root.dataset.bleedsLiveContent = fallbackPack.chromeMeta.bleedsLiveContent ? "true" : "false";

  syncValidatedPackVars(root, {});
  for (let i = root.style.length - 1; i >= 0; i--) {
    const prop = root.style.item(i);
    if (
      prop.startsWith("--mio-slot-") ||
      prop === "--mio-frame-border" ||
      prop === "--mio-fallback-grain-img" ||
      prop === "--mio-font-ui" ||
      prop === "--mio-font-mono" ||
      prop === "--mio-chat-font-family" ||
      prop === "--mio-color-transition-duration"
    ) {
      root.style.removeProperty(prop);
    }
  }
  commitActiveAppliedStylePack(fallbackPack);
}
