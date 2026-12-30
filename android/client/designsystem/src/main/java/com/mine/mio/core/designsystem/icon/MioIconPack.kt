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
    WorkenvImport,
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
    SettingsWorkEnv,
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
    ToolHanime,
    ToolMoegirl,
    ToolSchedule,
    ToolTodo,
    ToolVercel,
    ToolVideo,
    ToolWebGrab,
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

/**
 * 可继承图标包基类：自定义 [StylePack] 只需覆写需要替换的 [MioIconKey]，其余键自动委派给 [delegate]。
 */
@Immutable
open class DelegatingMioIconPack(
    private val delegate: MioIconPack = DefaultMioIconPack,
) : MioIconPack {
    override fun resolve(key: MioIconKey): ImageVector = delegate.resolve(key)
}

object DefaultMioIconPack : MioIconPack {
    override fun resolve(key: MioIconKey): ImageVector = when (key) {
        // 顶栏 / 导航 / 菜单 / 展开收起
        MioIconKey.Back -> AppIcons.Back
        MioIconKey.Close -> AppIcons.Close
        MioIconKey.Menu -> AppIcons.Chat_Menu
        MioIconKey.MoreVertical -> AppIcons.More_Vertical
        MioIconKey.MoreHorizontal -> AppIcons.Chat_More
        MioIconKey.ChevronRight -> AppIcons.Chevron_Right
        MioIconKey.ChevronLeft -> AppIcons.Chevron_Left
        // AppIcons has no dedicated downward chevron; callers rotate 90° (matching DrawerWorkspaceBar) or override via iconPack.
        MioIconKey.ChevronDown -> AppIcons.Chevron_Right
        MioIconKey.Expand -> AppIcons.Chat_Expand
        MioIconKey.Collapse -> AppIcons.Browser_Minimize
        MioIconKey.Restore -> AppIcons.Browser_Restore
        MioIconKey.OpenExternal -> AppIcons.Open_External
        MioIconKey.Layout -> AppIcons.Layout
        MioIconKey.DragHandle -> AppIcons.Provider_Drag
        MioIconKey.ScrollToBottom -> AppIcons.Chat_ScrollToBottom

        // 底部与首页核心导航
        MioIconKey.HomeTab -> AppIcons.Home_Tab
        MioIconKey.HomePets -> AppIcons.Home_Pets
        MioIconKey.HomeCreation -> AppIcons.Home_Generation
        MioIconKey.HomeSettings -> AppIcons.Settings_Preference
        MioIconKey.ChatText -> AppIcons.Chat_Text
        MioIconKey.Tools -> AppIcons.Settings_Tools

        // 通用高频操作
        MioIconKey.Add -> AppIcons.Add
        MioIconKey.Search -> AppIcons.Search
        MioIconKey.Check -> AppIcons.Settings_Check
        // AppIcons.Clean is a broom icon for clearing logs; input clear buttons use Close.
        MioIconKey.Clear -> AppIcons.Close
        MioIconKey.Clean -> AppIcons.Clean
        MioIconKey.Copy -> AppIcons.Chat_CopyOutline
        MioIconKey.Delete -> AppIcons.Settings_Delete
        MioIconKey.Edit -> AppIcons.Chat_Edit
        MioIconKey.SettingsEdit -> AppIcons.Settings_Edit
        MioIconKey.Save -> AppIcons.Save
        MioIconKey.Refresh -> AppIcons.Refresh
        MioIconKey.Retry -> AppIcons.Chat_Retry
        MioIconKey.History -> AppIcons.History
        MioIconKey.Export -> AppIcons.Export
        MioIconKey.Import -> AppIcons.Datamanage_Import
        MioIconKey.DatamanageExport -> AppIcons.Datamanage_Export
        MioIconKey.NetcaptureExport -> AppIcons.Netcapture_Export
        MioIconKey.WorkenvImport -> AppIcons.Workenv_Import
        // AppIcons currently lacks dedicated eye/eye-off glyphs; temporary fallbacks until SVGs are added or overridden.
        MioIconKey.Visibility -> AppIcons.Settings_Render
        MioIconKey.VisibilityOff -> AppIcons.Close

        // 聊天与输入区
        MioIconKey.Send -> AppIcons.Chat_Send
        MioIconKey.Stop -> AppIcons.Chat_Stop
        MioIconKey.NewChat -> AppIcons.Chat_New
        MioIconKey.AttachFile -> AppIcons.Composer_File
        MioIconKey.AttachImage -> AppIcons.Composer_Image
        MioIconKey.AttachCamera -> AppIcons.Composer_Camera
        MioIconKey.AiAgent -> AppIcons.Agent
        MioIconKey.Thinking -> AppIcons.Model_Thinking
        MioIconKey.ModelTest -> AppIcons.Model_Test
        MioIconKey.ModelGet -> AppIcons.Model_Get
        MioIconKey.ModelTagArrow -> AppIcons.Model_TagArrow
        MioIconKey.ChatTask -> AppIcons.Chat_Task
        MioIconKey.ChatGauge -> AppIcons.Chat_Gauge
        MioIconKey.ChatDuration -> AppIcons.Chat_Duration
        MioIconKey.ContextCompress -> AppIcons.Settings_ContextCompress

        // 状态、安全与信息
        MioIconKey.Info -> AppIcons.Workenv_Info
        MioIconKey.Security -> AppIcons.Chat_Permission
        // AppIcons 暂无独立感叹号三角警告 SVG，暂回退至安全盾牌图标；自定义 StylePack 可经 MioIconPack 覆写。
        MioIconKey.Warning -> AppIcons.Chat_Permission

        // 外观、主题、字体、壁纸与日夜
        MioIconKey.Theme -> AppIcons.Settings_Theme
        MioIconKey.AppearanceUi -> AppIcons.Settings_Ui
        MioIconKey.SettingsRender -> AppIcons.Settings_Render
        // AppIcons 暂无独立字体字形 SVG，暂回退至渲染图标；自定义 StylePack 可经 MioIconPack 覆写。
        MioIconKey.Font -> AppIcons.Settings_Render
        // AppIcons 暂无独立壁纸 SVG，暂回退至图片图标；自定义 StylePack 可经 MioIconPack 覆写。
        MioIconKey.Wallpaper -> AppIcons.Composer_Image
        MioIconKey.Sun -> AppIcons.Settings_Sun
        MioIconKey.Moon -> AppIcons.Settings_Moon
        MioIconKey.TimeSun -> AppIcons.Time_Sun
        MioIconKey.TimeMoon -> AppIcons.Time_Moon

        // 设置、工具与工作环境高频入口
        MioIconKey.SettingsConfig -> AppIcons.Settings_Config
        MioIconKey.SettingsModel -> AppIcons.Settings_Model
        MioIconKey.SettingsAssistant -> AppIcons.Settings_Assistant
        MioIconKey.SettingsPreset -> AppIcons.Settings_Preset
        MioIconKey.SettingsRegex -> AppIcons.Settings_Regex
        MioIconKey.SettingsMcp -> AppIcons.Settings_Mcp
        MioIconKey.SettingsMcpOutline -> AppIcons.Settings_Mcp_Outline
        MioIconKey.SettingsKnowledge -> AppIcons.Settings_Knowledge
        MioIconKey.SettingsWorkEnv -> AppIcons.Settings_WorkEnv
        MioIconKey.SettingsMemory -> AppIcons.Settings_Memory
        MioIconKey.SettingsSkill -> AppIcons.Settings_Skill
        MioIconKey.SettingsVoice -> AppIcons.Settings_Voice
        MioIconKey.SettingsServer -> AppIcons.Settings_Server
        MioIconKey.SettingsNetcapture -> AppIcons.Settings_Netcapture
        MioIconKey.SettingsMediaRelay -> AppIcons.Settings_MediaRelay
        MioIconKey.SettingsLogcat -> AppIcons.Settings_Logcat
        MioIconKey.SettingsDeveloper -> AppIcons.Settings_Developer
        MioIconKey.SettingsFeature -> AppIcons.Settings_Feature
        MioIconKey.SettingsDataUsage -> AppIcons.Settings_DataUsage
        MioIconKey.ToolBrowser -> AppIcons.Tool_Browser
        MioIconKey.ToolDevice -> AppIcons.Tool_Device
        MioIconKey.ToolGoal -> AppIcons.Tool_Goal
        MioIconKey.ToolGoogle -> AppIcons.Tool_Google
        MioIconKey.ToolHanime -> AppIcons.Tool_Hanime
        MioIconKey.ToolMoegirl -> AppIcons.Tool_Moegirl
        MioIconKey.ToolSchedule -> AppIcons.Tool_Schedule
        MioIconKey.ToolTodo -> AppIcons.Tool_Todo
        MioIconKey.ToolVercel -> AppIcons.Tool_Vercel
        MioIconKey.ToolVideo -> AppIcons.Tool_Video
        MioIconKey.ToolWebGrab -> AppIcons.Tool_WebGrab
        MioIconKey.Folder -> AppIcons.Workenv_Folder
        MioIconKey.File -> AppIcons.Workenv_File
        MioIconKey.Shell -> AppIcons.Workenv_Shell
        MioIconKey.CharacterCard -> AppIcons.Assistant_CharacterCard
        MioIconKey.TavernBinding -> AppIcons.Assistant_TavernBinding
    }
}

val LocalMioIconPack = staticCompositionLocalOf<MioIconPack> {
    error("LocalMioIconPack not provided — wrap content in MioTheme / ProvideMioStyleHost")
}
