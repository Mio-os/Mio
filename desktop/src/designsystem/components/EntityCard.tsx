import type { HTMLAttributes, ReactNode } from "react";
import { useStylePackControl } from "../theme/stylePackContext";

export interface EntityCardProps extends HTMLAttributes<HTMLDivElement> {
  children: ReactNode;
  interactive?: boolean;
  active?: boolean;
  padding?: "none" | "sm" | "md";
}

/** `EntityCard` 默认实现。 */
export function DefaultEntityCard({
  children,
  interactive = false,
  active = false,
  padding = "md",
  className = "",
  style,
  ...rest
}: EntityCardProps) {
  const padClass =
    padding === "none" ? "" : padding === "sm" ? "p-3" : "px-4 py-3.5";

  return (
    <div
      style={
        active
          ? {
              borderColor: "color-mix(in srgb, var(--mio-accent) 60%, transparent)",
              ...style,
            }
          : style
      }
      className={`mio-slot-card rounded-[var(--mio-radius-lg)] ${padClass} ${
        interactive ? "mio-pressable cursor-pointer" : ""
      } ${className}`}
      {...rest}
    >
      {children}
    </div>
  );
}

/**
 * 全站唯一标准列表/面板卡片（对齐安卓端 `EntityCard`，支持 `StylePack.controls.EntityCard` 覆写）：
 * 统一认领 `card` 材质槽，自动随当前风格包光学表面一致联动。
 */
export function EntityCard(props: EntityCardProps) {
  const Override = useStylePackControl("EntityCard");
  if (Override) return <Override {...props} />;
  return <DefaultEntityCard {...props} />;
}
