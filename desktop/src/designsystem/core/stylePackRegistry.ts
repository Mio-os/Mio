import {
  clearRegisteredColorSystem,
  getColorCatalogFacade,
  getColorSource,
  setRegisteredColorSystem,
  StyleSystemNotInitializedError,
  type ColorCatalogFacade,
  type ColorSource,
} from "./colorCatalog";
import { buildStyleKitCssRule } from "./styleKitCssCompiler";
import type { StylePack, StylePackId } from "./stylePack";
import {
  registerDynamicStyleSheetSync,
  registerPrimaryStylePack,
  resetAppliedStylePackStateForTest,
  resetDocumentToFallbackStylePack,
} from "./stylePackApplier";
import {
  assertValidCompiledPackSurface,
  assertValidResolvedStyleColors,
  assertValidStylePackDefinition,
  isSyntacticallySafeStyleKitId,
  StylePackValidationError,
} from "./stylePackValidation";
import {
  defaultTuningValues,
  sanitizeTuningValues,
  type StyleTuningValue,
} from "./styleTuning";

export { isSyntacticallySafeStyleKitId };

/**
 * 开放式 StylePack 唯一注册表（L2A `designsystem/core/`，零具体风格包导入与顶层自注册）：
 * - 生产运行前必须经 `bootstrapStyleSystem()` 同步装配 L1 色彩源、正式内置包与 `primaryPackId`；
 * - 未装配态调用任一读取/解析接口立即抛 `StyleSystemNotInitializedError`；
 * - 动态注册与内置注册一律经全量 Fail-Closed 校验（含亮/暗双态实测 `resolveColors` 与 `compileSurfaces`），
 *   任一缺陷抛 `StylePackValidationError` 且原子保持注册表与 DOM 零变更。
 */

export interface StyleSystemBootstrapConfig {
  readonly colorSource: ColorSource;
  readonly colorCatalog: ColorCatalogFacade;
  readonly primaryPackId: StylePackId;
  readonly builtInPacks: readonly StylePack[];
}

export interface StylePackRegistryEvent {
  readonly type: "register" | "unregister";
  readonly id: string;
}

type StylePackRegistryListener = (event: StylePackRegistryEvent) => void;

const DYNAMIC_STYLE_ELEMENT_ID = "mio-dynamic-style-kits";
const BUILTIN_STYLE_PACKS_MAP = new Map<string, StylePack>();
const CUSTOM_STYLE_PACKS = new Map<string, StylePack>();
const STYLE_PACK_REGISTRY_LISTENERS = new Set<StylePackRegistryListener>();

let systemInitialized = false;
let primaryStylePackId: StylePackId | null = null;
let cachedAllStylePacks: readonly StylePack[] = Object.freeze([]);

function assertInitialized(caller: string): void {
  if (
    !systemInitialized ||
    !primaryStylePackId ||
    !BUILTIN_STYLE_PACKS_MAP.has(primaryStylePackId)
  ) {
    throw new StyleSystemNotInitializedError(
      `${caller}() called before bootstrapStyleSystem() completed`,
    );
  }
}

function rebuildAllStylePacksSnapshot(): void {
  cachedAllStylePacks = Object.freeze([
    ...BUILTIN_STYLE_PACKS_MAP.values(),
    ...CUSTOM_STYLE_PACKS.values(),
  ]);
}

