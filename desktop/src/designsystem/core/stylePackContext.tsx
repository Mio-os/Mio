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
  pack?: StylePack;
  packId?: StylePackId;
  tuning?: Record<string, unknown> | StyleTuningValues | null;
  children: ReactNode;
}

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

export function useStylePackControl<K extends keyof StylePackControls>(
  name: K,
): StylePackControls[K] {
  const ctx = useContext(StylePackContext);
  const readControl = (pack: StylePack): unknown =>
    pack.controls ? (pack.controls as Readonly<Record<string, unknown>>)[name] : undefined;
  const applied = useSyncExternalStore<unknown>(
    ctx ? noopSubscribe : subscribeActiveStylePack,
    () => readControl(getActiveAppliedStylePack()),
    () => readControl(getActiveAppliedStylePack()),
  );
  return (ctx ? readControl(ctx.pack) : applied) as StylePackControls[K];
}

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

export function useStylePackMotion(): StylePackMotionTokens {
  const ctx = useContext(StylePackContext);
  const applied = useSyncExternalStore(
    ctx ? noopSubscribe : subscribeActiveStylePack,
    () => getActiveAppliedStylePack().tokens.motion,
    () => getActiveAppliedStylePack().tokens.motion,
  );
  return ctx ? ctx.pack.tokens.motion : applied;
}
