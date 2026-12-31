import type { ComponentPropsWithRef, ReactNode } from "react";
import { useStylePackComposite } from "../core/stylePackContext";
import type { SurfaceSlot } from "../core/surfaceEngine";
import type { ButtonPressFeedback } from "./buttonBase";
import type { SurfaceRadius } from "./Surface";

export interface InteractiveSurfaceCardProps
  extends Omit<ComponentPropsWithRef<"button">, "slot"> {
  slot?: SurfaceSlot;
  radius?: SurfaceRadius;
  opaque?: boolean;
  noBackdrop?: boolean;
  pressFeedback?: ButtonPressFeedback;
  children?: ReactNode;
}

/** 块级富媒体/多行可点击卡片纯派发门面（直调当前激活 `StylePack.composites.InteractiveSurfaceCard`）。 */
export function InteractiveSurfaceCard(props: InteractiveSurfaceCardProps) {
  const Impl = useStylePackComposite("InteractiveSurfaceCard");
  return <Impl {...props} />;
}
