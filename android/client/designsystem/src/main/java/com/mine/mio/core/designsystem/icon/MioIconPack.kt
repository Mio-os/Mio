package com.mine.mio.core.designsystem.icon

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.vector.ImageVector

enum class MioIconKey {
    // 顶栏 / 导航 / 菜单 / 展开收起
    Back,
    Close,
    Menu,
    MoreVertical,
    MoreHorizontal,
    ChevronRight,
    ChevronLeft,
    ChevronDown,
    Expand,
    Collapse,
    Restore,
    OpenExternal,
    Layout,
    DragHandle,
    ScrollToBottom,

    // 底部与首页核心导航
    HomeTab,
    HomePets,
    HomeCreation,
    HomeSettings,
    ChatText,
    Tools,

    // 通用高频操作
    Add,
    Search,
    Check,
    Clear,
    Clean,
    Copy,
    Delete,
    Edit,
    SettingsEdit,
    Save,
    Refresh,
    Retry,
    History,
    Export,
    Import,
    DatamanageExport,
    NetcaptureExport,
    ContainerImport,
    Visibility,
    VisibilityOff,

    // 聊天与输入区
    Send,
    Stop,
    NewChat,
    AttachFile,
    AttachImage,
    AttachCamera,
    AiAgent,
    Thinking,
    ModelTest,
    ModelGet,
    ModelTagArrow,
    ChatTask,
    ChatGauge,
    ChatDuration,
    ContextCompress,

    // 状态、安全与信息
    Info,
    Security,
    Warning,

    // 外观、主题、字体、壁纸与日夜
    Theme,
    AppearanceUi,
    SettingsRender,
    Font,
    Wallpaper,
    Sun,
    Moon,
    TimeSun,
    TimeMoon,

    // 设置、工具与工作环境高频入口
    SettingsConfig,
    SettingsModel,
    SettingsAssistant,
    SettingsPreset,
    SettingsRegex,
    SettingsMcp,
    SettingsMcpOutline,
    SettingsKnowledge,
    SettingsContainer,
    SettingsMemory,
    SettingsSkill,
    SettingsVoice,
    SettingsServer,
    SettingsNetcapture,
    SettingsMediaRelay,
    SettingsLogcat,
    SettingsDeveloper,
    SettingsFeature,
    SettingsDataUsage,
    ToolBrowser,
    ToolDevice,
    ToolGoal,
    ToolGoogle,
    ToolSchedule,
    ToolTodo,
    ToolVideo,
    ToolWebFetch,
    Folder,
    File,
    Shell,
    CharacterCard,
    TavernBinding,
}

@Immutable
interface MioIconPack {
    fun resolve(key: MioIconKey): ImageVector
}

val LocalMioIconPack = staticCompositionLocalOf<MioIconPack> {
    error("LocalMioIconPack not provided — wrap content in MioTheme / ProvideMioStyleHost")
}
