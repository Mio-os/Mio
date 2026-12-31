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
  StylePackBaselines,
  StylePackChatStage,
  StylePackControls,
  StylePackId,
  StylePackMotionTokens,
} from "./stylePack";
import type { StylePackComposites } from "./stylePackComposites";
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
): ComponentType<AppIconSlotProps> {
  const ctx = useContext(StylePackContext);
  const applied = useSyncExternalStore(
    ctx ? noopSubscribe : subscribeActiveStylePack,
    () => getActiveAppliedStylePack().iconPack[key],
    () => getActiveAppliedStylePack().iconPack[key],
  );
  return ctx ? ctx.pack.iconPack[key] : applied;
}

export function useStylePackControl<K extends keyof StylePackControls>(
  name: K,
): StylePackControls[K] {
  const ctx = useContext(StylePackContext);
  const applied = useSyncExternalStore(
    ctx ? noopSubscribe : subscribeActiveStylePack,
    () => getActiveAppliedStylePack().controls[name],
    () => getActiveAppliedStylePack().controls[name],
  );
  return ctx ? ctx.pack.controls[name] : applied;
}

export function useStylePackComposite<K extends keyof StylePackComposites>(
  name: K,
): StylePackComposites[K] {
  const ctx = useContext(StylePackContext);
  const applied = useSyncExternalStore(
    ctx ? noopSubscribe : subscribeActiveStylePack,
    () => getActiveAppliedStylePack().composites[name],
    () => getActiveAppliedStylePack().composites[name],
  );
  return ctx ? ctx.pack.composites[name] : applied;
}

export function useStylePackChatStage<K extends keyof StylePackChatStage>(
  slot: K,
): StylePackChatStage[K] {
  const ctx = useContext(StylePackContext);
  const applied = useSyncExternalStore(
    ctx ? noopSubscribe : subscribeActiveStylePack,
    () => getActiveAppliedStylePack().chatStage[slot],
    () => getActiveAppliedStylePack().chatStage[slot],
  );
  return ctx ? ctx.pack.chatStage[slot] : applied;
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

export function useStylePackBaseline<K extends keyof StylePackBaselines>(
  key: K,
): StylePackBaselines[K] {
  const ctx = useContext(StylePackContext);
  const applied = useSyncExternalStore(
    ctx ? noopSubscribe : subscribeActiveStylePack,
    () => getActiveAppliedStylePack().tokens.baselines[key],
    () => getActiveAppliedStylePack().tokens.baselines[key],
  );
  return ctx ? ctx.pack.tokens.baselines[key] : applied;
}
