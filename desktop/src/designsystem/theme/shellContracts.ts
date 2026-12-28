import type { ComponentType, MouseEvent, ReactNode } from "react";
import type { AppIconName, AppIconSlotProps } from "../icons/AppIcons";
import type { StylePackChromeMeta } from "./stylePack";

/**
 * 桌面与移动双外壳及锁屏纯 Props 契约（归属 `designsystem/theme/`，零 store / shell / features / api / Tauri 依赖）：
 * - 全部状态、窗口 IPC、401 清理、键盘避让与数据获取留守 `shell/` Headless 控制器；
 * - 视觉壳体通过 `StylePack.chrome.{DesktopShell, MobileShell, LockscreenShell, WindowControls}` 声明式接入。
 */

export interface ShellFluidMetrics {
  readonly width: number;
  readonly viewportWidth: number;
  readonly isMobile: boolean;
  readonly fluidT: number;
  readonly labelT: number;
  readonly labelOpacity: number;
  readonly titleT: number;
  readonly titleOpacity: number;
  readonly curveWidth: number;
  readonly leftEarWidth: number;
  readonly rightEarWidth: number;
  readonly framePadX: number;
  readonly framePadTop: number;
  readonly navHeight: number;
  readonly navGap: number;
  readonly buttonSize: number;
  readonly iconSize: number;
  readonly sidebarAllowed: boolean;
}

export type ShellBackgroundMode = "default" | "solid" | "gradient" | "image";

export interface ShellBackgroundState {
  readonly bgMode: ShellBackgroundMode;
  readonly bgSolidColor: string;
  readonly bgGradientId: string;
  readonly bgOpacity: number;
  readonly activeImageUrl: string;
  readonly isDark: boolean;
  readonly suspendsWallpaper: boolean;
}

export interface ShellNavItem {
  readonly id: string;
  readonly navLabel: string;
  readonly title: string;
  readonly iconKey: AppIconName;
  /** 外层 Headless 控制器注入的稳定图标槽组件（自动响应 StylePack.iconPack 且保持 designsystem 0 环 DAG） */
  readonly icon: ComponentType<AppIconSlotProps>;
  readonly labelWidthPx: number;
  readonly isCenterHome?: boolean;
  readonly tooltip?: string;
  readonly showStatusDot?: boolean;
  readonly statusDotLabel?: string;
  readonly onContextMenu?: (e: MouseEvent) => void;
}

export type WindowControlsSide = "left" | "right";
export type WindowControlsButtonStyle = "surface-pill" | "control-socket" | "bare";

export interface WindowControlsIcons {
  readonly lock: ComponentType<AppIconSlotProps>;
  readonly minimize: ComponentType<AppIconSlotProps>;
  readonly maximize: ComponentType<AppIconSlotProps>;
  readonly restore: ComponentType<AppIconSlotProps>;
  readonly close: ComponentType<AppIconSlotProps>;
}

export interface WindowControlsModel {
  readonly side: WindowControlsSide;
  readonly showWindowControls: boolean;
  readonly maximized: boolean;
  readonly btnSizePx: string;
  readonly gapPx?: number;
  /**
   * 按钮表面槽位模式：
   * - `"surface-pill"`：每枚圆钮独立认领 `<Surface slot="pill">`（画框凹耳模式）；
   * - `"control-socket"`：每枚圆钮认领标准次级控件插槽 `.mio-btn-secondary`（平顶母板模式）；
   * - `"bare"`：置于外层悬浮胶囊岛内部，仅保留触感与语义悬停态（分离悬浮岛模式）。
   */
  readonly buttonStyle?: WindowControlsButtonStyle;
  readonly icons?: Partial<WindowControlsIcons>;
  readonly onLockSession?: () => void;
  readonly onMinimize: () => void;
  readonly onToggleMaximize: () => void;
  readonly onClose: () => void;
}

