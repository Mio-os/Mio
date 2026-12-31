package com.mine.mio.core.designsystem.theme.style.packs.liquidglass.icon

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.vector.ImageVector
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.icon.MioIconPack
import java.util.concurrent.ConcurrentHashMap

/**
 * 液态玻璃独立原生图标包（100 / 100 1.6dp 精密光学细线矢量，零默认回落）。
 * 为全部 [MioIconKey]（含 7 枚原借用别名键）提供独立懒缓存矢量字形。
 */
@Immutable
object LiquidGlassIconPack : MioIconPack {
    private val cache = ConcurrentHashMap<MioIconKey, ImageVector>()

    override fun resolve(key: MioIconKey): ImageVector =
        cache.computeIfAbsent(key) { target -> liquidGlassOpticalVector(target.name, glyphFor(target)) }

    private fun glyphFor(key: MioIconKey): LiquidGlassGlyph = when (key) {
        // 顶栏 / 导航 / 菜单 / 展开收起
        MioIconKey.Back -> LiquidGlassIconPathsCore.Back
        MioIconKey.Close -> LiquidGlassIconPathsCore.Close
        MioIconKey.Menu -> LiquidGlassIconPathsCore.Menu
        MioIconKey.MoreVertical -> LiquidGlassIconPathsCore.MoreVertical
        MioIconKey.MoreHorizontal -> LiquidGlassIconPathsCore.MoreHorizontal
        MioIconKey.ChevronRight -> LiquidGlassIconPathsCore.ChevronRight
        MioIconKey.ChevronLeft -> LiquidGlassIconPathsCore.ChevronLeft
        MioIconKey.ChevronDown -> LiquidGlassIconPathsCore.ChevronDown
        MioIconKey.Expand -> LiquidGlassIconPathsCore.Expand
        MioIconKey.Collapse -> LiquidGlassIconPathsCore.Collapse
        MioIconKey.Restore -> LiquidGlassIconPathsCore.Restore
        MioIconKey.OpenExternal -> LiquidGlassIconPathsCore.OpenExternal
        MioIconKey.Layout -> LiquidGlassIconPathsCore.Layout
        MioIconKey.DragHandle -> LiquidGlassIconPathsCore.DragHandle
        MioIconKey.ScrollToBottom -> LiquidGlassIconPathsCore.ScrollToBottom

        // 底部与首页核心导航
        MioIconKey.HomeTab -> LiquidGlassIconPathsCore.HomeTab
        MioIconKey.HomePets -> LiquidGlassIconPathsCore.HomePets
        MioIconKey.HomeCreation -> LiquidGlassIconPathsCore.HomeCreation
        MioIconKey.HomeSettings -> LiquidGlassIconPathsCore.HomeSettings
        MioIconKey.ChatText -> LiquidGlassIconPathsCore.ChatText
        MioIconKey.Tools -> LiquidGlassIconPathsCore.Tools

        // 通用高频操作
        MioIconKey.Add -> LiquidGlassIconPathsCore.Add
        MioIconKey.Search -> LiquidGlassIconPathsCore.Search
        MioIconKey.Check -> LiquidGlassIconPathsCore.Check
        MioIconKey.Clear -> LiquidGlassIconPathsCore.Clear
        MioIconKey.Clean -> LiquidGlassIconPathsCore.Clean
        MioIconKey.Copy -> LiquidGlassIconPathsCore.Copy
        MioIconKey.Delete -> LiquidGlassIconPathsCore.Delete
        MioIconKey.Edit -> LiquidGlassIconPathsCore.Edit
        MioIconKey.SettingsEdit -> LiquidGlassIconPathsCore.SettingsEdit
        MioIconKey.Save -> LiquidGlassIconPathsCore.Save
        MioIconKey.Refresh -> LiquidGlassIconPathsCore.Refresh
        MioIconKey.Retry -> LiquidGlassIconPathsCore.Retry
        MioIconKey.History -> LiquidGlassIconPathsCore.History
        MioIconKey.Export -> LiquidGlassIconPathsCore.Export
        MioIconKey.Import -> LiquidGlassIconPathsCore.Import
        MioIconKey.DatamanageExport -> LiquidGlassIconPathsCore.DatamanageExport
        MioIconKey.NetcaptureExport -> LiquidGlassIconPathsChatAndTheme.NetcaptureExport
        MioIconKey.ContainerImport -> LiquidGlassIconPathsChatAndTheme.ContainerImport
        MioIconKey.Visibility -> LiquidGlassIconPathsChatAndTheme.Visibility
        MioIconKey.VisibilityOff -> LiquidGlassIconPathsChatAndTheme.VisibilityOff

        // 聊天与输入区
        MioIconKey.Send -> LiquidGlassIconPathsChatAndTheme.Send
        MioIconKey.Stop -> LiquidGlassIconPathsChatAndTheme.Stop
        MioIconKey.NewChat -> LiquidGlassIconPathsChatAndTheme.NewChat
        MioIconKey.AttachFile -> LiquidGlassIconPathsChatAndTheme.AttachFile
        MioIconKey.AttachImage -> LiquidGlassIconPathsChatAndTheme.AttachImage
        MioIconKey.AttachCamera -> LiquidGlassIconPathsChatAndTheme.AttachCamera
        MioIconKey.AiAgent -> LiquidGlassIconPathsChatAndTheme.AiAgent
        MioIconKey.Thinking -> LiquidGlassIconPathsChatAndTheme.Thinking
        MioIconKey.ModelTest -> LiquidGlassIconPathsChatAndTheme.ModelTest
        MioIconKey.ModelGet -> LiquidGlassIconPathsChatAndTheme.ModelGet
        MioIconKey.ModelTagArrow -> LiquidGlassIconPathsChatAndTheme.ModelTagArrow
        MioIconKey.ChatTask -> LiquidGlassIconPathsChatAndTheme.ChatTask
        MioIconKey.ChatGauge -> LiquidGlassIconPathsChatAndTheme.ChatGauge
        MioIconKey.ChatDuration -> LiquidGlassIconPathsChatAndTheme.ChatDuration
        MioIconKey.ContextCompress -> LiquidGlassIconPathsChatAndTheme.ContextCompress

        // 状态、安全与信息
        MioIconKey.Info -> LiquidGlassIconPathsChatAndTheme.Info
        MioIconKey.Security -> LiquidGlassIconPathsChatAndTheme.Security
        MioIconKey.Warning -> LiquidGlassIconPathsChatAndTheme.Warning

        // 外观、主题、字体、壁纸与日夜
        MioIconKey.Theme -> LiquidGlassIconPathsChatAndTheme.Theme
        MioIconKey.AppearanceUi -> LiquidGlassIconPathsChatAndTheme.AppearanceUi
        MioIconKey.SettingsRender -> LiquidGlassIconPathsChatAndTheme.SettingsRender
        MioIconKey.Font -> LiquidGlassIconPathsChatAndTheme.Font
        MioIconKey.Wallpaper -> LiquidGlassIconPathsChatAndTheme.Wallpaper
        MioIconKey.Sun -> LiquidGlassIconPathsChatAndTheme.Sun
        MioIconKey.Moon -> LiquidGlassIconPathsChatAndTheme.Moon
        MioIconKey.TimeSun -> LiquidGlassIconPathsChatAndTheme.TimeSun
        MioIconKey.TimeMoon -> LiquidGlassIconPathsChatAndTheme.TimeMoon

        // 设置、工具与工作环境高频入口
        MioIconKey.SettingsConfig -> LiquidGlassIconPathsSettingsAndTools.SettingsConfig
        MioIconKey.SettingsModel -> LiquidGlassIconPathsSettingsAndTools.SettingsModel
        MioIconKey.SettingsAssistant -> LiquidGlassIconPathsSettingsAndTools.SettingsAssistant
        MioIconKey.SettingsPreset -> LiquidGlassIconPathsSettingsAndTools.SettingsPreset
        MioIconKey.SettingsRegex -> LiquidGlassIconPathsSettingsAndTools.SettingsRegex
        MioIconKey.SettingsMcp -> LiquidGlassIconPathsSettingsAndTools.SettingsMcp
        MioIconKey.SettingsMcpOutline -> LiquidGlassIconPathsSettingsAndTools.SettingsMcpOutline
        MioIconKey.SettingsKnowledge -> LiquidGlassIconPathsSettingsAndTools.SettingsKnowledge
        MioIconKey.SettingsContainer -> LiquidGlassIconPathsSettingsAndTools.SettingsContainer
        MioIconKey.SettingsMemory -> LiquidGlassIconPathsSettingsAndTools.SettingsMemory
        MioIconKey.SettingsSkill -> LiquidGlassIconPathsSettingsAndTools.SettingsSkill
        MioIconKey.SettingsVoice -> LiquidGlassIconPathsSettingsAndTools.SettingsVoice
        MioIconKey.SettingsServer -> LiquidGlassIconPathsSettingsAndTools.SettingsServer
        MioIconKey.SettingsNetcapture -> LiquidGlassIconPathsSettingsAndTools.SettingsNetcapture
        MioIconKey.SettingsMediaRelay -> LiquidGlassIconPathsSettingsAndTools.SettingsMediaRelay
        MioIconKey.SettingsLogcat -> LiquidGlassIconPathsSettingsAndTools.SettingsLogcat
        MioIconKey.SettingsDeveloper -> LiquidGlassIconPathsSettingsAndTools.SettingsDeveloper
        MioIconKey.SettingsFeature -> LiquidGlassIconPathsSettingsAndTools.SettingsFeature
        MioIconKey.SettingsDataUsage -> LiquidGlassIconPathsSettingsAndTools.SettingsDataUsage
        MioIconKey.ToolBrowser -> LiquidGlassIconPathsSettingsAndTools.ToolBrowser
        MioIconKey.ToolDevice -> LiquidGlassIconPathsSettingsAndTools.ToolDevice
        MioIconKey.ToolGoal -> LiquidGlassIconPathsSettingsAndTools.ToolGoal
        MioIconKey.ToolGoogle -> LiquidGlassIconPathsSettingsAndTools.ToolGoogle
        MioIconKey.ToolSchedule -> LiquidGlassIconPathsSettingsAndTools.ToolSchedule
        MioIconKey.ToolTodo -> LiquidGlassIconPathsSettingsAndTools.ToolTodo
        MioIconKey.ToolVideo -> LiquidGlassIconPathsSettingsAndTools.ToolVideo
        MioIconKey.ToolWebFetch -> LiquidGlassIconPathsSettingsAndTools.ToolWebFetch
        MioIconKey.Folder -> LiquidGlassIconPathsSettingsAndTools.Folder
        MioIconKey.File -> LiquidGlassIconPathsSettingsAndTools.File
        MioIconKey.Shell -> LiquidGlassIconPathsSettingsAndTools.Shell
        MioIconKey.CharacterCard -> LiquidGlassIconPathsSettingsAndTools.CharacterCard
        MioIconKey.TavernBinding -> LiquidGlassIconPathsSettingsAndTools.TavernBinding
    }
}
