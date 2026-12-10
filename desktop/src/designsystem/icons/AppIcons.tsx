import {
  Activity,
  ArrowDown,
  Bot,
  Check,
  ChevronDown,
  ChevronLeft,
  ChevronRight,
  Copy,
  Cpu,
  Edit3,
  Eye,
  FileCode2,
  Loader2,
  MessageSquare,
  PanelLeft,
  PanelRight,
  Pin,
  PinOff,
  Plus,
  RefreshCw,
  RotateCcw,
  Search,
  SendHorizontal,
  Server,
  Sparkles,
  Square,
  Terminal,
  Trash2,
  Wifi,
  WifiOff,
  Wrench,
  X,
} from "lucide-react";

/**
 * 全站唯一图标收口出口（对齐安卓端 `client:designsystem/.../AppIcons.kt`）。
 * 规则：业务组件严禁直接散落 import `lucide-react`，统一从此处按语义取用。
 */
export const AppIcons = {
  // 导航与工作台
  SidebarToggle: PanelLeft,
  InspectorToggle: PanelRight,
  NewChat: Plus,
  Search,
  Close: X,

  // 节点与连接状态
  Server,
  Online: Wifi,
  Offline: WifiOff,
  Preview: Eye,
  Heartbeat: Activity,
  Refresh: RefreshCw,

  // 聊天与消息操作
  Chat: MessageSquare,
  Assistant: Bot,
  Model: Cpu,
  Send: SendHorizontal,
  Stop: Square,
  Copy,
  Copied: Check,
  Regenerate: RotateCcw,
  Edit: Edit3,
  Delete: Trash2,
  Pin,
  Unpin: PinOff,
  JumpToBottom: ArrowDown,

  // 过程折叠（思考 / 工具 / 钩子）
  Thinking: Sparkles,
  Tool: Wrench,
  Terminal,
  Code: FileCode2,
  Loading: Loader2,
  ChevronDown,
  ChevronLeft,
  ChevronRight,
} as const;

export type AppIconName = keyof typeof AppIcons;
