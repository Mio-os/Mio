import type { CSSProperties, ReactNode, Ref } from "react";
import type { SurfaceSlot } from "./surfaceEngine";

/**
 * 聊天主舞台纯 Props 契约（归属 `designsystem/core/`，零 store / shell / features / api / Tauri 依赖）：
 * - 所有 60Hz 流式状态、滚动引擎、历史前缀缓存与消息动作编排留守 `features/chat/`；
 * - 视觉结构通过 `StylePack.chatStage.{MessageFrame, ComposerChrome, ChatSidebarFrame, TurnProcessChrome}` 声明式接入；
 * - 全部 4 个槽位实现必须为模块级稳定组件引用，严禁在 render 内动态构造组件破坏 `React.memo`。
 */

export type ChatMessageRole = "User" | "Assistant" | "System";
export type ChatMessageBatchPosition = "solo" | "first" | "middle" | "last";

export interface ChatMessageFrameProps {
  readonly role: ChatMessageRole;
  readonly messageId: string;
  readonly showBubble: boolean;
  readonly streaming?: boolean;
  readonly surfaceSlot?: SurfaceSlot;
  readonly batchPosition?: ChatMessageBatchPosition;
  /** 过程时间线跳转锚点键；自定义实现必须透传至根元素 `data-prose-anchor={proseAnchor}` */
  readonly proseAnchor?: string;
  readonly headerSlot?: ReactNode;
  readonly footerSlot?: ReactNode;
  readonly className?: string;
  readonly style?: CSSProperties;
  readonly children?: ReactNode;
}

export interface ChatComposerChromeProps {
  readonly bleedsLiveContent: boolean;
  readonly focused?: boolean;
  readonly draggingOver?: boolean;
  readonly disabled?: boolean;
  readonly containerRef?: Ref<HTMLDivElement>;
  readonly topSlot?: ReactNode;
  readonly attachmentsSlot?: ReactNode;
  readonly inputSlot: ReactNode;
  readonly actionsSlot: ReactNode;
  readonly bottomSlot?: ReactNode;
  readonly className?: string;
}

export interface ChatSidebarFrameProps {
  readonly collapsed?: boolean;
  readonly mobile?: boolean;
  readonly floating?: boolean;
  readonly widthPx?: number;
  readonly resizeHandleSlot?: ReactNode;
  readonly headerSlot?: ReactNode;
  readonly searchSlot?: ReactNode;
  readonly contentSlot: ReactNode;
  readonly footerSlot?: ReactNode;
  readonly className?: string;
}

export type ChatTurnProcessVariant = "pill" | "step";

export interface ChatTurnProcessChromeProps {
  readonly variant?: ChatTurnProcessVariant;
  readonly label: string;
  readonly running: boolean;
  readonly failed?: boolean;
  readonly accent?: boolean;
  readonly interrupted?: boolean;
  readonly monospaceLabel?: boolean;
  readonly expanded: boolean;
  readonly onToggle: () => void;
  readonly testId?: string;
  readonly hasPrevStep?: boolean;
  readonly hasNextStep?: boolean;
  readonly isMobile?: boolean;
  readonly leadingSlot?: ReactNode;
  readonly trailingSlot?: ReactNode;
  readonly bodySlot?: ReactNode;
  readonly className?: string;
}
