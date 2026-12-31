package com.mine.mio.core.designsystem.theme.style.packs.m3e.icon

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.vector.ImageVector
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.icon.MioIconPack
import java.util.concurrent.ConcurrentHashMap

/**
 * Material 3 Expressive 独立原生图标包（100 / 100 Material Symbols Rounded 矢量，零默认回落）。
 * 为全部 [MioIconKey]（含 7 枚原借用别名键）提供独立懒缓存矢量字形。
 */
@Immutable
object M3eIconPack : MioIconPack {
    private val cache = ConcurrentHashMap<MioIconKey, ImageVector>()

    override fun resolve(key: MioIconKey): ImageVector =
        cache.computeIfAbsent(key) { target -> m3eSymbolVector(target.name, pathDataFor(target)) }

    private fun pathDataFor(key: MioIconKey): String = when (key) {
        // 顶栏 / 导航 / 菜单 / 展开收起
        MioIconKey.Back -> M3eIconPathsCore.Back
        MioIconKey.Close -> M3eIconPathsCore.Close
        MioIconKey.Menu -> M3eIconPathsCore.Menu
        MioIconKey.MoreVertical -> M3eIconPathsCore.MoreVertical
        MioIconKey.MoreHorizontal -> M3eIconPathsCore.MoreHorizontal
        MioIconKey.ChevronRight -> M3eIconPathsCore.ChevronRight
        MioIconKey.ChevronLeft -> M3eIconPathsCore.ChevronLeft
        MioIconKey.ChevronDown -> M3eIconPathsCore.ChevronDown
        MioIconKey.Expand -> M3eIconPathsCore.Expand
        MioIconKey.Collapse -> M3eIconPathsCore.Collapse
        MioIconKey.Restore -> M3eIconPathsCore.Restore
        MioIconKey.OpenExternal -> M3eIconPathsCore.OpenExternal
        MioIconKey.Layout -> M3eIconPathsCore.Layout
        MioIconKey.DragHandle -> M3eIconPathsCore.DragHandle
        MioIconKey.ScrollToBottom -> M3eIconPathsCore.ScrollToBottom

        // 底部与首页核心导航
        MioIconKey.HomeTab -> M3eIconPathsCore.HomeTab
        MioIconKey.HomePets -> M3eIconPathsCore.HomePets
        MioIconKey.HomeCreation -> M3eIconPathsCore.HomeCreation
        MioIconKey.HomeSettings -> M3eIconPathsCore.HomeSettings
        MioIconKey.ChatText -> M3eIconPathsCore.ChatText
        MioIconKey.Tools -> M3eIconPathsCore.Tools

        // 通用高频操作
        MioIconKey.Add -> M3eIconPathsCore.Add
        MioIconKey.Search -> M3eIconPathsCore.Search
        MioIconKey.Check -> M3eIconPathsCore.Check
        MioIconKey.Clear -> M3eIconPathsCore.Clear
        MioIconKey.Clean -> M3eIconPathsCore.Clean
        MioIconKey.Copy -> M3eIconPathsCore.Copy
        MioIconKey.Delete -> M3eIconPathsCore.Delete
        MioIconKey.Edit -> M3eIconPathsCore.Edit
        MioIconKey.SettingsEdit -> M3eIconPathsCore.SettingsEdit
        MioIconKey.Save -> M3eIconPathsCore.Save
        MioIconKey.Refresh -> M3eIconPathsCore.Refresh
        MioIconKey.Retry -> M3eIconPathsCore.Retry
        MioIconKey.History -> M3eIconPathsCore.History
        MioIconKey.Export -> M3eIconPathsCore.Export
        MioIconKey.Import -> M3eIconPathsCore.Import
        MioIconKey.DatamanageExport -> M3eIconPathsCore.DatamanageExport
        MioIconKey.NetcaptureExport -> M3eIconPathsChatAndTheme.NetcaptureExport
        MioIconKey.ContainerImport -> M3eIconPathsChatAndTheme.ContainerImport
        MioIconKey.Visibility -> M3eIconPathsChatAndTheme.Visibility
        MioIconKey.VisibilityOff -> M3eIconPathsChatAndTheme.VisibilityOff

        // 聊天与输入区
        MioIconKey.Send -> M3eIconPathsChatAndTheme.Send
        MioIconKey.Stop -> M3eIconPathsChatAndTheme.Stop
        MioIconKey.NewChat -> M3eIconPathsChatAndTheme.NewChat
        MioIconKey.AttachFile -> M3eIconPathsChatAndTheme.AttachFile
        MioIconKey.AttachImage -> M3eIconPathsChatAndTheme.AttachImage
        MioIconKey.AttachCamera -> M3eIconPathsChatAndTheme.AttachCamera
        MioIconKey.AiAgent -> M3eIconPathsChatAndTheme.AiAgent
        MioIconKey.Thinking -> M3eIconPathsChatAndTheme.Thinking
        MioIconKey.ModelTest -> M3eIconPathsChatAndTheme.ModelTest
        MioIconKey.ModelGet -> M3eIconPathsChatAndTheme.ModelGet
        MioIconKey.ModelTagArrow -> M3eIconPathsChatAndTheme.ModelTagArrow
        MioIconKey.ChatTask -> M3eIconPathsChatAndTheme.ChatTask
        MioIconKey.ChatGauge -> M3eIconPathsChatAndTheme.ChatGauge
        MioIconKey.ChatDuration -> M3eIconPathsChatAndTheme.ChatDuration
        MioIconKey.ContextCompress -> M3eIconPathsChatAndTheme.ContextCompress

        // 状态、安全与信息
        MioIconKey.Info -> M3eIconPathsChatAndTheme.Info
        MioIconKey.Security -> M3eIconPathsChatAndTheme.Security
        MioIconKey.Warning -> M3eIconPathsChatAndTheme.Warning

        // 外观、主题、字体、壁纸与日夜
        MioIconKey.Theme -> M3eIconPathsChatAndTheme.Theme
        MioIconKey.AppearanceUi -> M3eIconPathsChatAndTheme.AppearanceUi
        MioIconKey.SettingsRender -> M3eIconPathsChatAndTheme.SettingsRender
        MioIconKey.Font -> M3eIconPathsChatAndTheme.Font
        MioIconKey.Wallpaper -> M3eIconPathsChatAndTheme.Wallpaper
        MioIconKey.Sun -> M3eIconPathsChatAndTheme.Sun
        MioIconKey.Moon -> M3eIconPathsChatAndTheme.Moon
        MioIconKey.TimeSun -> M3eIconPathsChatAndTheme.TimeSun
        MioIconKey.TimeMoon -> M3eIconPathsChatAndTheme.TimeMoon

        // 设置、工具与工作环境高频入口
        MioIconKey.SettingsConfig -> M3eIconPathsSettingsAndTools.SettingsConfig
        MioIconKey.SettingsModel -> M3eIconPathsSettingsAndTools.SettingsModel
        MioIconKey.SettingsAssistant -> M3eIconPathsSettingsAndTools.SettingsAssistant
        MioIconKey.SettingsPreset -> M3eIconPathsSettingsAndTools.SettingsPreset
        MioIconKey.SettingsRegex -> M3eIconPathsSettingsAndTools.SettingsRegex
        MioIconKey.SettingsMcp -> M3eIconPathsSettingsAndTools.SettingsMcp
        MioIconKey.SettingsMcpOutline -> M3eIconPathsSettingsAndTools.SettingsMcpOutline
        MioIconKey.SettingsKnowledge -> M3eIconPathsSettingsAndTools.SettingsKnowledge
        MioIconKey.SettingsContainer -> M3eIconPathsSettingsAndTools.SettingsContainer
        MioIconKey.SettingsMemory -> M3eIconPathsSettingsAndTools.SettingsMemory
        MioIconKey.SettingsSkill -> M3eIconPathsSettingsAndTools.SettingsSkill
        MioIconKey.SettingsVoice -> M3eIconPathsSettingsAndTools.SettingsVoice
        MioIconKey.SettingsServer -> M3eIconPathsSettingsAndTools.SettingsServer
        MioIconKey.SettingsNetcapture -> M3eIconPathsSettingsAndTools.SettingsNetcapture
        MioIconKey.SettingsMediaRelay -> M3eIconPathsSettingsAndTools.SettingsMediaRelay
        MioIconKey.SettingsLogcat -> M3eIconPathsSettingsAndTools.SettingsLogcat
        MioIconKey.SettingsDeveloper -> M3eIconPathsSettingsAndTools.SettingsDeveloper
        MioIconKey.SettingsFeature -> M3eIconPathsSettingsAndTools.SettingsFeature
        MioIconKey.SettingsDataUsage -> M3eIconPathsSettingsAndTools.SettingsDataUsage
        MioIconKey.ToolBrowser -> M3eIconPathsSettingsAndTools.ToolBrowser
        MioIconKey.ToolDevice -> M3eIconPathsSettingsAndTools.ToolDevice
        MioIconKey.ToolGoal -> M3eIconPathsSettingsAndTools.ToolGoal
        MioIconKey.ToolGoogle -> M3eIconPathsSettingsAndTools.ToolGoogle
        MioIconKey.ToolSchedule -> M3eIconPathsSettingsAndTools.ToolSchedule
        MioIconKey.ToolTodo -> M3eIconPathsSettingsAndTools.ToolTodo
        MioIconKey.ToolVideo -> M3eIconPathsSettingsAndTools.ToolVideo
        MioIconKey.ToolWebFetch -> M3eIconPathsSettingsAndTools.ToolWebFetch
        MioIconKey.Folder -> M3eIconPathsSettingsAndTools.Folder
        MioIconKey.File -> M3eIconPathsSettingsAndTools.File
        MioIconKey.Shell -> M3eIconPathsSettingsAndTools.Shell
        MioIconKey.CharacterCard -> M3eIconPathsSettingsAndTools.CharacterCard
        MioIconKey.TavernBinding -> M3eIconPathsSettingsAndTools.TavernBinding
    }
}
