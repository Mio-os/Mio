import { useMemo, type ReactNode } from "react";
import { getShellCapabilities } from "@/api/capabilities";
import {
  AppIcons,
  packSupportsCapability,
  type ShellFrameModel,
  type ShellNavItem,
  type StyleKitChrome,
  type StylePack,
  type StylePackChromeMeta,
  type WindowControlsIcons,
} from "@/designsystem";
import { getAppPageTitle, getVisibleAppRoutes } from "@/shell/routeRegistry";
import { computeWindowFluid, type WindowFluidMetrics } from "@/shell/useWindowTier";
import type { AppPage } from "@/store/navStore";
import { useNodeStore } from "@/store/nodeStore";
import { usePetStore } from "@/store/petStore";
import { useEffectiveBackground } from "@/store/preferencesStore";
import { useThemeStore } from "@/store/themeStore";
import { useDesktopWindowChrome } from "./useDesktopWindowChrome";
import { useMobileComposerFocus } from "./useMobileComposerFocus";

export interface ShellFrameProps {
  activePage: AppPage;
  onSelectPage: (page: AppPage) => void;
  onPrefetchPage?: (page: AppPage) => void;
  fluid?: WindowFluidMetrics;
  chrome?: StyleKitChrome;
  leftSubtitle?: string;
  leftSlot?: ReactNode;
  rightSlot?: ReactNode;
  topBarSlot?: ReactNode;
  sidebarSlot?: ReactNode;
  backgroundSlot?: ReactNode;
  bannerSlot?: ReactNode;
  drawerOpen?: boolean;
  onCloseDrawer?: () => void;
  onLockSession?: () => void;
  children: ReactNode;
}

const DEFAULT_FLUID = computeWindowFluid(1200);

const WINDOW_CONTROLS_ICONS: WindowControlsIcons = Object.freeze({
  lock: AppIcons.Lock,
  minimize: AppIcons.Minus,
  maximize: AppIcons.WindowMaximize,
  restore: AppIcons.WindowRestore,
  close: AppIcons.Close,
});

/**
 * 桌面/移动双外壳 Headless 模型组装器（唯一 store / Tauri / 键盘避让 / 路由收敛口）：
 * 将全部运行时状态与操作回调转换为零依赖的纯 `ShellFrameModel` 投喂 `StylePack.chrome`。
 */
export function useShellFrameModel(
  props: ShellFrameProps,
  activePack: StylePack,
  options?: { forceMobile?: boolean },
): ShellFrameModel {
  const {
    activePage,
    onSelectPage,
    onPrefetchPage,
    fluid = DEFAULT_FLUID,
    chrome,
    leftSubtitle,
    leftSlot,
    rightSlot,
    topBarSlot,
    sidebarSlot,
    backgroundSlot,
    bannerSlot,
    drawerOpen,
    onCloseDrawer,
    onLockSession,
    children,
  } = props;

  const isMobile = options?.forceMobile ?? fluid.isMobile;
  const { isTauri, framelessWindow: showWindowControls, windowControlsSide } =
    getShellCapabilities();
  const serverInfo = useNodeStore((s) => s.serverInfo);
  const visibleRoutes = useMemo(() => getVisibleAppRoutes(serverInfo), [serverInfo]);
  const petRunning = usePetStore((s) => s.running);
  const togglePetRunning = usePetStore((s) => s.toggleRunning);
  const bg = useEffectiveBackground();
  const isDark = useThemeStore((s) => s.resolvedMode === "dark");
  const supportsWallpaper = packSupportsCapability(activePack, "wallpaper");

  const {
    maximized,
    schedulePrefetch,
    cancelPrefetch,
    handleMinimize,
    handleToggleMaximize,
    handleClose,
    handleHeaderMouseDown,
  } = useDesktopWindowChrome(activePage, onPrefetchPage);

  const hideBottomNav = useMobileComposerFocus(activePage, isMobile);

  const chromeMeta: StylePackChromeMeta = useMemo(
    () =>
      chrome
        ? {
            ...activePack.chromeMeta,
            topBarHeightPx: chrome.topBarHeightPx,
            frameOuterRadiusPx: chrome.frameOuterRadiusPx,
          }
        : activePack.chromeMeta,
    [activePack.chromeMeta, chrome],
  );

  const navItems: readonly ShellNavItem[] = useMemo(
    () =>
      visibleRoutes.map((route) => ({
        id: route.id,
        navLabel: route.navLabel,
        title: route.title,
        iconKey: route.icon,
        icon: AppIcons[route.icon],
        labelWidthPx: route.labelWidthPx,
        isCenterHome: route.isCenterHome,
        tooltip: route.tooltip,
        showStatusDot: route.id === "pets" && petRunning,
        statusDotLabel: route.id === "pets" ? "伙伴运行中" : undefined,
        onContextMenu:
          route.id === "pets"
            ? (e) => {
                e.preventDefault();
                togglePetRunning();
              }
            : undefined,
      })),
    [visibleRoutes, petRunning, togglePetRunning],
  );

  return {
    activeNavId: activePage,
    title: getAppPageTitle(activePage),
    navItems,
    onSelectNav: (id) => onSelectPage(id as AppPage),
    onPrefetchNav: onPrefetchPage ? (id) => onPrefetchPage(id as AppPage) : undefined,
    onSchedulePrefetchNav: (id) => schedulePrefetch(id as AppPage),
    onCancelPrefetchNav: cancelPrefetch,
    chromeMeta,
    fluid,
    isMobile,
    isTauri,
    hideBottomNav,
    bleedsLiveContent: chromeMeta.bleedsLiveContent,
    drawerOpen,
    onCloseDrawer,
    background: {
      bgMode: supportsWallpaper ? bg.bgMode : "default",
      bgSolidColor: bg.bgSolidColor,
      bgGradientId: bg.bgGradientId,
      bgOpacity: bg.bgOpacity,
      activeImageUrl: supportsWallpaper ? bg.activeImageUrl : "",
      isDark,
      supportsWallpaper,
    },
    windowControls: {
      isTauri,
      showWindowControls,
      windowControlsSide,
      maximized,
      icons: WINDOW_CONTROLS_ICONS,
      onLockSession,
      onMinimize: () => void handleMinimize(),
      onToggleMaximize: () => void handleToggleMaximize(),
      onClose: () => void handleClose(),
      onHeaderMouseDown: handleHeaderMouseDown,
    },
    WindowControlsComponent: activePack.chrome.WindowControls,
    leftSubtitle,
    showLeftSubtitle: activePage === "chat" && Boolean(leftSubtitle),
    leftSlot,
    rightSlot,
    topBarSlot,
    sidebarSlot,
    backgroundSlot,
    bannerSlot,
    children,
  };
}
