import type { ReactNode } from "react";
import { NativeButton } from "../../../components/buttonBase";
import type { WindowControlsModel } from "../../../core/shellContracts";
import { M3eIconButton } from "../controls/M3eActionControls";
import { M3E_ICON_PACK } from "../icons";

/**
 * Material 3 Expressive（`mio_m3e`）原生窗口控制按钮簇（100% 独立原生实现）：
 * - 圆形药丸轮廓 + 按压弹性形变至圆角方；
 * - 严格按 `side` 排列（左侧 `关闭 → 最小化 → 最大化 → 锁屏`；右侧 `锁屏 → 最小化 → 最大化 → 关闭`）。
 */
export function M3eWindowControls({
  side,
  showWindowControls,
  maximized,
  btnSizePx,
  gapPx,
  buttonStyle = "surface-pill",
  icons,
  onLockSession,
  onMinimize,
  onToggleMaximize,
  onClose,
}: WindowControlsModel) {
  if (!onLockSession && !showWindowControls) return null;

  const LockIcon = icons?.lock ?? M3E_ICON_PACK.Lock;
  const MinusIcon = icons?.minimize ?? M3E_ICON_PACK.Minus;
  const MaximizeIcon = icons?.maximize ?? M3E_ICON_PACK.WindowMaximize;
  const RestoreIcon = icons?.restore ?? M3E_ICON_PACK.WindowRestore;
  const CloseIcon = icons?.close ?? M3E_ICON_PACK.Close;

  const sizeStyle = { width: btnSizePx, height: btnSizePx };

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
        <M3eIconButton
          key={key}
          surfaceSlot="pill"
          shape="circle"
          label={label}
          title={title}
          onClick={onClick}
          style={sizeStyle}
          className={isClose ? "mio-win-close" : "mio-win-btn"}
        >
          {icon}
        </M3eIconButton>
      );
    }

    const toneCls =
      buttonStyle === "control-socket"
        ? isClose
          ? "mio-btn-secondary text-[var(--mio-danger)]"
          : "mio-btn-secondary mio-win-btn"
        : isClose
          ? "mio-win-close"
          : "mio-win-btn";

    return (
      <NativeButton
        key={key}
        onClick={onClick}
        aria-label={label}
        title={title}
        style={sizeStyle}
        className={`mio-tactile inline-flex shrink-0 cursor-pointer items-center justify-center rounded-mio-pill transition-[border-radius,background-color,color,transform] duration-mio-fast active:rounded-mio-sm ${toneCls}`}
      >
        {icon}
      </NativeButton>
    );
  };

  const lockBtn = onLockSession
    ? renderBtn(
        "lock",
        "锁屏",
        "立即锁屏 / 退出登录",
        onLockSession,
        <LockIcon className="h-mio-icon-xs w-mio-icon-xs" />,
      )
    : null;

  const minBtn = showWindowControls
    ? renderBtn(
        "min",
        "最小化",
        "最小化",
        onMinimize,
        <MinusIcon className="h-mio-icon-sm w-mio-icon-sm" />,
      )
    : null;

  const maxBtn = showWindowControls
    ? renderBtn(
        "max",
        maximized ? "还原窗口" : "最大化窗口",
        maximized ? "还原" : "最大化 / 全屏",
        onToggleMaximize,
        maximized ? (
          <RestoreIcon className="h-mio-icon-xs w-mio-icon-xs" />
        ) : (
          <MaximizeIcon className="h-mio-icon-xs w-mio-icon-xs" />
        ),
      )
    : null;

  const closeBtn = showWindowControls
    ? renderBtn(
        "close",
        "关闭窗口",
        "关闭",
        onClose,
        <CloseIcon className="h-mio-icon-sm w-mio-icon-sm" />,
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
      data-m3e-window-controls="true"
      data-window-controls-side={side}
      style={gapPx !== undefined ? { gap: `${gapPx}px` } : undefined}
      className={`flex shrink-0 items-center ${gapPx === undefined ? "gap-mio-xs" : ""}`.trim()}
    >
      {items}
    </div>
  );
}
