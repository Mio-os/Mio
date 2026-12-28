import { buildStyleKitCssRule, type StyleKitCssInput } from "./styleKitCssCompiler";
import {
  DEFAULT_STYLE_PACK_ID,
  type BuiltinStylePackId,
  type StylePack,
  type StylePackId,
} from "./stylePack";
import { fluidPack } from "./packs/fluid";
import { liquidGlassPack } from "./packs/liquid_glass";
import { neumorphismPack } from "./packs/neumorphism";

/**
 * 开放式 StylePack 唯一注册表（内核零具体风格分支）：
 * - 内置 3 套包（`mio_fluid` / `mio_neumorphism` / `mio_liquid_glass`）由 `packs/*` 独立自持；
 * - 运行期动态注册包经 `buildStyleKitCssRule` 自动向 `<head>` 投射明暗双态原生级联规则。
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

/** 同步动态注册风格包及瞬时预览包的明暗双态 CSS 规则到 `<head>`。 */
export function syncDynamicStylePackSheet(transient?: StyleKitCssInput): void {
  if (typeof document === "undefined" || !document.head) return;
  const rules: string[] = [];
  for (const pack of CUSTOM_STYLE_PACKS.values()) {
    rules.push(buildStyleKitCssRule(pack));
  }
  if (
    transient &&
    !isBuiltinStylePackId(transient.id) &&
    !CUSTOM_STYLE_PACKS.has(transient.id)
  ) {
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

/** 运行期动态注册自定义/外部 `StylePack`（自动注入明暗 CSS 规则并同步兼容注册表）。 */
export function registerStylePack(pack: StylePack): void {
  const id = typeof pack.id === "string" ? pack.id.trim() : "";
  if (!id || isBuiltinStylePackId(id) || /[\x00-\x1f\x7f]/.test(id)) return;
  const normalized = id === pack.id ? pack : { ...pack, id };
  CUSTOM_STYLE_PACKS.set(id, normalized);
  rebuildAllStylePacksSnapshot();
  syncDynamicStylePackSheet();
  notifyStylePackRegistry({ type: "register", id });
}

/** 卸载动态注册的 `StylePack`：移除其动态样式表并在必要时回退文档属性至默认包。 */
export function unregisterStylePack(id: string): void {
  if (!CUSTOM_STYLE_PACKS.delete(id)) return;
  rebuildAllStylePacksSnapshot();
  syncDynamicStylePackSheet();
  if (typeof document !== "undefined" && document.documentElement.dataset.styleKit === id) {
    const fallback = BUILTIN_STYLE_PACKS[DEFAULT_STYLE_PACK_ID];
    const root = document.documentElement;
    root.dataset.styleKit = fallback.id;
    root.dataset.shellVariant = fallback.chromeMeta.shellVariant ?? "folder_frame";
    root.dataset.groupCard = fallback.tokens.groupCardVariant;
    root.dataset.cornerCurve = fallback.tokens.cornerCurve;
    root.dataset.canvasTheme = "standard";
    root.dataset.chromeBlur = "background_only";
    root.dataset.suspendsWallpaper = fallback.suspensions.suspendWallpaper ? "true" : "false";
    for (let i = root.style.length - 1; i >= 0; i--) {
      const prop = root.style.item(i);
      if (/^--mio-(?:neu|lg|pack)-/.test(prop)) {
        root.style.removeProperty(prop);
      }
    }
  }
  notifyStylePackRegistry({ type: "unregister", id });
}
