package com.mine.mio.core.designsystem.theme.style.packs.debug.brutalist

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.vector.ImageVector
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.icon.MioIconPack
import java.util.concurrent.ConcurrentHashMap

/**
 * 新粗野主义独立原生图标包（100 / 100 工业粗几何硬角矢量，2.4dp Square/Miter，零默认回落）。
 */
@Immutable
internal object DevBrutalistIconPack : MioIconPack {
    private val cache = ConcurrentHashMap<MioIconKey, ImageVector>()

    override fun resolve(key: MioIconKey): ImageVector =
        cache.computeIfAbsent(key) { target ->
            val (strokePath, fillPath) = pathsFor(target)
            devBrutalistStrokeVector(target.name, strokePath, fillPath)
        }

    private fun pathsFor(key: MioIconKey): Pair<String, String?> = when (key) {
        // 顶栏 / 导航 / 菜单 / 展开收起
        MioIconKey.Back -> DevBrutalistIconPathsCore.Back to null
        MioIconKey.Close -> DevBrutalistIconPathsCore.Close to null
        MioIconKey.Menu -> DevBrutalistIconPathsCore.Menu to null
        MioIconKey.MoreVertical -> DevBrutalistIconPathsCore.MoreVertical to DevBrutalistIconPathsCore.MoreVerticalFill
        MioIconKey.MoreHorizontal -> DevBrutalistIconPathsCore.MoreHorizontal to DevBrutalistIconPathsCore.MoreHorizontalFill
        MioIconKey.ChevronRight -> DevBrutalistIconPathsCore.ChevronRight to null
        MioIconKey.ChevronLeft -> DevBrutalistIconPathsCore.ChevronLeft to null
        MioIconKey.ChevronDown -> DevBrutalistIconPathsCore.ChevronDown to null
        MioIconKey.Expand -> DevBrutalistIconPathsCore.Expand to null
        MioIconKey.Collapse -> DevBrutalistIconPathsCore.Collapse to null
        MioIconKey.Restore -> DevBrutalistIconPathsCore.Restore to null
        MioIconKey.OpenExternal -> DevBrutalistIconPathsCore.OpenExternal to null
        MioIconKey.Layout -> DevBrutalistIconPathsCore.Layout to null
        MioIconKey.DragHandle -> DevBrutalistIconPathsCore.DragHandle to null
        MioIconKey.ScrollToBottom -> DevBrutalistIconPathsCore.ScrollToBottom to null

        // 底部与首页核心导航
        MioIconKey.HomeTab -> DevBrutalistIconPathsCore.HomeTab to null
        MioIconKey.HomePets -> DevBrutalistIconPathsCore.HomePets to null
        MioIconKey.HomeCreation -> DevBrutalistIconPathsCore.HomeCreation to null
        MioIconKey.HomeSettings -> DevBrutalistIconPathsCore.HomeSettings to null
        MioIconKey.ChatText -> DevBrutalistIconPathsCore.ChatText to null
        MioIconKey.Tools -> DevBrutalistIconPathsCore.Tools to null

        // 通用高频操作
        MioIconKey.Add -> DevBrutalistIconPathsCore.Add to null
        MioIconKey.Search -> DevBrutalistIconPathsCore.Search to null
        MioIconKey.Check -> DevBrutalistIconPathsCore.Check to null
        MioIconKey.Clear -> DevBrutalistIconPathsCore.Clear to null
        MioIconKey.Clean -> DevBrutalistIconPathsCore.Clean to null
        MioIconKey.Copy -> DevBrutalistIconPathsCore.Copy to null
        MioIconKey.Delete -> DevBrutalistIconPathsCore.Delete to null
        MioIconKey.Edit -> DevBrutalistIconPathsCore.Edit to null
        MioIconKey.SettingsEdit -> DevBrutalistIconPathsCore.SettingsEdit to null
        MioIconKey.Save -> DevBrutalistIconPathsCore.Save to null
        MioIconKey.Refresh -> DevBrutalistIconPathsCore.Refresh to null
        MioIconKey.Retry -> DevBrutalistIconPathsCore.Retry to null
        MioIconKey.History -> DevBrutalistIconPathsCore.History to null
        MioIconKey.Export -> DevBrutalistIconPathsCore.Export to null
        MioIconKey.Import -> DevBrutalistIconPathsCore.Import to null
        MioIconKey.DatamanageExport -> DevBrutalistIconPathsCore.DatamanageExport to null
        MioIconKey.NetcaptureExport -> DevBrutalistIconPathsChatAndTheme.NetcaptureExport to null
        MioIconKey.ContainerImport -> DevBrutalistIconPathsChatAndTheme.ContainerImport to null
        MioIconKey.Visibility -> DevBrutalistIconPathsChatAndTheme.Visibility to null
        MioIconKey.VisibilityOff -> DevBrutalistIconPathsChatAndTheme.VisibilityOff to null

        // 聊天与输入区
        MioIconKey.Send -> DevBrutalistIconPathsChatAndTheme.Send to null
        MioIconKey.Stop -> DevBrutalistIconPathsChatAndTheme.Stop to DevBrutalistIconPathsChatAndTheme.StopFill
        MioIconKey.NewChat -> DevBrutalistIconPathsChatAndTheme.NewChat to null
        MioIconKey.AttachFile -> DevBrutalistIconPathsChatAndTheme.AttachFile to null
        MioIconKey.AttachImage -> DevBrutalistIconPathsChatAndTheme.AttachImage to null
        MioIconKey.AttachCamera -> DevBrutalistIconPathsChatAndTheme.AttachCamera to null
        MioIconKey.AiAgent -> DevBrutalistIconPathsChatAndTheme.AiAgent to null
        MioIconKey.Thinking -> DevBrutalistIconPathsChatAndTheme.Thinking to null
        MioIconKey.ModelTest -> DevBrutalistIconPathsChatAndTheme.ModelTest to null
        MioIconKey.ModelGet -> DevBrutalistIconPathsChatAndTheme.ModelGet to null
        MioIconKey.ModelTagArrow -> DevBrutalistIconPathsChatAndTheme.ModelTagArrow to null
        MioIconKey.ChatTask -> DevBrutalistIconPathsChatAndTheme.ChatTask to null
        MioIconKey.ChatGauge -> DevBrutalistIconPathsChatAndTheme.ChatGauge to null
        MioIconKey.ChatDuration -> DevBrutalistIconPathsChatAndTheme.ChatDuration to null
        MioIconKey.ContextCompress -> DevBrutalistIconPathsChatAndTheme.ContextCompress to null

        // 状态、安全与信息
        MioIconKey.Info -> DevBrutalistIconPathsChatAndTheme.Info to null
        MioIconKey.Security -> DevBrutalistIconPathsChatAndTheme.Security to null
        MioIconKey.Warning -> DevBrutalistIconPathsChatAndTheme.Warning to null

        // 外观、主题、字体、壁纸与日夜
        MioIconKey.Theme -> DevBrutalistIconPathsChatAndTheme.Theme to null
        MioIconKey.AppearanceUi -> DevBrutalistIconPathsChatAndTheme.AppearanceUi to null
        MioIconKey.SettingsRender -> DevBrutalistIconPathsChatAndTheme.SettingsRender to null
        MioIconKey.Font -> DevBrutalistIconPathsChatAndTheme.Font to null
        MioIconKey.Wallpaper -> DevBrutalistIconPathsChatAndTheme.Wallpaper to null
        MioIconKey.Sun -> DevBrutalistIconPathsChatAndTheme.Sun to null
        MioIconKey.Moon -> DevBrutalistIconPathsChatAndTheme.Moon to null
        MioIconKey.TimeSun -> DevBrutalistIconPathsChatAndTheme.TimeSun to null
        MioIconKey.TimeMoon -> DevBrutalistIconPathsChatAndTheme.TimeMoon to null

        // 设置、工具与工作环境高频入口
        MioIconKey.SettingsConfig -> DevBrutalistIconPathsSettingsAndTools.SettingsConfig to null
        MioIconKey.SettingsModel -> DevBrutalistIconPathsSettingsAndTools.SettingsModel to null
        MioIconKey.SettingsAssistant -> DevBrutalistIconPathsSettingsAndTools.SettingsAssistant to null
        MioIconKey.SettingsPreset -> DevBrutalistIconPathsSettingsAndTools.SettingsPreset to null
        MioIconKey.SettingsRegex -> DevBrutalistIconPathsSettingsAndTools.SettingsRegex to null
        MioIconKey.SettingsMcp -> DevBrutalistIconPathsSettingsAndTools.SettingsMcp to null
        MioIconKey.SettingsMcpOutline -> DevBrutalistIconPathsSettingsAndTools.SettingsMcpOutline to null
        MioIconKey.SettingsKnowledge -> DevBrutalistIconPathsSettingsAndTools.SettingsKnowledge to null
        MioIconKey.SettingsContainer -> DevBrutalistIconPathsSettingsAndTools.SettingsContainer to null
        MioIconKey.SettingsMemory -> DevBrutalistIconPathsSettingsAndTools.SettingsMemory to null
        MioIconKey.SettingsSkill -> DevBrutalistIconPathsSettingsAndTools.SettingsSkill to null
        MioIconKey.SettingsVoice -> DevBrutalistIconPathsSettingsAndTools.SettingsVoice to null
        MioIconKey.SettingsServer -> DevBrutalistIconPathsSettingsAndTools.SettingsServer to null
        MioIconKey.SettingsNetcapture -> DevBrutalistIconPathsSettingsAndTools.SettingsNetcapture to null
        MioIconKey.SettingsMediaRelay -> DevBrutalistIconPathsSettingsAndTools.SettingsMediaRelay to null
        MioIconKey.SettingsLogcat -> DevBrutalistIconPathsSettingsAndTools.SettingsLogcat to null
        MioIconKey.SettingsDeveloper -> DevBrutalistIconPathsSettingsAndTools.SettingsDeveloper to null
        MioIconKey.SettingsFeature -> DevBrutalistIconPathsSettingsAndTools.SettingsFeature to null
        MioIconKey.SettingsDataUsage -> DevBrutalistIconPathsSettingsAndTools.SettingsDataUsage to null
        MioIconKey.ToolBrowser -> DevBrutalistIconPathsSettingsAndTools.ToolBrowser to null
        MioIconKey.ToolDevice -> DevBrutalistIconPathsSettingsAndTools.ToolDevice to null
        MioIconKey.ToolGoal -> DevBrutalistIconPathsSettingsAndTools.ToolGoal to null
        MioIconKey.ToolGoogle -> DevBrutalistIconPathsSettingsAndTools.ToolGoogle to null
        MioIconKey.ToolSchedule -> DevBrutalistIconPathsSettingsAndTools.ToolSchedule to null
        MioIconKey.ToolTodo -> DevBrutalistIconPathsSettingsAndTools.ToolTodo to null
        MioIconKey.ToolVideo -> DevBrutalistIconPathsSettingsAndTools.ToolVideo to null
        MioIconKey.ToolWebFetch -> DevBrutalistIconPathsSettingsAndTools.ToolWebFetch to null
        MioIconKey.Folder -> DevBrutalistIconPathsSettingsAndTools.Folder to null
        MioIconKey.File -> DevBrutalistIconPathsSettingsAndTools.File to null
        MioIconKey.Shell -> DevBrutalistIconPathsSettingsAndTools.Shell to null
        MioIconKey.CharacterCard -> DevBrutalistIconPathsSettingsAndTools.CharacterCard to null
        MioIconKey.TavernBinding -> DevBrutalistIconPathsSettingsAndTools.TavernBinding to null
    }
}
