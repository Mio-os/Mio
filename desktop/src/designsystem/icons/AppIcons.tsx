import type { ComponentType, SVGProps } from "react";
import {
  ArrowDown,
  ArrowUp,
  CheckSquare,
  ChevronDown,
  Copy,
  Eye,
  EyeOff,
  GitBranch,
  Loader2,
  Lock,
  LogOut,
  Mic,
  MicOff,
  Pin,
  PinOff,
  RotateCcw,
  Square,
  Unlock,
  User,
  Volume2,
  Wifi,
  WifiOff,
} from "lucide-react";
import { useStylePackIcon } from "../theme/stylePackContext";
import {
  MioAddIcon,
  MioAgentIcon,
  MioAttachFileIcon,
  MioBackIcon,
  MioBrowserIcon,
  MioChatTextIcon,
  MioChevronLeftIcon,
  MioChevronRightIcon,
  MioChevronsUpDownIcon,
  MioCloseIcon,
  MioCopyIcon,
  MioExportIcon,
  MioFileIcon,
  MioFolderIcon,
  MioImageIcon,
  MioImportIcon,
  MioMinusIcon,
  MioMoreVerticalIcon,
  MioOpenExternalIcon,
  MioPermissionIcon,
  MioRefreshIcon,
  MioRetryIcon,
  MioSaveIcon,
  MioScheduleIcon,
  MioScrollToBottomIcon,
  MioSearchIcon,
  MioShellIcon,
  MioVideoIcon,
} from "./MioActionVectors";
import {
  MioCharacterCardIcon,
  MioCheckIcon,
  MioContextCompressIcon,
  MioDeleteIcon,
  MioEditIcon,
  MioSettingsAssistantIcon,
  MioSettingsDataUsageIcon,
  MioSettingsKnowledgeIcon,
  MioSettingsLogcatIcon,
  MioSettingsMcpIcon,
  MioSettingsMediaRelayIcon,
  MioSettingsMemoryIcon,
  MioSettingsMoonIcon,
  MioSettingsNetcaptureIcon,
  MioSettingsPresetIcon,
  MioSettingsSkillIcon,
  MioSettingsSunIcon,
  MioSettingsThemeIcon,
  MioSettingsToolsIcon,
  MioSettingsWorkEnvIcon,
  MioTavernBindingIcon,
} from "./MioSettingsVectors";
import {
  MioSettingsUiIcon,
  MioToolDeviceIcon,
  MioToolGoalIcon,
  MioToolGoogleIcon,
  MioToolHanimeIcon,
  MioToolMoegirlIcon,
  MioToolTodoIcon,
  MioToolVercelIcon,
  MioToolWebGrabIcon,
  MioWorkenvInfoIcon,
} from "./MioToolVectors";
import {
  MioChatMenuIcon,
  MioChatNewIcon,
  MioChatSendIcon,
  MioChatStopIcon,
  MioChatTaskIcon,
  MioCreationIcon,
  MioGaugeIcon,
  MioHistoryIcon,
  MioHomeIcon,
  MioLayoutIcon,
  MioModelIcon,
  MioObserverIcon,
  MioPetsIcon,
  MioServerIcon,
  MioSettingsConfigIcon,
  MioSettingsIcon,
  MioThinkingIcon,
  MioWorkIcon,
} from "./MioVectors";

/** 全站图标组件统一 Props 契约（同时兼容标准 SVGProps 与 LucideProps）。 */
export interface AppIconSlotProps extends SVGProps<SVGSVGElement> {
  size?: string | number;
  strokeWidth?: string | number;
  absoluteStrokeWidth?: boolean;
}

export type AppIconComponent = ComponentType<AppIconSlotProps>;

