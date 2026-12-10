import {
  Activity,
  ArrowDown,
  BarChart3,
  BookOpen,
  Bot,
  Brain,
  Bug,
  Check,
  ChevronDown,
  ChevronLeft,
  ChevronRight,
  Clock,
  Copy,
  Database,
  Edit3,
  Eye,
  FileCode2,
  Folder,
  FolderOpen,
  HardDrive,
  KeyRound,
  Layers,
  Loader2,
  MessageSquare,
  Monitor,
  Moon,
  MoreVertical,
  Palette,
  Paperclip,
  Pin,
  PinOff,
  Plug,
  Plus,
  RefreshCw,
  RotateCcw,
  Search,
  Shield,
  ShieldAlert,
  ShieldCheck,
  Sun,
  Terminal,
  Trash2,
  User,
  Video,
  Wifi,
  WifiOff,
  Wrench,
  X,
} from "lucide-react";
import {
  MioChatMenuIcon,
  MioChatNewIcon,
  MioChatSendIcon,
  MioChatStopIcon,
  MioChatTaskIcon,
  MioCreationIcon,
  MioHomeIcon,
  MioModelIcon,
  MioPetsIcon,
  MioServerIcon,
  MioSettingsConfigIcon,
  MioSettingsIcon,
  MioThinkingIcon,
} from "./MioVectors";

/**
 * 全站唯一图标收口出口（对齐安卓端 `client:designsystem/.../AppIcons.kt`）。
 * 主导航、顶栏、输入栏全部采用原版 Mio 手工矢量；业务组件严禁直接 import `lucide-react`。
 */
export const AppIcons = {
  // 顶层页面导航（原版 Mio 矢量）
  Home: MioHomeIcon,
  Pets: MioPetsIcon,
  Creation: MioCreationIcon,
  Settings: MioSettingsIcon,
  Video,

  // 工作区与目录
  Workspace: Folder,
  WorkspaceOpen: FolderOpen,

  // 聊天顶栏与工作台（原版 Mio 矢量：Ic_Chat_Menu / Ic_Settings_Config / Ic_Chat_Task / Ic_Chat_New）
  SidebarToggle: MioChatMenuIcon,
  ConfigBox: MioSettingsConfigIcon,
  InspectorToggle: MioChatTaskIcon,
  NewChat: MioChatNewIcon,
  Add: Plus,
  MoreVertical,
  Search,
  Close: X,
  Layers,

  // 外观与主题
  Theme: Palette,
  Light: Sun,
  Dark: Moon,
  System: Monitor,

  // 节点与连接
  Server: MioServerIcon,
  Online: Wifi,
  Offline: WifiOff,
  Preview: Eye,
  Heartbeat: Activity,
  Refresh: RefreshCw,

  // 权限三档盾牌（对齐安卓 Harness 档位）
  ShieldReadOnly: Shield,
  ShieldAuto: ShieldCheck,
  ShieldFull: ShieldAlert,

  // 设置分组与能力入口
  User,
  Key: KeyRound,
  Plugin: Plug,
  Knowledge: BookOpen,
  Memory: Brain,
  Automation: Clock,
  Database,
  Storage: HardDrive,
  Usage: BarChart3,
  Debug: Bug,

  // 聊天与输入区（原版 Mio 模型/发送/停止图标）
  Chat: MessageSquare,
  Assistant: Bot,
  Model: MioModelIcon,
  Attach: Paperclip,
  Send: MioChatSendIcon,
  Stop: MioChatStopIcon,
  Copy,
  Copied: Check,
  Regenerate: RotateCcw,
  Edit: Edit3,
  Delete: Trash2,
  Pin,
  Unpin: PinOff,
  JumpToBottom: ArrowDown,

  // 过程时间线（原版深度思考图标）
  Thinking: MioThinkingIcon,
  Tool: Wrench,
  Terminal,
  Code: FileCode2,
  Loading: Loader2,
  ChevronDown,
  ChevronLeft,
  ChevronRight,
} as const;

export type AppIconName = keyof typeof AppIcons;
