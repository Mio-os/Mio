import { useState } from "react";
import { buildLockWallpaperUrl, isBrowserWebRuntime, type WebAuthStatus } from "@/api/webAuth";
import {
  ImageWithFallback,
  packSupportsCapability,
  resolveGradientPreset,
  useActiveStylePack,
} from "@/designsystem";
import { useEffectiveBackground, usePreferencesStore } from "@/store/preferencesStore";
import { useThemeStore } from "@/store/themeStore";
import { readCachedLockWallpaper } from "@/store/wallpaperStorage";

export interface LockscreenBackdropState {
  readonly activeImageUrl: string;
  readonly hasWallpaper: boolean;
  readonly supportsWallpaper: boolean;
  readonly effectiveOpacity: number;
  readonly effectiveMode: "default" | "solid" | "gradient" | "image";
  readonly customFillStyle?: { background: string };
  readonly markServerLockFailed: () => void;
}

/**
 * 锁屏壁纸状态解析 Hook（单一真相源，仅在锁屏拦截态挂载，放行态零订阅与零同步存储读取）：
 * - 仅在首屏 status 尚未返回（checking 态 `status === null`）时使用同源上次缓存的锁屏壁纸提示防纯色闪烁；
 * - `status` 一旦返回（含 `--hide-lock-profile` 或关闭锁屏展示时 `lockWallpaper === null`）严格以服务端为准；
 * - 单源消费当前激活风格包的 `packSupportsCapability(activePack, "wallpaper")` 决定是否展示锁屏壁纸。
 */
export function useLockscreenBackdropState(
  status: WebAuthStatus | null,
  supportsWallpaperOverride?: boolean,
): LockscreenBackdropState {
  const bg = useEffectiveBackground();
  const isDark = useThemeStore((s) => s.resolvedMode === "dark");
  const activePack = useActiveStylePack();
  const supportsWallpaper =
    supportsWallpaperOverride ?? packSupportsCapability(activePack, "wallpaper");
  const activeGradient = resolveGradientPreset(bg.bgGradientId);
  const [failedLockKey, setFailedLockKey] = useState("");

  const lockMeta = status === null ? readCachedLockWallpaper() : status.lockWallpaper;
  const viewportSlot = usePreferencesStore((s) => s.viewportSlot);
  const isPortrait = viewportSlot === "portrait";
  const serverLockSlot =
    supportsWallpaper && lockMeta && (lockMeta.hasLandscape || lockMeta.hasPortrait)
      ? isPortrait
        ? lockMeta.hasPortrait
          ? { slot: "portrait" as const, ver: lockMeta.portraitVersion }
          : { slot: "landscape" as const, ver: lockMeta.landscapeVersion }
        : lockMeta.hasLandscape
          ? { slot: "landscape" as const, ver: lockMeta.landscapeVersion }
          : { slot: "portrait" as const, ver: lockMeta.portraitVersion }
      : null;

  const lockSlotKey = serverLockSlot ? `${serverLockSlot.slot}:${serverLockSlot.ver}` : "";
  const serverLockUrl =
    serverLockSlot && failedLockKey !== lockSlotKey
      ? buildLockWallpaperUrl(serverLockSlot.slot, serverLockSlot.ver)
      : "";

  const inWeb = isBrowserWebRuntime();
  const activeImageUrl =
    serverLockUrl ||
    (!inWeb && supportsWallpaper && bg.bgMode === "image" ? bg.activeImageUrl : "");
  const effectiveOpacity = serverLockUrl ? (lockMeta?.imageOpacity ?? 0.32) : bg.bgOpacity;
  const effectiveMode = serverLockUrl
    ? "image"
    : inWeb || !supportsWallpaper
      ? "default"
      : bg.bgMode;

  const customFillStyle =
    effectiveMode === "solid"
      ? { background: bg.bgSolidColor }
      : effectiveMode === "gradient"
        ? { background: isDark ? activeGradient.darkCss : activeGradient.lightCss }
        : undefined;

  return {
    activeImageUrl,
    hasWallpaper: Boolean(activeImageUrl),
    supportsWallpaper,
    effectiveOpacity,
    effectiveMode,
    customFillStyle,
    markServerLockFailed: () => {
      if (serverLockUrl && lockSlotKey) setFailedLockKey(lockSlotKey);
    },
  };
}

export function LockScreenBackdropView({ state }: { state: LockscreenBackdropState }) {
  const ambientOrbs = (
    <div className="mio-lock-ambient-orbs">
      <div className="mio-lock-orb mio-lock-orb-a" />
      <div className="mio-lock-orb mio-lock-orb-b" />
    </div>
  );

  return (
    <div
      aria-hidden="true"
      style={state.customFillStyle}
      className={`pointer-events-none fixed inset-0 select-none overflow-hidden ${
        state.effectiveMode === "default" || state.effectiveMode === "image" ? "mio-bg-canvas" : ""
      }`}
    >
      <ImageWithFallback
        src={state.activeImageUrl}
        alt=""
        draggable={false}
        onError={state.markServerLockFailed}
        style={{ opacity: state.effectiveOpacity }}
        className="h-full w-full select-none object-cover"
        fallback={state.supportsWallpaper ? ambientOrbs : null}
      />
    </div>
  );
}

export function LockScreenThemeBackdrop({ status }: { status: WebAuthStatus | null }) {
  const state = useLockscreenBackdropState(status);
  return <LockScreenBackdropView state={state} />;
}
