import type { ReactNode } from "react";
import { Surface } from "../../../components/Surface";
import type { AppIconSlotProps } from "../../../icons/AppIcons";
import type { WindowControlsModel } from "../../shellContracts";

export type WindowControlsClusterProps = WindowControlsModel;

function FallbackLockIcon({ className }: AppIconSlotProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" aria-hidden="true" className={className}>
      <rect x="4" y="11" width="16" height="10" rx="2" />
      <path d="M8 11V7a4 4 0 0 1 8 0v4" />
    </svg>
  );
}

function FallbackMinusIcon({ className }: AppIconSlotProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" aria-hidden="true" className={className}>
      <path d="M5 12h14" />
    </svg>
  );
}

function FallbackMaximizeIcon({ className }: AppIconSlotProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" aria-hidden="true" className={className}>
      <rect x="4" y="4" width="16" height="16" rx="2" />
    </svg>
  );
}

function FallbackRestoreIcon({ className }: AppIconSlotProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" aria-hidden="true" className={className}>
      <rect x="8" y="8" width="12" height="12" rx="2" />
      <path d="M4 16V6a2 2 0 0 1 2-2h10" />
    </svg>
  );
}

function FallbackCloseIcon({ className }: AppIconSlotProps) {
  return (
    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" aria-hidden="true" className={className}>
      <path d="M6 6l12 12M18 6 6 18" />
    </svg>
  );
}

/**
 * 桌面端跨外壳共用窗口控制与锁屏按钮簇（纯 Props 叶子组件，零 store / context / 派发壳依赖）：
 * 严格按 `side` 排列（macOS 左侧：`关闭 → 最小化 → 最大化 → 锁屏`；
 * Windows / Linux 右侧：`锁屏 → 最小化 → 最大化 → 关闭`），零具体风格类名硬编码。
 */
export function WindowControlsCluster({
  side,
  showWindowControls,
  maximized,
  btnSizePx,
  gapPx,
  buttonStyle = "bare",
  icons,
  onLockSession,
  onMinimize,
  onToggleMaximize,
  onClose,
}: WindowControlsModel) {
  if (!onLockSession && !showWindowControls) return null;

  const LockIcon = icons?.lock ?? FallbackLockIcon;
  const MinusIcon = icons?.minimize ?? FallbackMinusIcon;
  const MaximizeIcon = icons?.maximize ?? FallbackMaximizeIcon;
  const RestoreIcon = icons?.restore ?? FallbackRestoreIcon;
  const CloseIcon = icons?.close ?? FallbackCloseIcon;

  const sizeStyle = { width: btnSizePx, height: btnSizePx };
  const baseBtnCls =
    "mio-tactile inline-flex shrink-0 cursor-pointer items-center justify-center rounded-mio-pill";

  const renderBtn = (
    key: string,
    label: string,
    title: string,
    onClick: () => void,
    icon: ReactNode,
    isClose = false,
  ) => {
    if (buttonStyle === "surface-pill") {
      return (
        <Surface
          key={key}
          as="button"
          type="button"
          slot="pill"
          onClick={onClick}
          aria-label={label}
          title={title}
          style={sizeStyle}
          className={`${baseBtnCls} ${isClose ? "mio-win-close" : "mio-win-btn"}`}
        >
          {icon}
        </Surface>
      );
    }
    const socketCls =
      buttonStyle === "control-socket"
        ? isClose
          ? "mio-btn-secondary text-[var(--mio-danger)]"
          : "mio-btn-secondary mio-win-btn"
        : isClose
          ? "mio-win-close"
          : "mio-win-btn";
    return (
      <button
        key={key}
        type="button"
        onClick={onClick}
        aria-label={label}
        title={title}
        style={sizeStyle}
        className={`${baseBtnCls} ${socketCls}`}
      >
        {icon}
      </button>
    );
  };

  const lockBtn = onLockSession
    ? renderBtn(
        "lock",
        "锁屏",
        "立即锁屏 / 退出登录",
        onLockSession,
        <LockIcon className="h-3.5 w-3.5" />,
      )
    : null;

  const minBtn = showWindowControls
    ? renderBtn(
        "min",
        "最小化",
        "最小化",
        onMinimize,
        <MinusIcon className="h-4 w-4" />,
      )
    : null;

  const maxBtn = showWindowControls
    ? renderBtn(
        "max",
        maximized ? "还原窗口" : "最大化窗口",
        maximized ? "还原" : "最大化 / 全屏",
        onToggleMaximize,
        maximized ? (
          <RestoreIcon className="h-3.5 w-3.5" />
        ) : (
          <MaximizeIcon className="h-3.5 w-3.5" />
        ),
      )
    : null;

  const closeBtn = showWindowControls
    ? renderBtn(
        "close",
        "关闭窗口",
        "关闭",
        onClose,
        <CloseIcon className="h-4 w-4" />,
        true,
      )
    : null;

  const items =
    side === "left"
      ? [closeBtn, minBtn, maxBtn, lockBtn]
      : [lockBtn, minBtn, maxBtn, closeBtn];

  return (
    <div
      data-no-drag
      data-window-controls-side={side}
      style={gapPx !== undefined ? { gap: `${gapPx}px` } : undefined}
      className={`flex shrink-0 items-center ${gapPx === undefined ? "gap-mio-xs" : ""}`.trim()}
    >
      {items}
    </div>
  );
}
