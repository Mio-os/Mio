import type { HTMLAttributes, ReactNode } from "react";
import { useStylePackComposite, useStylePackControl } from "../core/stylePackContext";

export type BadgeTone = "neutral" | "accent" | "success" | "danger" | "warning" | "outline";
export type BadgeSize = "xs" | "sm";

export interface BadgeProps extends HTMLAttributes<HTMLSpanElement> {
  tone?: BadgeTone;
  size?: BadgeSize;
  pill?: boolean;
  mono?: boolean;
  children: ReactNode;
}

/** 全站唯一语义徽标/标签纯派发门面（直调当前激活 `StylePack.controls.Badge`）。 */
export function Badge(props: BadgeProps) {
  const Impl = useStylePackControl("Badge");
  return <Impl {...props} />;
}

export type StatusDotTone = "success" | "danger" | "accent" | "warning" | "muted";

export interface StatusDotProps {
  tone?: StatusDotTone;
  size?: "sm" | "md";
  pulse?: boolean;
  label?: string;
  className?: string;
}

/** 全站唯一状态指示圆点纯派发门面（直调当前激活 `StylePack.composites.StatusDot`）。 */
export function StatusDot(props: StatusDotProps) {
  const Impl = useStylePackComposite("StatusDot");
  return <Impl {...props} />;
}
