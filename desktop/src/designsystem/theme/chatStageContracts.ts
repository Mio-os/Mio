import type { CSSProperties, ReactNode, Ref } from "react";
import type { SurfaceSlot } from "./surfaceEngine";

/**
 * 聊天主舞台纯 Props 契约（归属 `designsystem/theme/`，零 store / shell / features / api / Tauri 依赖）：
 * - 所有 60Hz 流式状态、滚动引擎、历史前缀缓存与消息动作编排留守 `features/chat/`；
 * - 视觉结构通过 `StylePack.chatStage.{MessageFrame, ComposerChrome, ChatSidebarFrame, TurnProcessChrome}` 声明式接入；
 * - 全部 4 个槽位实现必须为模块级稳定组件引用，严禁在 render 内动态构造组件破坏 `React.memo`。
 */

/** 消息角色（`"System"` 为预留契约字段，供未来系统/事件卡片统一走 `MessageFrame` 扩展）。 */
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

/**
 * 聊天输入舱纯 Props 视觉外壳契约：
 * - **必须**在同时包裹 `inputSlot` 与 `actionsSlot` 的外层输入舱容器上声明 `data-chat-composer="true"`
 *   （供移动端软键盘焦点避让、布局穿透检测与端到端契约定位，绝不可仅依赖内层 `<textarea>` 自身属性）；
 * - 必须将 `containerRef` 透传至最外层根节点，确保热切风格包后高度 `ResizeObserver` 及时重绑。
 */
export interface ChatComposerChromeProps {
  /** 是否允许聊天滚动内容穿透输入舱底部区域（如液态玻璃悬浮底栏） */
  readonly bleedsLiveContent: boolean;
  readonly focused?: boolean;
  /** 预留契约字段：文件拖拽悬停高亮态（供后续拖拽上传能力接入） */
  readonly draggingOver?: boolean;
  readonly disabled?: boolean;
  /** 外层容器 DOM ref（供 ComposerBar 测量输入舱总高度同步时间线 bottomInset） */
  readonly containerRef?: Ref<HTMLDivElement>;
  /** 输入舱上方扩展区（任务状态条 / 排队队列 / 审批交互卡） */
  readonly topSlot?: ReactNode;
  /** 已暂存附件预览条 */
  readonly attachmentsSlot?: ReactNode;
  /** 主文本输入控件与隐藏文件选择器（必须与 `actionsSlot` 一并包裹于 `data-chat-composer="true"` 容器内） */
  readonly inputSlot: ReactNode;
  /** 底部左右操作按钮组（必须与 `inputSlot` 一并包裹于 `data-chat-composer="true"` 容器内） */
  readonly actionsSlot: ReactNode;
  /** 输入舱下方扩展区 */
  readonly bottomSlot?: ReactNode;
  readonly className?: string;
}

export interface ChatSidebarFrameProps {
  /** 预留契约字段：侧栏收起/窄轨态标志（供后续桌面端可折叠侧轨接入） */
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
