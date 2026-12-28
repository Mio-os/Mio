import { fluidPack } from "./packs/fluid";
import { liquidGlassPack } from "./packs/liquid_glass";
import { neumorphismPack } from "./packs/neumorphism";
import { buildStyleKitCssRule } from "./styleKitCssCompiler";
import {
  DEFAULT_STYLE_PACK_ID,
  type BuiltinStylePackId,
  type StylePack,
  type StylePackId,
} from "./stylePack";
import {
  sanitizeTuningValues,
  type StyleTuningValue,
} from "./styleTuning";
import {
  registerDefaultFallbackStylePack,
  registerDynamicStyleSheetSync,
  resetDocumentToFallbackStylePack,
} from "./stylePackApplier";

/**
 * 开放式 StylePack 唯一注册表（内核零具体风格分支）：
 * - 内置 3 套包（`mio_fluid` / `mio_neumorphism` / `mio_liquid_glass`）由 `packs/*` 独立自持；
 * - 运行期动态注册包经 `isSyntacticallySafeStyleKitId` 防原型污染校验，并由 `buildStyleKitCssRule`
 *   自动向 `<head>` 投射明暗双态原生级联规则。
 */

export const BUILTIN_STYLE_PACKS: Readonly<Record<BuiltinStylePackId, StylePack>> = Object.freeze({
  mio_fluid: fluidPack,
  mio_neumorphism: neumorphismPack,
  mio_liquid_glass: liquidGlassPack,
});

export const STYLE_PACK_LIST: readonly StylePack[] = Object.freeze([
  fluidPack,
  neumorphismPack,
  liquidGlassPack,
]);

const CUSTOM_STYLE_PACKS = new Map<string, StylePack>();
const DYNAMIC_STYLE_ELEMENT_ID = "mio-dynamic-style-kits";
const FORBIDDEN_STYLE_ID_KEYS = new Set(["__proto__", "constructor", "prototype"]);

export interface StylePackRegistryEvent {
  readonly type: "register" | "unregister";
  readonly id: string;
}

type StylePackRegistryListener = (event: StylePackRegistryEvent) => void;
const STYLE_PACK_REGISTRY_LISTENERS = new Set<StylePackRegistryListener>();
let cachedAllStylePacks: readonly StylePack[] = STYLE_PACK_LIST;

function rebuildAllStylePacksSnapshot(): void {
  cachedAllStylePacks =
    CUSTOM_STYLE_PACKS.size === 0
      ? STYLE_PACK_LIST
      : Object.freeze([...STYLE_PACK_LIST, ...CUSTOM_STYLE_PACKS.values()]);
}

/** 唯一权威风格包 ID 语法安全校验：先拦截控制字符，再拦截空串、超长（>128）与原型污染键。 */
export function isSyntacticallySafeStyleKitId(raw: unknown): raw is string {
  if (typeof raw !== "string") return false;
  if (/[\x00-\x1f\x7f]/.test(raw)) return false;
  const trimmed = raw.trim();
  return (
    trimmed.length > 0 &&
    trimmed.length <= 128 &&
    !FORBIDDEN_STYLE_ID_KEYS.has(trimmed)
  );
}

/**
 * 单条容错迁移旧 `surfaceByStyle.v3` 存档条目至 `tuningByStyle.v4`：
 * 通用读取目标风格包自持的 `pack.legacyV3Migration` 规则（内核零具体风格键名与旧 `baseKind` 硬编码），
 * 仅当旧条目 `baseKind` 与目标包声明一致时按白名单映射有限浮点值并过 `sanitizeTuningValues` 清洗；
 * 跨基底或损坏条目一律静默忽略返回 `null`。
 */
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

  const mapped: Record<string, unknown> = {};
  for (const [legacyKey, nextKey] of Object.entries(rule.fieldMap)) {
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

export function isBuiltinStylePackId(
  value: string | null | undefined,
): value is BuiltinStylePackId {
  return (
    typeof value === "string" &&
    Object.prototype.hasOwnProperty.call(BUILTIN_STYLE_PACKS, value)
  );
}

export function isStylePackId(value: string | null | undefined): value is StylePackId {
  return (
    typeof value === "string" &&
    (isBuiltinStylePackId(value) || CUSTOM_STYLE_PACKS.has(value))
  );
}

export function getAllStylePacks(): readonly StylePack[] {
  return cachedAllStylePacks;
}

export function resolveStylePack(
  id: string | null | undefined,
  extraPacks?: readonly StylePack[],
): StylePack {
  if (typeof id === "string" && id) {
    if (isBuiltinStylePackId(id)) return BUILTIN_STYLE_PACKS[id];
    const registered = CUSTOM_STYLE_PACKS.get(id);
    if (registered) return registered;
    const extra = extraPacks?.find((p) => p.id === id);
    if (extra) return extra;
  }
  return BUILTIN_STYLE_PACKS[DEFAULT_STYLE_PACK_ID];
}

/** 同步全部内置风格包、动态注册风格包及瞬时预览包的明暗双态 CSS 规则到 `<head>`。 */
export function syncDynamicStylePackSheet(transient?: StylePack): void {
  if (typeof document === "undefined" || !document.head) return;
  const rules: string[] = [];
  const seenIds = new Set<string>();
  for (const pack of STYLE_PACK_LIST) {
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

registerDefaultFallbackStylePack(fluidPack);
registerDynamicStyleSheetSync((pack) => {
  syncDynamicStylePackSheet(pack);
});
syncDynamicStylePackSheet();

/** 运行期动态注册自定义/外部 `StylePack`（经语法安全校验并自动注入明暗 CSS 规则）。 */
export function registerStylePack(pack: StylePack): void {
  if (!isSyntacticallySafeStyleKitId(pack.id)) return;
  const id = pack.id.trim();
  if (isBuiltinStylePackId(id)) return;
  const normalized = id === pack.id ? pack : { ...pack, id };
  CUSTOM_STYLE_PACKS.set(id, normalized);
  rebuildAllStylePacksSnapshot();
  syncDynamicStylePackSheet();
  notifyStylePackRegistry({ type: "register", id });
}

/** 卸载动态注册的 `StylePack`：移除动态样式表，若当前已激活则完整回退默认包与 DOM 状态。 */
export function unregisterStylePack(id: string): void {
  if (!CUSTOM_STYLE_PACKS.delete(id)) return;
  rebuildAllStylePacksSnapshot();
  syncDynamicStylePackSheet();
  resetDocumentToFallbackStylePack(id, BUILTIN_STYLE_PACKS[DEFAULT_STYLE_PACK_ID]);
  notifyStylePackRegistry({ type: "unregister", id });
}
