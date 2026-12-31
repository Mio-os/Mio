import type { ReactNode } from "react";
import { NativeButton } from "../../../../components/buttonBase";
import type { WindowControlsModel } from "../../../../core/shellContracts";
import { EINK_FLAT_SURFACE_STYLE } from "../einkStyles";
import { EINK_ICON_PACK } from "../icons";

/**
 * 电子墨水屏（`dev_eink`）原生窗口控制与锁屏按钮簇：
 * 平直 1px 墨线扁平按键、0 阴影、0ms 直切，严格按 `side` 排序。
 */
export function EinkWindowControls({
  side,
  showWindowControls,
  maximized,
  btnSizePx,
  gapPx,
  icons,
  onLockSession,
  onMinimize,
  onToggleMaximize,
  onClose,
}: WindowControlsModel) {
  if (!onLockSession && !showWindowControls) return null;

  const LockIcon = icons?.lock ?? EINK_ICON_PACK.Lock;
  const MinusIcon = icons?.minimize ?? EINK_ICON_PACK.Minus;
  const MaximizeIcon = icons?.maximize ?? EINK_ICON_PACK.WindowMaximize;
  const RestoreIcon = icons?.restore ?? EINK_ICON_PACK.WindowRestore;
  const CloseIcon = icons?.close ?? EINK_ICON_PACK.Close;

  const renderBtn = (
    key: string,
    label: string,
    title: string,
    onClick: () => void,
    icon: ReactNode,
  ) => (
    <NativeButton
      key={key}
      onClick={onClick}
      aria-label={label}
      title={title}
      style={{
        ...EINK_FLAT_SURFACE_STYLE,
        width: btnSizePx,
        height: btnSizePx,
      }}
      className="inline-flex shrink-0 cursor-pointer items-center justify-center rounded-mio-xs text-[var(--mio-text)]"
    >
      {icon}
    </NativeButton>
  );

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
    ? renderBtn("min", "最小化", "最小化", onMinimize, <MinusIcon className="h-4 w-4" />)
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
    ? renderBtn("close", "关闭窗口", "关闭", onClose, <CloseIcon className="h-4 w-4" />)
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
