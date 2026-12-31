import type { ReactNode } from "react";
import { NativeButton } from "../../../components/buttonBase";
import type { WindowControlsModel } from "../../../core/shellContracts";
import { FluidIconButton } from "../controls/FluidActionControls";
import { FLUID_ICON_PACK } from "../icons";

/**
 * Mio 流体画框（`mio_fluid`）原生窗口控制与锁屏按钮簇（纯 Props，100% 独立原生实现）：
 * 严格按 `side` 排列（左侧 `关闭 → 最小化 → 最大化 → 锁屏`；右侧 `锁屏 → 最小化 → 最大化 → 关闭`）。
 */
export function FluidWindowControls({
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

  const LockIcon = icons?.lock ?? FLUID_ICON_PACK.Lock;
  const MinusIcon = icons?.minimize ?? FLUID_ICON_PACK.Minus;
  const MaximizeIcon = icons?.maximize ?? FLUID_ICON_PACK.WindowMaximize;
  const RestoreIcon = icons?.restore ?? FLUID_ICON_PACK.WindowRestore;
  const CloseIcon = icons?.close ?? FLUID_ICON_PACK.Close;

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
        <FluidIconButton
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
        </FluidIconButton>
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
      <NativeButton
        key={key}
        onClick={onClick}
        aria-label={label}
        title={title}
        style={sizeStyle}
        className={`mio-tactile inline-flex shrink-0 cursor-pointer items-center justify-center rounded-mio-pill ${socketCls}`}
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
