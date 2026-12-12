import type { HTMLAttributes, ReactNode } from "react";
import type { SurfaceSlot } from "@/designsystem/theme/surfaceEngine";

const SLOT_CLASS_MAP: Record<SurfaceSlot, string> = {
  panel: "mio-slot-panel",
  card: "mio-slot-card",
  float: "mio-slot-float",
  inset: "mio-slot-inset",
  assistantBubble: "mio-slot-assistant-bubble",
  userBubble: "mio-slot-user-bubble",
  pill: "mio-slot-pill",
  thinking: "mio-slot-thinking",
  codeBlock: "mio-slot-code-block",
};

export function surfaceSlotClass(slot: SurfaceSlot): string {
  return SLOT_CLASS_MAP[slot];
}

interface SurfaceProps extends HTMLAttributes<HTMLDivElement> {
  slot: SurfaceSlot;
  children: ReactNode;
}

/**
 * 桌面端唯一材质容器组件（1:1 对齐安卓 `Modifier.surface(SurfaceSlot.*)`）：
 * 所有结构面板、卡片、浮层与气泡均通过本组件或 `.mio-slot-*` 认领材质槽位，自动响应全局材质包切换。
 */
export function Surface({ slot, className = "", children, ...rest }: SurfaceProps) {
  return (
    <div className={`${SLOT_CLASS_MAP[slot]} ${className}`} {...rest}>
      {children}
    </div>
  );
}
