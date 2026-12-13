import type { HTMLAttributes, ReactNode } from "react";

interface EntityCardProps extends HTMLAttributes<HTMLDivElement> {
  children: ReactNode;
  interactive?: boolean;
  active?: boolean;
  padding?: "none" | "sm" | "md";
}

/**
 * 全站唯一标准列表/面板卡片（对齐安卓端 `EntityCard`）：
 * 统一认领 `card` 材质槽，自动随全局「毛玻璃 / 细颗粒 / 极简纯色」材质包一致联动。
 */
export function EntityCard({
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
              background:
                "color-mix(in srgb, var(--mio-accent-soft) 36%, var(--mio-slot-card-bg))",
              borderColor: "color-mix(in srgb, var(--mio-accent) 60%, transparent)",
              boxShadow:
                "var(--mio-highlight-top), 0 6px 18px -6px color-mix(in srgb, var(--mio-accent) 26%, transparent)",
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
