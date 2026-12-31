package com.mine.mio.core.designsystem.theme.style.packs.neumorphism.icon

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.vector.ImageVector
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.icon.MioIconPack
import java.util.concurrent.ConcurrentHashMap

/**
 * 纯新拟态独立原生图标包（100 / 100 2.0dp 柔厚圆端浮雕矢量，零默认回落）。
 * 全部 [MioIconKey]（含 7 枚原借用别名键）均提供独立懒缓存矢量字形。
 */
@Immutable
object NeumorphismIconPack : MioIconPack {
    private val cache = ConcurrentHashMap<MioIconKey, ImageVector>()

    override fun resolve(key: MioIconKey): ImageVector =
        cache.computeIfAbsent(key) { target -> neumorphismStrokeVector(target.name, pathDataFor(target)) }

    private fun pathDataFor(key: MioIconKey): String = when (key) {
        // 顶栏 / 导航 / 菜单 / 展开收起
        MioIconKey.Back -> NeumorphismIconPathsCore.Back
        MioIconKey.Close -> NeumorphismIconPathsCore.Close
        MioIconKey.Menu -> NeumorphismIconPathsCore.Menu
        MioIconKey.MoreVertical -> NeumorphismIconPathsCore.MoreVertical
        MioIconKey.MoreHorizontal -> NeumorphismIconPathsCore.MoreHorizontal
        MioIconKey.ChevronRight -> NeumorphismIconPathsCore.ChevronRight
        MioIconKey.ChevronLeft -> NeumorphismIconPathsCore.ChevronLeft
        MioIconKey.ChevronDown -> NeumorphismIconPathsCore.ChevronDown
        MioIconKey.Expand -> NeumorphismIconPathsCore.Expand
        MioIconKey.Collapse -> NeumorphismIconPathsCore.Collapse
        MioIconKey.Restore -> NeumorphismIconPathsCore.Restore
        MioIconKey.OpenExternal -> NeumorphismIconPathsCore.OpenExternal
        MioIconKey.Layout -> NeumorphismIconPathsCore.Layout
        MioIconKey.DragHandle -> NeumorphismIconPathsCore.DragHandle
        MioIconKey.ScrollToBottom -> NeumorphismIconPathsCore.ScrollToBottom

        // 底部与首页核心导航
        MioIconKey.HomeTab -> NeumorphismIconPathsCore.HomeTab
        MioIconKey.HomePets -> NeumorphismIconPathsCore.HomePets
        MioIconKey.HomeCreation -> NeumorphismIconPathsCore.HomeCreation
        MioIconKey.HomeSettings -> NeumorphismIconPathsCore.HomeSettings
        MioIconKey.ChatText -> NeumorphismIconPathsCore.ChatText
        MioIconKey.Tools -> NeumorphismIconPathsCore.Tools

        // 通用高频操作
        MioIconKey.Add -> NeumorphismIconPathsCore.Add
        MioIconKey.Search -> NeumorphismIconPathsCore.Search
        MioIconKey.Check -> NeumorphismIconPathsCore.Check
        MioIconKey.Clear -> NeumorphismIconPathsCore.Clear
        MioIconKey.Clean -> NeumorphismIconPathsCore.Clean
        MioIconKey.Copy -> NeumorphismIconPathsCore.Copy
        MioIconKey.Delete -> NeumorphismIconPathsCore.Delete
        MioIconKey.Edit -> NeumorphismIconPathsCore.Edit
        MioIconKey.SettingsEdit -> NeumorphismIconPathsCore.SettingsEdit
        MioIconKey.Save -> NeumorphismIconPathsCore.Save
        MioIconKey.Refresh -> NeumorphismIconPathsCore.Refresh
        MioIconKey.Retry -> NeumorphismIconPathsCore.Retry
        MioIconKey.History -> NeumorphismIconPathsCore.History
        MioIconKey.Export -> NeumorphismIconPathsCore.Export
        MioIconKey.Import -> NeumorphismIconPathsCore.Import
        MioIconKey.DatamanageExport -> NeumorphismIconPathsCore.DatamanageExport
        MioIconKey.NetcaptureExport -> NeumorphismIconPathsChatAndTheme.NetcaptureExport
        MioIconKey.ContainerImport -> NeumorphismIconPathsChatAndTheme.ContainerImport
        MioIconKey.Visibility -> NeumorphismIconPathsChatAndTheme.Visibility
        MioIconKey.VisibilityOff -> NeumorphismIconPathsChatAndTheme.VisibilityOff

        // 聊天与输入区
        MioIconKey.Send -> NeumorphismIconPathsChatAndTheme.Send
        MioIconKey.Stop -> NeumorphismIconPathsChatAndTheme.Stop
        MioIconKey.NewChat -> NeumorphismIconPathsChatAndTheme.NewChat
        MioIconKey.AttachFile -> NeumorphismIconPathsChatAndTheme.AttachFile
        MioIconKey.AttachImage -> NeumorphismIconPathsChatAndTheme.AttachImage
        MioIconKey.AttachCamera -> NeumorphismIconPathsChatAndTheme.AttachCamera
        MioIconKey.AiAgent -> NeumorphismIconPathsChatAndTheme.AiAgent
        MioIconKey.Thinking -> NeumorphismIconPathsChatAndTheme.Thinking
        MioIconKey.ModelTest -> NeumorphismIconPathsChatAndTheme.ModelTest
        MioIconKey.ModelGet -> NeumorphismIconPathsChatAndTheme.ModelGet
        MioIconKey.ModelTagArrow -> NeumorphismIconPathsChatAndTheme.ModelTagArrow
        MioIconKey.ChatTask -> NeumorphismIconPathsChatAndTheme.ChatTask
        MioIconKey.ChatGauge -> NeumorphismIconPathsChatAndTheme.ChatGauge
        MioIconKey.ChatDuration -> NeumorphismIconPathsChatAndTheme.ChatDuration
        MioIconKey.ContextCompress -> NeumorphismIconPathsChatAndTheme.ContextCompress

        // 状态、安全与信息
        MioIconKey.Info -> NeumorphismIconPathsChatAndTheme.Info
        MioIconKey.Security -> NeumorphismIconPathsChatAndTheme.Security
        MioIconKey.Warning -> NeumorphismIconPathsChatAndTheme.Warning

        // 外观、主题、字体、壁纸与日夜
        MioIconKey.Theme -> NeumorphismIconPathsChatAndTheme.Theme
        MioIconKey.AppearanceUi -> NeumorphismIconPathsChatAndTheme.AppearanceUi
        MioIconKey.SettingsRender -> NeumorphismIconPathsChatAndTheme.SettingsRender
        MioIconKey.Font -> NeumorphismIconPathsChatAndTheme.Font
        MioIconKey.Wallpaper -> NeumorphismIconPathsChatAndTheme.Wallpaper
        MioIconKey.Sun -> NeumorphismIconPathsChatAndTheme.Sun
        MioIconKey.Moon -> NeumorphismIconPathsChatAndTheme.Moon
        MioIconKey.TimeSun -> NeumorphismIconPathsChatAndTheme.TimeSun
        MioIconKey.TimeMoon -> NeumorphismIconPathsChatAndTheme.TimeMoon

        // 设置、工具与工作环境高频入口
        MioIconKey.SettingsConfig -> NeumorphismIconPathsSettingsAndTools.SettingsConfig
        MioIconKey.SettingsModel -> NeumorphismIconPathsSettingsAndTools.SettingsModel
        MioIconKey.SettingsAssistant -> NeumorphismIconPathsSettingsAndTools.SettingsAssistant
        MioIconKey.SettingsPreset -> NeumorphismIconPathsSettingsAndTools.SettingsPreset
        MioIconKey.SettingsRegex -> NeumorphismIconPathsSettingsAndTools.SettingsRegex
        MioIconKey.SettingsMcp -> NeumorphismIconPathsSettingsAndTools.SettingsMcp
        MioIconKey.SettingsMcpOutline -> NeumorphismIconPathsSettingsAndTools.SettingsMcpOutline
        MioIconKey.SettingsKnowledge -> NeumorphismIconPathsSettingsAndTools.SettingsKnowledge
        MioIconKey.SettingsContainer -> NeumorphismIconPathsSettingsAndTools.SettingsContainer
        MioIconKey.SettingsMemory -> NeumorphismIconPathsSettingsAndTools.SettingsMemory
        MioIconKey.SettingsSkill -> NeumorphismIconPathsSettingsAndTools.SettingsSkill
        MioIconKey.SettingsVoice -> NeumorphismIconPathsSettingsAndTools.SettingsVoice
        MioIconKey.SettingsServer -> NeumorphismIconPathsSettingsAndTools.SettingsServer
        MioIconKey.SettingsNetcapture -> NeumorphismIconPathsSettingsAndTools.SettingsNetcapture
        MioIconKey.SettingsMediaRelay -> NeumorphismIconPathsSettingsAndTools.SettingsMediaRelay
        MioIconKey.SettingsLogcat -> NeumorphismIconPathsSettingsAndTools.SettingsLogcat
        MioIconKey.SettingsDeveloper -> NeumorphismIconPathsSettingsAndTools.SettingsDeveloper
        MioIconKey.SettingsFeature -> NeumorphismIconPathsSettingsAndTools.SettingsFeature
        MioIconKey.SettingsDataUsage -> NeumorphismIconPathsSettingsAndTools.SettingsDataUsage
        MioIconKey.ToolBrowser -> NeumorphismIconPathsSettingsAndTools.ToolBrowser
        MioIconKey.ToolDevice -> NeumorphismIconPathsSettingsAndTools.ToolDevice
        MioIconKey.ToolGoal -> NeumorphismIconPathsSettingsAndTools.ToolGoal
        MioIconKey.ToolGoogle -> NeumorphismIconPathsSettingsAndTools.ToolGoogle
        MioIconKey.ToolSchedule -> NeumorphismIconPathsSettingsAndTools.ToolSchedule
        MioIconKey.ToolTodo -> NeumorphismIconPathsSettingsAndTools.ToolTodo
        MioIconKey.ToolVideo -> NeumorphismIconPathsSettingsAndTools.ToolVideo
        MioIconKey.ToolWebFetch -> NeumorphismIconPathsSettingsAndTools.ToolWebFetch
        MioIconKey.Folder -> NeumorphismIconPathsSettingsAndTools.Folder
        MioIconKey.File -> NeumorphismIconPathsSettingsAndTools.File
        MioIconKey.Shell -> NeumorphismIconPathsSettingsAndTools.Shell
        MioIconKey.CharacterCard -> NeumorphismIconPathsSettingsAndTools.CharacterCard
        MioIconKey.TavernBinding -> NeumorphismIconPathsSettingsAndTools.TavernBinding
    }
}
