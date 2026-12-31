import type { ComponentPropsWithRef, ReactNode } from "react";
import type { SurfaceSlot } from "../core/surfaceEngine";

const SLOT_CLASS_MAP: Record<SurfaceSlot, string> = {
  assistantBubble: "mio-slot-assistant-bubble",
  userBubble: "mio-slot-user-bubble",
  composer: "mio-slot-composer",
  thinking: "mio-slot-thinking",
  summary: "mio-slot-summary",
  codeBlock: "mio-slot-code-block",
  details: "mio-slot-details",
  imageBlock: "mio-slot-image-block",
  snackbarSuccess: "mio-slot-snackbar-success",
  snackbarError: "mio-slot-snackbar-error",
  bottomBar: "mio-slot-bottom-bar",
  foldedBox: "mio-slot-folded-box",
  foldedBoxDialog: "mio-slot-folded-box-dialog",
  pill: "mio-slot-pill",
  card: "mio-slot-card",
  cardSelected: "mio-slot-card-selected",
  controlRaised: "mio-slot-control-raised",
  controlInset: "mio-slot-control-inset",
  dialogSurface: "mio-slot-dialog-surface",
  dialogInset: "mio-slot-dialog-inset",
  badge: "mio-slot-badge",
};

export type SurfaceTag =
  | "div"
  | "section"
  | "aside"
  | "header"
  | "footer"
  | "nav"
  | "article"
  | "pre"
  | "span";
export type SurfaceRadius = "none" | "xs" | "sm" | "md" | "lg" | "xl" | "pill";

const RADIUS_CLASS_MAP: Record<SurfaceRadius, string> = {
  none: "",
  xs: "rounded-[var(--mio-radius-xs)]",
  sm: "rounded-[var(--mio-radius-sm)]",
  md: "rounded-[var(--mio-radius-md)]",
  lg: "rounded-[var(--mio-radius-lg)]",
  xl: "rounded-[var(--mio-radius-xl)]",
  pill: "rounded-[var(--mio-radius-pill)]",
};

export function surfaceSlotClass(slot: SurfaceSlot): string {
  return SLOT_CLASS_MAP[slot];
}

export type SurfaceProps<T extends SurfaceTag = "div"> = {
  as?: T;
  slot: SurfaceSlot;
  radius?: SurfaceRadius;
  /** 强制实底不透明表面（用于覆盖在密集滚动正文之上的悬浮详情卡与状态胶囊，杜绝底文透字） */
  opaque?: boolean;
  /** 显式关闭当前容器的实时 backdrop-filter（用于平移缩放画板节点与嵌套卡片，保留半透底色与描边） */
  noBackdrop?: boolean;
  children?: ReactNode;
} & Omit<ComponentPropsWithRef<T>, "as" | "slot" | "children">;

/**
 * 桌面端唯一材质容器组件（1:1 对齐安卓 `Modifier.surface(SurfaceSlot.*)`，全 21 槽同构）：
 * 所有结构面板、卡片、浮层与气泡统一通过本组件认领材质槽位，自动响应全局材质包切换。
 */
export function Surface<T extends SurfaceTag = "div">({
  as,
  slot,
  radius = "none",
  opaque = false,
  noBackdrop = false,
  className = "",
  children,
  ...rest
}: SurfaceProps<T>) {
  const Tag = (as ?? "div") as "div";
  const rCls = RADIUS_CLASS_MAP[radius];
  const opaqueCls = opaque ? "mio-surface-opaque" : "";
  const noBackdropCls = noBackdrop ? "mio-no-backdrop" : "";
  return (
    <Tag
      data-surface-opaque={opaque ? "true" : undefined}
      className={`${SLOT_CLASS_MAP[slot]} ${opaqueCls} ${noBackdropCls} ${rCls} ${className}`.trim()}
      {...(rest as ComponentPropsWithRef<"div">)}
    >
      {children}
    </Tag>
  );
}
