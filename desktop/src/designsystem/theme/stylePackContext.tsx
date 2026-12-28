import {
  createContext,
  useContext,
  useMemo,
  useSyncExternalStore,
  type ReactNode,
} from "react";
import { DEFAULT_STYLE_PACK_ID, type StylePack, type StylePackId } from "./stylePack";
import {
  getAllStylePacks,
  resolveStylePack,
  subscribeStylePackRegistry,
} from "./stylePackRegistry";
import {
  defaultTuningValues,
  sanitizeTuningValues,
  type StyleTuningValues,
} from "./styleTuning";

export interface StylePackContextValue {
  readonly pack: StylePack;
  readonly tuning: StyleTuningValues;
}

const DEFAULT_PACK = resolveStylePack(DEFAULT_STYLE_PACK_ID);
const DEFAULT_CONTEXT_VALUE: StylePackContextValue = Object.freeze({
  pack: DEFAULT_PACK,
  tuning: Object.freeze(defaultTuningValues(DEFAULT_PACK.tuningSchema)),
});

const StylePackContext = createContext<StylePackContextValue>(DEFAULT_CONTEXT_VALUE);

export interface StylePackProviderProps {
  /** 直接传入已解析的 StylePack 实例（优先级高于 packId） */
  pack?: StylePack;
  /** 通过注册表按 ID 解析 StylePack（自动订阅动态注册/卸载事件） */
  packId?: StylePackId;
  /** 当前风格的原始微调参数（自动经 `sanitizeTuningValues` 白名单清洗） */
  tuning?: Record<string, unknown> | StyleTuningValues | null;
  children: ReactNode;
}

/**
 * 纯 `designsystem` 层 StylePack 上下文提供者（零 store 依赖）：
 * 向子树同步当前激活 `StylePack` 实例及经白名单清洗后的微调参数快照，
 * 供 Task D3/D4/D5 的控件、外壳与聊天舞台派发器消费。
 */
export function StylePackProvider({
  pack,
  packId,
  tuning,
  children,
}: StylePackProviderProps) {
  const registeredPacks = useSyncExternalStore(
    subscribeStylePackRegistry,
    getAllStylePacks,
    getAllStylePacks,
  );

  const resolvedPack = useMemo(
    () => pack ?? resolveStylePack(packId, registeredPacks),
    [pack, packId, registeredPacks],
  );

  const sanitizedTuning = useMemo(
    () => Object.freeze(sanitizeTuningValues(resolvedPack.tuningSchema, tuning)),
    [resolvedPack, tuning],
  );

  const value = useMemo<StylePackContextValue>(
    () => ({ pack: resolvedPack, tuning: sanitizedTuning }),
    [resolvedPack, sanitizedTuning],
  );

  return <StylePackContext.Provider value={value}>{children}</StylePackContext.Provider>;
}

export function useStylePackContext(): StylePackContextValue {
  return useContext(StylePackContext);
}

export function useStylePack(): StylePack {
  return useContext(StylePackContext).pack;
}

export function useStylePackTuning(): StyleTuningValues {
  return useContext(StylePackContext).tuning;
}
