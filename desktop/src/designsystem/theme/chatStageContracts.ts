import type { CSSProperties, ReactNode, Ref } from "react";
import type { SurfaceSlot } from "./surfaceEngine";

/**
 * 聊天主舞台纯 Props 契约（归属 `designsystem/theme/`，零 store / shell / features / api / Tauri 依赖）：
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
  /** 是否允许聊天滚动内容穿透输入舱底部区域（如液态玻璃悬浮底栏） */
  readonly bleedsLiveContent: boolean;
  readonly focused?: boolean;
  readonly draggingOver?: boolean;
  readonly disabled?: boolean;
  /** 外层容器 DOM ref（供 ComposerBar 测量输入舱总高度同步时间线 bottomInset） */
  readonly containerRef?: Ref<HTMLDivElement>;
  /** 输入舱上方扩展区（任务状态条 / 排队队列 / 审批交互卡） */
  readonly topSlot?: ReactNode;
  /** 已暂存附件预览条 */
  readonly attachmentsSlot?: ReactNode;
  /** 主文本输入控件与隐藏文件选择器（自定义实现须保留 `data-chat-composer="true"` 契约） */
  readonly inputSlot: ReactNode;
  /** 底部左右操作按钮组 */
  readonly actionsSlot: ReactNode;
  /** 输入舱下方扩展区 */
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
  /** 呈现形态：`pill` 用于消息顶栏流程触发胶囊，`step` 用于执行过程面板单步折叠行 */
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
