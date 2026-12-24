import { AppIcons, Surface } from "@/designsystem";

export interface WindowControlsClusterProps {
  side: "left" | "right";
  showWindowControls: boolean;
  maximized: boolean;
  btnSizePx: string;
  gapPx?: number;
  /**
   * 按钮表面槽位模式：
   * - `"surface-pill"`：每枚圆钮独立认领 `<Surface slot="pill">`（画框凹耳模式）；
   * - `"control-socket"`：每枚圆钮认领标准次级控件插槽 `.mio-btn-secondary`（平顶母板模式，自动响应斜面外凸与按压内凹）；
   * - `"bare"`：置于外层悬浮胶囊岛内部，仅保留触感与语义悬停态（分离悬浮岛模式）。
   */
  buttonStyle?: "surface-pill" | "control-socket" | "bare";
  onLockSession?: () => void;
  onMinimize: () => void;
  onToggleMaximize: () => void;
  onClose: () => void;
}

/**
 * 桌面端跨外壳共用窗口控制与锁屏按钮簇：
 * 严格按 `shellCapabilities.windowControlsSide` 排列（macOS 左侧：`关闭 → 最小化 → 最大化 → 锁屏`；
 * Windows / Linux 右侧：`锁屏 → 最小化 → 最大化 → 关闭`），零具体风格类名硬编码。
 */
export function WindowControlsCluster({
  side,
  showWindowControls,
  maximized,
  btnSizePx,
  gapPx,
  buttonStyle = "bare",
  onLockSession,
  onMinimize,
  onToggleMaximize,
  onClose,
}: WindowControlsClusterProps) {
  if (!onLockSession && !showWindowControls) return null;

  const sizeStyle = { width: btnSizePx, height: btnSizePx };
  const baseBtnCls =
    "mio-tactile inline-flex shrink-0 cursor-pointer items-center justify-center rounded-full";

  const renderBtn = (
    key: string,
    label: string,
    title: string,
    onClick: () => void,
    icon: React.ReactNode,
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
        <AppIcons.Lock className="h-3.5 w-3.5" />,
      )
    : null;

  const minBtn = showWindowControls
    ? renderBtn(
        "min",
        "最小化",
        "最小化",
        onMinimize,
        <AppIcons.Minus className="h-4 w-4" />,
      )
    : null;

  const maxBtn = showWindowControls
    ? renderBtn(
        "max",
        maximized ? "还原窗口" : "最大化窗口",
        maximized ? "还原" : "最大化 / 全屏",
        onToggleMaximize,
        maximized ? (
          <AppIcons.WindowRestore className="h-3.5 w-3.5" />
        ) : (
          <AppIcons.WindowMaximize className="h-3.5 w-3.5" />
        ),
      )
    : null;

  const closeBtn = showWindowControls
    ? renderBtn(
        "close",
        "关闭窗口",
        "关闭",
        onClose,
        <AppIcons.Close className="h-4 w-4" />,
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