export interface ShellWindowChromeActions {
  readonly isTauri: boolean;
  readonly showWindowControls: boolean;
  readonly windowControlsSide: WindowControlsSide;
  readonly maximized: boolean;
  readonly icons: WindowControlsIcons;
  readonly onLockSession?: () => void;
  readonly onMinimize: () => void;
  readonly onToggleMaximize: () => void;
  readonly onClose: () => void;
  readonly onHeaderMouseDown: (e: MouseEvent) => void;
}

/** 桌面与移动壳共用的纯 Props 数据、回调与插槽契约。 */
export interface ShellFrameModel {
  readonly activeNavId: string;
  readonly title: string;
  readonly navItems: readonly ShellNavItem[];
  readonly onSelectNav: (id: string) => void;
  readonly onPrefetchNav?: (id: string) => void;
  readonly onSchedulePrefetchNav?: (id: string) => void;
  readonly onCancelPrefetchNav?: () => void;
  readonly chromeMeta: StylePackChromeMeta;
  readonly fluid: ShellFluidMetrics;
  readonly isMobile: boolean;
  readonly isTauri: boolean;
  readonly hideBottomNav: boolean;
  readonly bleedsLiveContent: boolean;
  readonly drawerOpen?: boolean;
  readonly onCloseDrawer?: () => void;
  readonly background: ShellBackgroundState;
  readonly windowControls: ShellWindowChromeActions;
  readonly WindowControlsComponent?: ComponentType<WindowControlsModel>;
  readonly leftSubtitle?: string;
  readonly showLeftSubtitle?: boolean;
  readonly leftSlot?: ReactNode;
  readonly rightSlot?: ReactNode;
  readonly topBarSlot?: ReactNode;
  readonly sidebarSlot?: ReactNode;
  readonly backgroundSlot?: ReactNode;
  readonly bannerSlot?: ReactNode;
  readonly contentSlot?: ReactNode;
  readonly children?: ReactNode;
}

export type LockscreenPhase =
  | "idle"
  | "checking"
  | "setup_required"
  | "locked"
  | "totp_required";

export interface LockscreenStatusSnapshot {
  readonly nodeName: string;
  readonly displayName: string;
  readonly hasAvatar: boolean;
  readonly avatarUrl: string | null;
  readonly requiresSetupCode: boolean;
  readonly totpEnabled: boolean;
}

export interface LockscreenIcons {
  readonly lightMode: ComponentType<AppIconSlotProps>;
  readonly darkMode: ComponentType<AppIconSlotProps>;
  readonly lock: ComponentType<AppIconSlotProps>;
  readonly refresh: ComponentType<AppIconSlotProps>;
  readonly loading: ComponentType<AppIconSlotProps>;
  readonly close: ComponentType<AppIconSlotProps>;
}

/** 锁屏 6 态（5 拦截态 + 控制器直通放行态）纯 Props 数据、回调与插槽契约。 */
export interface LockscreenModel {
  readonly phase: LockscreenPhase;
  readonly status: LockscreenStatusSnapshot | null;
  readonly nodeName: string;
  readonly displayName: string;
  readonly avatarUrl: string | null;
  readonly clockLabel: string;
  readonly hasWallpaper: boolean;
  readonly isDark: boolean;
  readonly isBusy: boolean;
  readonly lockedOut: boolean;
  readonly retryAfterSeconds: number;
  readonly loginOpen: boolean;
  readonly errorMessage: string | null;
  readonly onToggleColorMode: () => void;
  readonly onOpenLogin: () => void;
  readonly onCloseLogin: () => void;
  readonly onClearError: () => void;
  readonly onRetryBootstrap: () => void;
  readonly onUnlock: (username: string, password: string, remember?: boolean) => Promise<boolean>;
  readonly onSetup: (payload: {
    username: string;
    password: string;
    setupCode?: string;
    remember?: boolean;
  }) => Promise<boolean>;
  readonly onVerifyTotp: (code: string) => Promise<boolean>;
  readonly onCancelTotp: () => void;
  readonly icons: LockscreenIcons;
  readonly backgroundSlot: ReactNode;
  readonly brandSlot: ReactNode;
  readonly formSlot: ReactNode;
}