function validateStylePackFull(pack: StylePack): void {
  assertValidStylePackDefinition(pack);
  const colorSource = getColorSource();
  const colorCatalog = getColorCatalogFacade();
  const presets = colorCatalog.presets();
  const inkPacks = colorCatalog.inkPacks();
  if (presets.length === 0 || inkPacks.length === 0) {
    throw new StylePackValidationError("Registered ColorCatalogFacade has empty presets or inkPacks", [
      {
        path: "colorCatalog",
        code: "EMPTY_CATALOG",
        message: "presets() and inkPacks() must each provide at least one item",
      },
    ]);
  }
  const probePresetId = presets[0].id;
  const probeInkId = inkPacks[0].id;
  const defaultTuning = defaultTuningValues(pack.tuningSchema);

  for (const isDark of [false, true] as const) {
    const modeLabel = isDark ? "dark" : "light";
    const probeInput = colorSource.resolveBaseColorInput(
      probePresetId,
      isDark,
      null,
      "tonal_spot",
      probeInkId,
    );
    let resolvedColors: unknown;
    try {
      resolvedColors = pack.resolveColors(probeInput, defaultTuning);
    } catch (err) {
      if (err instanceof StylePackValidationError) throw err;
      throw new StylePackValidationError(`StylePack "${pack.id}" resolveColors(${modeLabel}) threw`, [
        {
          path: `resolveColors.${modeLabel}`,
          code: "RESOLVE_THREW",
          message: err instanceof Error ? err.message : String(err),
        },
      ]);
    }
    assertValidResolvedStyleColors(resolvedColors, pack.id, `resolveColors.${modeLabel}`);

    let compiledSurface: unknown;
    try {
      compiledSurface = pack.compileSurfaces(resolvedColors, isDark, defaultTuning);
    } catch (err) {
      if (err instanceof StylePackValidationError) throw err;
      throw new StylePackValidationError(
        `StylePack "${pack.id}" compileSurfaces(${modeLabel}) threw`,
        [
          {
            path: `compileSurfaces.${modeLabel}`,
            code: "COMPILE_THREW",
            message: err instanceof Error ? err.message : String(err),
          },
        ],
      );
    }
    assertValidCompiledPackSurface(compiledSurface, pack.id, `compileSurfaces.${modeLabel}`);
  }
}

/** 唯一同步装配咽喉：由 `desktop/src/bootstrapStyleSystem.ts` 在应用与测试启动首部调用。 */
export function bootstrapStyleSystem(config: StyleSystemBootstrapConfig): void {
  if (!config || !config.colorSource || !config.colorCatalog) {
    throw new StylePackValidationError("Invalid bootstrapStyleSystem config", [
      { path: "colorSource", code: "MISSING_FIELD", message: "colorSource and colorCatalog required" },
    ]);
  }
  if (!isSyntacticallySafeStyleKitId(config.primaryPackId)) {
    throw new StylePackValidationError("Invalid primaryPackId", [
      { path: "primaryPackId", code: "INVALID_ID", message: "primaryPackId is invalid" },
    ]);
  }
  if (!Array.isArray(config.builtInPacks) || config.builtInPacks.length === 0) {
    throw new StylePackValidationError("Empty builtInPacks", [
      { path: "builtInPacks", code: "MISSING_FIELD", message: "at least one built-in pack required" },
    ]);
  }

  if (systemInitialized) {
    const incomingIds = config.builtInPacks.map((p) => p.id);
    const existingIds = Array.from(BUILTIN_STYLE_PACKS_MAP.keys());
    const sameBuiltIns =
      primaryStylePackId === config.primaryPackId &&
      incomingIds.length === existingIds.length &&
      incomingIds.every((id, idx) => id === existingIds[idx]);
    if (sameBuiltIns) {
      return;
    }
    throw new Error(
      `Style system already initialized with primaryPackId "${String(primaryStylePackId)}"; call resetStyleSystemForTest() before re-initializing with different packs.`,
    );
  }

  setRegisteredColorSystem(config.colorSource, config.colorCatalog);
  const staged = new Map<string, StylePack>();
  try {
    for (const pack of config.builtInPacks) {
      validateStylePackFull(pack);
      if (staged.has(pack.id)) {
        throw new StylePackValidationError(`Duplicate built-in StylePack id "${pack.id}"`, [
          { path: "id", code: "DUPLICATE_ID", message: `duplicate built-in id "${pack.id}"` },
        ]);
      }
      staged.set(pack.id, pack);
    }
    const primaryPack = staged.get(config.primaryPackId);
    if (!primaryPack) {
      throw new StylePackValidationError(
        `primaryPackId "${config.primaryPackId}" not found in builtInPacks`,
        [
          {
            path: "primaryPackId",
            code: "PRIMARY_NOT_FOUND",
            message: `primaryPackId "${config.primaryPackId}" must be registered in builtInPacks`,
          },
        ],
      );
    }

    BUILTIN_STYLE_PACKS_MAP.clear();
    for (const [id, pack] of staged) {
      BUILTIN_STYLE_PACKS_MAP.set(id, pack);
    }
    primaryStylePackId = config.primaryPackId;
    systemInitialized = true;
    rebuildAllStylePacksSnapshot();

    registerPrimaryStylePack(primaryPack);
    registerDynamicStyleSheetSync((pack) => {
      syncDynamicStylePackSheet(pack);
    });
    syncDynamicStylePackSheet();
  } catch (err) {
    BUILTIN_STYLE_PACKS_MAP.clear();
    primaryStylePackId = null;
    systemInitialized = false;
    cachedAllStylePacks = Object.freeze([]);
    clearRegisteredColorSystem();
    throw err;
  }
}

