import { applyInkPackToDocument, type InkPackId } from "./inkEngine";
import type { MioPalette } from "./presets";
import { isSafeStyleKitCssValue } from "./styleKitCssCompiler";
import type {
  CompiledPackSurface,
  ResolvedPackPalette,
  StylePack,
} from "./stylePack";
import {
  defaultTuningValues,
  sanitizeTuningValues,
  type StyleTuningValue,
  type StyleTuningValues,
} from "./styleTuning";
import {
  buildCompiledPackSlotCssVars,
  SURFACE_SLOTS,
  type SurfaceSlot,
  type SurfaceSlotSpec,
} from "./surfaceEngine";

/**
 * 开放式 StylePack 唯一 DOM 派发咽喉（单入口安全校验 + 切包零残留 + 热注销回退）：
 * - 包私有内联变量严格限制在 `/^--mio-(?:pack|neu|lg)-[a-z0-9-]+$/i` 命名空间，与核心语义变量彻底正交，
 *   绝不允许自定义包覆写或切包误删 `--mio-bg` / `--mio-text` / `--mio-accent` 等核心变量；
 * - 所有写入 `documentElement.style` 的字体栈、包私有变量与表面槽位字符串均强制经 `isSafeStyleKitCssValue` 过滤；
 * - 过渡时长强制经 `Number.isFinite` 校验，杜绝 `NaNms` / `Infinityms`。
 */

export const SAFE_PACK_VAR_NAME_RE = /^--mio-(?:pack|neu|lg)-[a-z0-9-]+$/i;
export const DEFAULT_SAFE_UI_FONT =
  '"Segoe UI Variable Text", "Segoe UI", system-ui, -apple-system, sans-serif';
export const DEFAULT_SAFE_MONO_FONT = '"Cascadia Code", "JetBrains Mono", Consolas, monospace';
export const DEFAULT_COLOR_TRANSITION_MS = 220;

export interface ActiveStylePackSnapshot {
  readonly pack: StylePack;
  readonly tuning: StyleTuningValues;
}

type ActiveStylePackListener = () => void;

const ACTIVE_STYLE_PACK_LISTENERS = new Set<ActiveStylePackListener>();
const ACTIVE_STYLE_PACK_STATE_LISTENERS = new Set<ActiveStylePackListener>();

