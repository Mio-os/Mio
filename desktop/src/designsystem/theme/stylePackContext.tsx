import {
  createContext,
  useContext,
  useMemo,
  useSyncExternalStore,
  type ComponentType,
  type ReactNode,
} from "react";
import type { AppIconKey, AppIconSlotProps } from "../icons/AppIcons";
import type {
  StylePack,
  StylePackChatStage,
  StylePackControls,
  StylePackId,
  StylePackMotionTokens,
} from "./stylePack";
import {
  getActiveAppliedStylePack,
  getActiveAppliedStylePackSnapshot,
  subscribeActiveStylePack,
  subscribeActiveStylePackState,
} from "./stylePackApplier";
import {
  getAllStylePacks,
  resolveStylePack,
  subscribeStylePackRegistry,
} from "./stylePackRegistry";
import { sanitizeTuningValues, type StyleTuningValues } from "./styleTuning";

export interface StylePackContextValue {
  readonly pack: StylePack;
  readonly tuning: StyleTuningValues;
}

const StylePackContext = createContext<StylePackContextValue | null>(null);
const noopSubscribe = () => () => {};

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
 * 向子树覆写当前激活 `StylePack` 实例及经白名单清洗后的微调参数快照（用于 PreviewCard 或隔离测试子树）；
 * 未包裹 Provider 的常规业务与测试树自动经 `useSyncExternalStore` 订阅 `stylePackApplier` 全局激活态。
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
  const ctx = useContext(StylePackContext);
  const applied = useSyncExternalStore(
    ctx ? noopSubscribe : subscribeActiveStylePackState,
    getActiveAppliedStylePackSnapshot,
    getActiveAppliedStylePackSnapshot,
  );
  return ctx ?? applied;
}

export function useActiveStylePack(): StylePack {
  const ctx = useContext(StylePackContext);
  const applied = useSyncExternalStore(
    ctx ? noopSubscribe : subscribeActiveStylePack,
    getActiveAppliedStylePack,
    getActiveAppliedStylePack,
  );
  return ctx ? ctx.pack : applied;
}

export function useStylePack(): StylePack {
  return useActiveStylePack();
}

export function useStylePackTuning(): StyleTuningValues {
  return useStylePackContext().tuning;
}

/** 窄订阅单个图标槽位：仅在该键的 iconPack 覆盖引用变化时重渲染，避免无关切包/微调引起全站图标抖动。 */
export function useStylePackIcon(
  key: AppIconKey,
): ComponentType<AppIconSlotProps> | undefined {
  const ctx = useContext(StylePackContext);
  const applied = useSyncExternalStore(
    ctx ? noopSubscribe : subscribeActiveStylePack,
    () => getActiveAppliedStylePack().iconPack?.[key],
    () => getActiveAppliedStylePack().iconPack?.[key],
  );
  return ctx ? ctx.pack.iconPack?.[key] : applied;
}

/** 窄订阅单个控件覆盖槽位：仅在该控件覆盖引用变化时重渲染。 */
export function useStylePackControl<K extends keyof StylePackControls>(
  name: K,
): StylePackControls[K] {
  const ctx = useContext(StylePackContext);
  const applied = useSyncExternalStore(
    ctx ? noopSubscribe : subscribeActiveStylePack,
    () => getActiveAppliedStylePack().controls?.[name],
    () => getActiveAppliedStylePack().controls?.[name],
  );
  return ctx ? ctx.pack.controls?.[name] : applied;
}

/** 窄订阅单个聊天主舞台覆盖槽位：仅在该槽位组件引用变化时重渲染，避免内置风格互切触发 60Hz 时间线全量重绘。 */
export function useStylePackChatStage<K extends keyof StylePackChatStage>(
  slot: K,
): StylePackChatStage[K] {
  const ctx = useContext(StylePackContext);
  const applied = useSyncExternalStore(
    ctx ? noopSubscribe : subscribeActiveStylePack,
    () => getActiveAppliedStylePack().chatStage?.[slot],
    () => getActiveAppliedStylePack().chatStage?.[slot],
  );
  return ctx ? ctx.pack.chatStage?.[slot] : applied;
}

/** 窄订阅当前风格包动效协议令牌。 */
export function useStylePackMotion(): StylePackMotionTokens {
  const ctx = useContext(StylePackContext);
  const applied = useSyncExternalStore(
    ctx ? noopSubscribe : subscribeActiveStylePack,
    () => getActiveAppliedStylePack().tokens.motion,
    () => getActiveAppliedStylePack().tokens.motion,
  );
  return ctx ? ctx.pack.tokens.motion : applied;
}