const STYLE_SYSTEM_TEST_RESET_HOOKS = new Set<() => void>();

/** 注册测试态复位钩子（由 devStylePackBridge 等同层模块挂接，确保 resetStyleSystemForTest 零状态污染）。 */
export function registerStyleSystemTestResetHook(hook: () => void): void {
  STYLE_SYSTEM_TEST_RESET_HOOKS.add(hook);
}

/** 仅测试使用：彻底复位装配态，用于验证未装配 Fail-Fast 与独立重装。 */
export function resetStyleSystemForTest(): void {
  systemInitialized = false;
  primaryStylePackId = null;
  BUILTIN_STYLE_PACKS_MAP.clear();
  CUSTOM_STYLE_PACKS.clear();
  cachedAllStylePacks = Object.freeze([]);
  clearRegisteredColorSystem();
  resetAppliedStylePackStateForTest();
  for (const hook of STYLE_SYSTEM_TEST_RESET_HOOKS) {
    hook();
  }
  if (typeof document !== "undefined") {
    document.getElementById(DYNAMIC_STYLE_ELEMENT_ID)?.remove();
  }
}

export function isStyleSystemInitialized(): boolean {
  return systemInitialized;
}

export function getPrimaryStylePackId(): StylePackId {
  assertInitialized("getPrimaryStylePackId");
  return primaryStylePackId!;
}

/** 单条容错迁移旧 `surfaceByStyle.v3` 存档条目至 `tuningByStyle.v4`。 */
export function migrateLegacySurfaceV3Entry(
  packId: string,
  rawEntry: unknown,
): Record<string, StyleTuningValue> | null {
  if (!isStylePackId(packId)) return null;
  if (!rawEntry || typeof rawEntry !== "object" || Array.isArray(rawEntry)) return null;

  const pack = resolveStylePack(packId);
  const rule = pack.legacyV3Migration;
  if (!rule) return null;

  const record = rawEntry as Record<string, unknown>;
  if (record.baseKind !== rule.expectedBaseKind) return null;

  const mapped: Record<string, unknown> = Object.create(null);
  for (const [legacyKey, nextKey] of Object.entries(rule.fieldMap)) {
    if (nextKey === "__proto__" || nextKey === "constructor" || nextKey === "prototype") continue;
    const val = record[legacyKey];
    if (typeof val === "number" && Number.isFinite(val)) {
      mapped[nextKey] = val;
    }
  }
  return sanitizeTuningValues(pack.tuningSchema, mapped);
}

export function subscribeStylePackRegistry(listener: StylePackRegistryListener): () => void {
  STYLE_PACK_REGISTRY_LISTENERS.add(listener);
  return () => {
    STYLE_PACK_REGISTRY_LISTENERS.delete(listener);
  };
}

function notifyStylePackRegistry(event: StylePackRegistryEvent): void {
  for (const listener of STYLE_PACK_REGISTRY_LISTENERS) {
    try {
      listener(event);
    } catch {
      // 单个订阅方异常不得阻断其余视图或兼容注册表同步
    }
  }
}