let appliedPackVarKeys = new Set<string>();
let dynamicCssSyncHandler: ((pack: StylePack) => void) | null = null;
let defaultFallbackStylePack: StylePack | null = null;
let activeAppliedStylePack: StylePack | null = null;
let activeAppliedTuning: StyleTuningValues = Object.freeze({});
let activeAppliedSnapshot: ActiveStylePackSnapshot | null = null;
let lastAppliedSession: {
  packId: string;
  basePalette: MioPalette;
  isDark: boolean;
  inkPackId: InkPackId;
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

/** 由 `stylePackRegistry.ts` 在模块初始化时注册默认回退风格包，保持零循环依赖。 */
export function registerDefaultFallbackStylePack(pack: StylePack): void {
  defaultFallbackStylePack = pack;
  if (activeAppliedStylePack === null) {
    activeAppliedStylePack = pack;
    activeAppliedTuning = Object.freeze(defaultTuningValues(pack.tuningSchema));
    activeAppliedSnapshot = Object.freeze({
      pack,
      tuning: activeAppliedTuning,
    });
  }
}

/** 读取当前已激活的 StylePack 引用（useSyncExternalStore 稳定快照源）。 */
export function getActiveAppliedStylePack(): StylePack {
  const pack = activeAppliedStylePack ?? defaultFallbackStylePack;
  if (!pack) {
    throw new Error("Default fallback StylePack is not initialized");
  }
  return pack;
}

/** 读取当前已激活的 StylePack 与微调参数快照（useSyncExternalStore 稳定快照源）。 */
export function getActiveAppliedStylePackSnapshot(): ActiveStylePackSnapshot {
  if (activeAppliedSnapshot) return activeAppliedSnapshot;
  const pack = getActiveAppliedStylePack();
  activeAppliedTuning = Object.freeze(defaultTuningValues(pack.tuningSchema));
  activeAppliedSnapshot = Object.freeze({ pack, tuning: activeAppliedTuning });
  return activeAppliedSnapshot;
}

/** 仅在激活 StylePack 引用变化时触发（微调参数变化不触发，避免无关图标/控件重渲染）。 */
export function subscribeActiveStylePack(listener: ActiveStylePackListener): () => void {
  ACTIVE_STYLE_PACK_LISTENERS.add(listener);
  return () => {
    ACTIVE_STYLE_PACK_LISTENERS.delete(listener);
  };
}

/** 在激活 StylePack 引用或微调参数变化时触发。 */
export function subscribeActiveStylePackState(listener: ActiveStylePackListener): () => void {
  ACTIVE_STYLE_PACK_STATE_LISTENERS.add(listener);
  return () => {
    ACTIVE_STYLE_PACK_STATE_LISTENERS.delete(listener);
  };
}

/** 供过渡期 `applyStyleKitToDocument` 同步当前激活包引用（零 DOM 内联写入）。 */
export function syncActiveStylePackRef(pack: StylePack): void {
  commitActiveAppliedStylePack(pack);
}

/** 由 `stylePackRegistry.ts` 在模块初始化时注册，保持 `stylePackApplier` 零反向依赖。 */
export function registerDynamicStyleSheetSync(handler: (pack: StylePack) => void): void {
  dynamicCssSyncHandler = handler;
}

function safeCssOr(raw: unknown, fallback: string): string {
  return isSafeStyleKitCssValue(raw) ? raw.trim() : fallback;
}

function safeColorTransitionMs(pack: StylePack): number {
  if (pack.suspensions.suspendColorTransition || pack.tokens.motion.paradigm === "instant") {
    return 0;
  }
  const raw = pack.tokens.motion.colorTransitionMs;
  if (typeof raw !== "number" || !Number.isFinite(raw)) {
    return DEFAULT_COLOR_TRANSITION_MS;
  }
  return Math.max(0, Math.round(raw));
}

function sanitizeCompiledSurface(surface: CompiledPackSurface): CompiledPackSurface {
  const safeSlots = {} as Record<SurfaceSlot, SurfaceSlotSpec>;
  for (const slot of SURFACE_SLOTS) {
    const spec = surface.slots[slot];
    safeSlots[slot] = {
      bg: safeCssOr(spec.bg, "var(--mio-surface)"),
      opaqueBg: safeCssOr(spec.opaqueBg, "var(--mio-surface)"),
      blurPx:
        typeof spec.blurPx === "number" && Number.isFinite(spec.blurPx)
          ? Math.max(0, Math.round(spec.blurPx))
          : 0,
      saturatePct:
        typeof spec.saturatePct === "number" && Number.isFinite(spec.saturatePct)
          ? Math.max(0, Math.round(spec.saturatePct))
          : undefined,
      border: safeCssOr(spec.border, "transparent"),
      shadow: safeCssOr(spec.shadow, "none"),
      grainOpacity:
        typeof spec.grainOpacity === "number" && Number.isFinite(spec.grainOpacity)
          ? Math.min(1, Math.max(0, spec.grainOpacity))
          : 0,
      bgImage:
        typeof spec.bgImage === "string" && isSafeStyleKitCssValue(spec.bgImage)
          ? spec.bgImage.trim()
          : undefined,
    };
  }
  return {
    canvasMode: surface.canvasMode,
    frameBorder: safeCssOr(surface.frameBorder, "var(--mio-border)"),
    userBubbleFg:
      typeof surface.userBubbleFg === "string" && isSafeStyleKitCssValue(surface.userBubbleFg)
        ? surface.userBubbleFg.trim()
        : undefined,
    userBubbleUsesAccentFill: Boolean(surface.userBubbleUsesAccentFill),
    fallbackGrainOpacity:
      typeof surface.fallbackGrainOpacity === "number" &&
      Number.isFinite(surface.fallbackGrainOpacity)
        ? Math.min(1, Math.max(0, surface.fallbackGrainOpacity))
        : undefined,
    slots: safeSlots,
  };
}

/**
 * 同步当前激活包的私有 CSS 变量（仅允许 `--mio-pack-*` / `--mio-neu-*` / `--mio-lg-*`），
 * 对不再存在的旧包变量执行 `removeProperty`，并对任何非法键/非法值执行零写入拦截。
 */
export function syncAppliedPackVars(
  root: HTMLElement,
  nextPackVars: Readonly<Record<string, string>>,
): void {
  const safeEntries: Array<[string, string]> = [];
  const nextKeys = new Set<string>();

  for (const [key, val] of Object.entries(nextPackVars)) {
    if (!SAFE_PACK_VAR_NAME_RE.test(key)) continue;
    if (!isSafeStyleKitCssValue(val)) continue;
    nextKeys.add(key);
    safeEntries.push([key, val.trim()]);
  }

  for (const prevKey of appliedPackVarKeys) {
    if (SAFE_PACK_VAR_NAME_RE.test(prevKey) && !nextKeys.has(prevKey)) {
      root.style.removeProperty(prevKey);
    }
  }

  // 兜底清扫：即使外部曾手动写入包私有变量，切包亦彻底归零
  for (let i = root.style.length - 1; i >= 0; i--) {
    const prop = root.style.item(i);
    if (SAFE_PACK_VAR_NAME_RE.test(prop) && !nextKeys.has(prop)) {
      root.style.removeProperty(prop);
    }
  }

  for (const [key, val] of safeEntries) {
    root.style.setProperty(key, val);
  }
  appliedPackVarKeys = nextKeys;
}

export function writeCommonPaletteAndTypography(
  root: HTMLElement,
  pack: StylePack,
  basePalette: MioPalette,
  sem: Omit<ResolvedPackPalette, "packVars">,
  userBubbleFg: string | undefined,
  isDark: boolean,
): void {
  root.dataset.mode = isDark ? "dark" : "light";
  root.style.colorScheme = isDark ? "dark" : "light";

  const bg = safeCssOr(sem.bg, basePalette.bg);
  const surface = safeCssOr(sem.surface, basePalette.surface);
  const surfaceLow = safeCssOr(sem.surfaceLow, basePalette.surfaceLow);
  const surfaceContainer = safeCssOr(sem.surfaceContainer, basePalette.surfaceContainer);
  const surfaceElevated = safeCssOr(sem.surfaceElevated, basePalette.surfaceHigh);
  const border = safeCssOr(sem.border, basePalette.border);
  const accentSoftFg = safeCssOr(
    sem.accentSoftFg,
    safeCssOr(basePalette.onPrimaryContainer, "#8A3E23"),
  );

  root.style.setProperty("--mio-bg", bg);
  root.style.setProperty("--mio-surface", surface);
  root.style.setProperty("--mio-surface-low", surfaceLow);
  root.style.setProperty("--mio-surface-container", surfaceContainer);
  root.style.setProperty("--mio-surface-elevated", surfaceElevated);
  root.style.setProperty("--mio-border", border);
  root.style.setProperty(
    "--mio-outline",
    safeCssOr(sem.outline, safeCssOr(basePalette.outline, basePalette.border)),
  );
  root.style.setProperty("--mio-text", safeCssOr(sem.text, safeCssOr(basePalette.text, "#262624")));
  root.style.setProperty(
    "--mio-text-muted",
    safeCssOr(sem.textMuted, safeCssOr(basePalette.textMuted, "#6F675C")),
  );
  root.style.setProperty(
    "--mio-accent",
    safeCssOr(sem.accent, safeCssOr(basePalette.primary, "#C96442")),
  );
  root.style.setProperty(
    "--mio-accent-fg",
    safeCssOr(sem.accentFg, safeCssOr(basePalette.onPrimary, "#FFFFFF")),
  );
  root.style.setProperty(
    "--mio-accent-soft",
    safeCssOr(sem.accentSoft, safeCssOr(basePalette.primaryContainer, "#F7E3D9")),
  );
  root.style.setProperty("--mio-accent-soft-fg", accentSoftFg);

  root.style.setProperty(
    "--mio-user-bubble",
    safeCssOr(sem.userBubble, safeCssOr(basePalette.primaryContainer, "#F7E3D9")),
  );
  root.style.setProperty("--mio-user-bubble-fg", safeCssOr(userBubbleFg, accentSoftFg));
  root.style.setProperty("--mio-assistant-bubble", isDark ? surfaceContainer : surface);
  root.style.setProperty(
    "--mio-danger",
    safeCssOr(sem.danger, safeCssOr(basePalette.danger, "#B03D2E")),
  );
  root.style.setProperty(
    "--mio-danger-fg",
    safeCssOr(sem.dangerFg, safeCssOr(basePalette.onDanger, "#FFFFFF")),
  );
  root.style.setProperty(
    "--mio-danger-soft",
    safeCssOr(sem.dangerSoft, safeCssOr(basePalette.dangerContainer, "#F8E1DC")),
  );
  root.style.setProperty(
    "--mio-success",
    safeCssOr(sem.success, safeCssOr(basePalette.success, "#2E7D5B")),
  );

  const safeUiFont = safeCssOr(pack.tokens.typography.fontFamily, DEFAULT_SAFE_UI_FONT);
  const safeMonoFont = safeCssOr(pack.tokens.typography.monoFontFamily, DEFAULT_SAFE_MONO_FONT);
  root.style.setProperty("--mio-font-ui", safeUiFont);
  root.style.setProperty("--mio-font-mono", safeMonoFont);
  root.style.setProperty("--mio-chat-font-family", safeUiFont);
  root.style.setProperty("--mio-color-transition-duration", `${safeColorTransitionMs(pack)}ms`);

  root.dataset.motionMode = pack.tokens.motion.paradigm;
  root.dataset.pressFeedback = pack.tokens.motion.pressFeedback;
  root.dataset.suspendsWallpaper = pack.suspensions.suspendWallpaper ? "true" : "false";
  root.dataset.suspendsInkPack = pack.suspensions.suspendInkPack ? "true" : "false";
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
  root.dataset.shellVariant = pack.chromeMeta.shellVariant ?? "folder_frame";
  root.dataset.groupCard = pack.tokens.groupCardVariant;
  root.dataset.cornerCurve = pack.tokens.cornerCurve;
  root.dataset.chromeBlur = pack.chromeMeta.bleedsLiveContent
    ? "live_content"
    : pack.suspensions.suspendWallpaper
      ? "none"
      : "background_only";
  // 过渡能力投影：供 Task D4/D8 退场前旧 DOM 选择器与回归测试读取，零包 ID 硬编码
  root.dataset.canvasTheme =
    canvasMode === "monolith"
      ? "monolith_base"
      : pack.chromeMeta.bleedsLiveContent
        ? "liquid_glass_oled"
        : "standard";
  root.dataset.surfacePack = pack.id;
  root.dataset.surfaceCanvas = canvasMode;
}

/**
 * 开放式 StylePack 唯一 DOM 派发管线：
 * 1. 通过 `sanitizeTuningValues` 白名单清洗当前包微调参数；
 * 2. 运行 `pack.paletteTransform` 与 `pack.compileSurfaces` 并做全量 CSS 值注入校验；
 * 3. 先同步包私有变量并差量清除失效旧键，再写入核心语义色、安全字体与 9 槽表面变量；
 * 4. 按 `suspensions.suspendInkPack` 决定墨水包派发。
 */
export function applyResolvedStylePackToDocument(
  pack: StylePack,
  basePalette: MioPalette,
  isDark: boolean,
  rawTuning?: Record<string, unknown> | null,
  inkPackId: InkPackId = "standard",
): {
  tuning: Record<string, StyleTuningValue>;
  resolvedPalette: ResolvedPackPalette;
  compiledSurface: CompiledPackSurface;
} {
  const root = document.documentElement;
  const tuning = sanitizeTuningValues(pack.tuningSchema, rawTuning);
  const resolvedPalette = pack.paletteTransform(basePalette, isDark, tuning);
  const compiledSurface = sanitizeCompiledSurface(
    pack.compileSurfaces(resolvedPalette, isDark, tuning),
  );

  dynamicCssSyncHandler?.(pack);

  writeStylePackDatasetAttributes(root, pack, compiledSurface.canvasMode);
  syncAppliedPackVars(root, resolvedPalette.packVars);
  writeCommonPaletteAndTypography(
    root,
    pack,
    basePalette,
    resolvedPalette,
    compiledSurface.userBubbleFg,
    isDark,
  );

  const slotVars = buildCompiledPackSlotCssVars(compiledSurface);
  for (const [k, v] of Object.entries(slotVars)) {
    root.style.setProperty(k, v);
  }

  const effectiveInkPackId: InkPackId = pack.suspensions.suspendInkPack ? "standard" : inkPackId;
  applyInkPackToDocument(effectiveInkPackId, isDark);

  lastAppliedSession = {
    packId: pack.id,
    basePalette,
    isDark,
    inkPackId,
  };
  commitActiveAppliedStylePack(pack, tuning);

  return { tuning, resolvedPalette, compiledSurface };
}

/**
 * 热注销已激活风格包时的完整 DOM 回退清理（不读写任何持久化存储）：
 * - 若该包曾由 `applyResolvedStylePackToDocument` 激活，直接用同一色板/明暗/墨水上下文重跑默认包；
 * - 否则重置全部 15 个 `dataset` 属性、清空包私有变量与残余内联 `--mio-slot-*` / 字体 / 过渡覆盖。
 */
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
    const { basePalette, isDark, inkPackId } = lastAppliedSession;
    applyResolvedStylePackToDocument(fallbackPack, basePalette, isDark, null, inkPackId);
    return;
  }

  writeStylePackDatasetAttributes(root, fallbackPack, "ambient");
  root.dataset.motionMode = fallbackPack.tokens.motion.paradigm;
  root.dataset.pressFeedback = fallbackPack.tokens.motion.pressFeedback;
  root.dataset.suspendsWallpaper = fallbackPack.suspensions.suspendWallpaper ? "true" : "false";
  root.dataset.suspendsInkPack = fallbackPack.suspensions.suspendInkPack ? "true" : "false";
  root.dataset.suspendsAvatarSurge = fallbackPack.suspensions.suspendAvatarSurge ? "true" : "false";
  root.dataset.suspendsMessageBubble = fallbackPack.suspensions.suspendMessageBubble
    ? "true"
    : "false";
  root.dataset.bleedsLiveContent = fallbackPack.chromeMeta.bleedsLiveContent ? "true" : "false";

  syncAppliedPackVars(root, {});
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