const DEFAULT_APP_ICONS = {
  // 顶层页面导航 & 返回（原版 Mio 矢量）
  Back: MioBackIcon,
  Work: MioWorkIcon,
  Home: MioHomeIcon,
  Pets: MioPetsIcon,
  Creation: MioCreationIcon,
  Settings: MioSettingsIcon,
  Video: MioVideoIcon,

  // 工作区与目录（原版 Workenv / Composer 矢量）
  Workspace: MioFolderIcon,
  WorkspaceOpen: MioAttachFileIcon,

  // 聊天顶栏与工作台（原版 Ic_Chat_* / Ic_Layout / Ic_History / Ic_Settings_Config）
  SidebarToggle: MioChatMenuIcon,
  ViewChat: MioLayoutIcon,
  ViewObserver: MioObserverIcon,
  ViewTrace: MioHistoryIcon,
  ViewStats: MioGaugeIcon,
  ConfigBox: MioSettingsConfigIcon,
  BackgroundCenter: MioChatTaskIcon,
  InspectorToggle: MioChatTaskIcon,
  NewChat: MioChatNewIcon,
  Add: MioAddIcon,
  Minus: MioMinusIcon,
  MoreVertical: MioMoreVerticalIcon,
  Search: MioSearchIcon,
  Close: MioCloseIcon,
  Layers: MioTavernBindingIcon,
  OpenExternal: MioOpenExternalIcon,
  Browser: MioBrowserIcon,

  // 外观与主题（原版 Ic_Settings_Theme / Sun / Moon / Preference）
  Preference: MioSettingsIcon,
  Theme: MioSettingsThemeIcon,
  Light: MioSettingsSunIcon,
  Dark: MioSettingsMoonIcon,
  System: MioSettingsThemeIcon,

  // 节点与连接
  Server: MioServerIcon,
  Online: Wifi,
  Offline: WifiOff,
  Heartbeat: MioSettingsNetcaptureIcon,
  Refresh: MioRefreshIcon,
  Save: MioSaveIcon,

  // 权限与子代理（原版 Ic_Chat_Permission / Ic_Agent）
  Agent: MioAgentIcon,
  Permission: MioPermissionIcon,
  ShieldReadOnly: MioPermissionIcon,
  ShieldAuto: MioPermissionIcon,
  ShieldFull: MioPermissionIcon,

  // 设置分组与能力入口（原版 Ic_Settings_* 1:1 映射）
  User,
  Key: MioModelIcon,
  Plugin: MioSettingsMcpIcon,
  Preset: MioSettingsPresetIcon,
  Knowledge: MioSettingsKnowledgeIcon,
  Skill: MioSettingsSkillIcon,
  Memory: MioSettingsMemoryIcon,
  WorkEnv: MioSettingsWorkEnvIcon,
  Automation: MioAgentIcon,
  Schedule: MioScheduleIcon,
  ContextCompress: MioContextCompressIcon,
  Database: MioSettingsKnowledgeIcon,
  Storage: MioSettingsMediaRelayIcon,
  Usage: MioSettingsDataUsageIcon,
  Debug: MioSettingsLogcatIcon,
  Export: MioExportIcon,
  Import: MioImportIcon,

  // 聊天与输入区（原版 Mio 矢量）
  Chat: MioChatTextIcon,
  Assistant: MioSettingsAssistantIcon,
  CharacterCard: MioCharacterCardIcon,
  Model: MioModelIcon,
  Attach: MioAttachFileIcon,
  Image: MioImageIcon,
  Send: MioChatSendIcon,
  Stop: MioChatStopIcon,
  Copy: MioCopyIcon,
  Copied: MioCheckIcon,
  Regenerate: MioRetryIcon,
  Edit: MioEditIcon,
  Delete: MioDeleteIcon,
  Branch: GitBranch,
  ResetAfter: RotateCcw,
  Todo: MioToolTodoIcon,
  Goal: MioToolGoalIcon,
  Promote: ArrowUp,
  Demote: ArrowDown,
  Mic,
  MicOff,
  Speak: Volume2,
  BatchSelect: CheckSquare,
  Pin,
  Unpin: PinOff,
  JumpToBottom: MioScrollToBottomIcon,

  // 过程时间线与工具（原版 Mio 矢量）
  Thinking: MioThinkingIcon,
  Tool: MioSettingsToolsIcon,
  ToolVercel: MioToolVercelIcon,
  ToolMoegirl: MioToolMoegirlIcon,
  ToolGoogle: MioToolGoogleIcon,
  ToolHanime: MioToolHanimeIcon,
  ToolWebGrab: MioToolWebGrabIcon,
  ToolDevice: MioToolDeviceIcon,
  WorkenvInfo: MioWorkenvInfoIcon,
  SettingsUi: MioSettingsUiIcon,
  Terminal: MioShellIcon,
  Code: MioFileIcon,
  Loading: Loader2,
  ChevronDown,
  ChevronLeft: MioChevronLeftIcon,
  ChevronRight: MioChevronRightIcon,
  ChevronsUpDown: MioChevronsUpDownIcon,
  WindowMaximize: Square,
  WindowRestore: Copy,
  Lock,
  Unlock,
  LogOut,
  Eye,
  EyeOff,
} as const satisfies Record<string, AppIconComponent>;

export type AppIconKey = keyof typeof DEFAULT_APP_ICONS;
export type AppIconName = AppIconKey;

function createIconSlot(key: AppIconKey, DefaultIcon: AppIconComponent): AppIconComponent {
  function AppIconSlot(props: AppIconSlotProps) {
    const OverrideIcon = useStylePackIcon(key);
    const ActiveIcon = OverrideIcon ?? DefaultIcon;
    return <ActiveIcon {...props} />;
  }
  AppIconSlot.displayName = `AppIcons.${key}`;
  return AppIconSlot;
}

const BUILT_APP_ICONS = {} as Record<AppIconKey, AppIconComponent>;
for (const key of Object.keys(DEFAULT_APP_ICONS) as AppIconKey[]) {
  BUILT_APP_ICONS[key] = createIconSlot(key, DEFAULT_APP_ICONS[key]);
}

/**
 * 全站唯一图标收口出口（1:1 对齐安卓端 `client:designsystem/.../AppIcons.kt`）：
 * - 109 个槽位在模块加载期一次性预建固定函数引用（严禁动态 JS Proxy），100% 保活 `React.memo` 与模块级表；
 * - 渲染期窄订阅当前激活 `StylePack.iconPack`，命中覆写时热替换，未覆写透明回退默认矢量。
 */
export const AppIcons: Readonly<Record<AppIconKey, AppIconComponent>> =
  Object.freeze(BUILT_APP_ICONS);