export function isStylePackId(value: string | null | undefined): value is StylePackId {
  if (!systemInitialized || typeof value !== "string") return false;
  return BUILTIN_STYLE_PACKS_MAP.has(value) || CUSTOM_STYLE_PACKS.has(value);
}

export function getAllStylePacks(): readonly StylePack[] {
  assertInitialized("getAllStylePacks");
  return cachedAllStylePacks;
}

export function resolveStylePack(
  id: string | null | undefined,
  extraPacks?: readonly StylePack[],
): StylePack {
  assertInitialized("resolveStylePack");
  if (typeof id === "string" && id) {
    const builtin = BUILTIN_STYLE_PACKS_MAP.get(id);
    if (builtin) return builtin;
    const registered = CUSTOM_STYLE_PACKS.get(id);
    if (registered) return registered;
    const extra = extraPacks?.find((p) => p.id === id);
    if (extra) return extra;
  }
  return BUILTIN_STYLE_PACKS_MAP.get(primaryStylePackId!)!;
}

/** 同步全部内置风格包、动态注册风格包及瞬时预览包的明暗双态 CSS 规则到 `<head>`。 */
export function syncDynamicStylePackSheet(transient?: StylePack): void {
  if (typeof document === "undefined" || !document.head) return;
  if (!systemInitialized && !transient) return;
  const rules: string[] = [];
  const seenIds = new Set<string>();
  for (const pack of BUILTIN_STYLE_PACKS_MAP.values()) {
    seenIds.add(pack.id);
    rules.push(buildStyleKitCssRule(pack));
  }
  for (const pack of CUSTOM_STYLE_PACKS.values()) {
    if (seenIds.has(pack.id)) continue;
    seenIds.add(pack.id);
    rules.push(buildStyleKitCssRule(pack));
  }
  if (transient && !seenIds.has(transient.id)) {
    rules.push(buildStyleKitCssRule(transient));
  }
  const existing = document.getElementById(DYNAMIC_STYLE_ELEMENT_ID) as HTMLStyleElement | null;
  if (rules.length === 0) {
    existing?.remove();
    return;
  }
  const el = existing ?? document.createElement("style");
  if (!existing) {
    el.id = DYNAMIC_STYLE_ELEMENT_ID;
    document.head.appendChild(el);
  }
  const cssText = rules.join("\n\n");
  if (el.textContent !== cssText) {
    el.textContent = cssText;
  }
}

/** 运行期动态注册自定义/外部 `StylePack`：全量 Fail-Closed 校验，失败抛 `StylePackValidationError` 且原子零变更。 */
export function registerStylePack(pack: StylePack): void {
  assertInitialized("registerStylePack");
  validateStylePackFull(pack);
  if (BUILTIN_STYLE_PACKS_MAP.has(pack.id)) {
    throw new StylePackValidationError(`Cannot overwrite built-in StylePack "${pack.id}"`, [
      {
        path: "id",
        code: "DUPLICATE_BUILTIN_ID",
        message: `"${pack.id}" is already registered as a built-in StylePack`,
      },
    ]);
  }
  CUSTOM_STYLE_PACKS.set(pack.id, pack);
  rebuildAllStylePacksSnapshot();
  syncDynamicStylePackSheet();
  notifyStylePackRegistry({ type: "register", id: pack.id });
}

/** 卸载动态注册的 `StylePack`：移除动态样式表，若当前已激活则完整回退至 `primaryPackId` 且不覆写存档。 */
export function unregisterStylePack(id: string): void {
  if (!systemInitialized) return;
  if (!CUSTOM_STYLE_PACKS.delete(id)) return;
  rebuildAllStylePacksSnapshot();
  syncDynamicStylePackSheet();
  resetDocumentToFallbackStylePack(id, BUILTIN_STYLE_PACKS_MAP.get(primaryStylePackId!)!);
  notifyStylePackRegistry({ type: "unregister", id });
}
