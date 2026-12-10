import {
  Activity,
  ArrowDown,
  ArrowUp,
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
  Layers,
  Loader2,
  MessageSquare,
  Monitor,
  Moon,
  Palette,
  PanelLeft,
  PanelRight,
  Paperclip,
  Pin,
  PinOff,
  Plus,
  RefreshCw,
  RotateCcw,
  Search,
  Server,
  Shield,
  ShieldAlert,
  ShieldCheck,
  SlidersHorizontal,
  Sparkles,
  Square,
  Sun,
  Terminal,
  Trash2,
  Wifi,
  WifiOff,
  Wrench,
  X,
} from "lucide-react";

/**
 * 全站唯一图标收口出口（对齐安卓端 `client:designsystem/.../AppIcons.kt`）。
 * 规则：业务组件严禁散落 import `lucide-react`，统一按语义从此处取用。
 */
export const AppIcons = {
  // 工作台与导航
  SidebarToggle: PanelLeft,
  InspectorToggle: PanelRight,
  NewChat: Plus,
  Search,
  Close: X,
  ConfigBox: SlidersHorizontal,
  Layers,

  // 外观与主题
  Theme: Palette,
  Light: Sun,
  Dark: Moon,
  System: Monitor,

  // 节点与连接
  Server,
  Online: Wifi,
  Offline: WifiOff,
  Preview: Eye,
  Heartbeat: Activity,
  Refresh: RefreshCw,

  // 权限三档盾牌（对齐安卓 Harness 档位）
  ShieldReadOnly: Shield,
  ShieldAuto: ShieldCheck,
  ShieldFull: ShieldAlert,

  // 聊天与输入区
  Chat: MessageSquare,
  Assistant: Bot,
  Model: Cpu,
  Attach: Paperclip,
  Send: ArrowUp,
  Stop: Square,
  Copy,
  Copied: Check,
  Regenerate: RotateCcw,
  Edit: Edit3,
  Delete: Trash2,
  Pin,
  Unpin: PinOff,
  JumpToBottom: ArrowDown,

  // 过程时间线（思考 / 工具 / 钩子 / A2UI）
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
