package com.mine.mio.core.designsystem.theme.style.packs.original.icon

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.vector.ImageVector
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.icon.MioIconPack
import java.util.concurrent.ConcurrentHashMap

/**
 * Mio 原风独立原生图标包（100 / 100 人文圆端柔线 1.8dp 矢量，零默认回落）。
 * 覆盖全部 [MioIconKey] 并为 7 枚原借用别名键提供独立字形，按需懒构建并缓存。
 */
@Immutable
object OriginalIconPack : MioIconPack {
    private val cache = ConcurrentHashMap<MioIconKey, ImageVector>()

    override fun resolve(key: MioIconKey): ImageVector =
        cache.computeIfAbsent(key) { target ->
            val (strokePath, fillPath) = glyphSpecFor(target)
            originalStrokeVector(target.name, strokePath, fillPath)
        }

    private fun glyphSpecFor(key: MioIconKey): Pair<String, String?> = when (key) {
        // 顶栏 / 导航 / 菜单 / 展开收起（15）
        MioIconKey.Back -> OriginalIconPathsCore.Back to null
        MioIconKey.Close -> OriginalIconPathsCore.Close to null
        MioIconKey.Menu -> OriginalIconPathsCore.Menu to null
        MioIconKey.MoreVertical -> OriginalIconPathsCore.MoreVertical to OriginalIconPathsCore.MoreVerticalFill
        MioIconKey.MoreHorizontal -> OriginalIconPathsCore.MoreHorizontal to OriginalIconPathsCore.MoreHorizontalFill
        MioIconKey.ChevronRight -> OriginalIconPathsCore.ChevronRight to null
        MioIconKey.ChevronLeft -> OriginalIconPathsCore.ChevronLeft to null
        MioIconKey.ChevronDown -> OriginalIconPathsCore.ChevronDown to null
        MioIconKey.Expand -> OriginalIconPathsCore.Expand to null
        MioIconKey.Collapse -> OriginalIconPathsCore.Collapse to null
        MioIconKey.Restore -> OriginalIconPathsCore.Restore to null
        MioIconKey.OpenExternal -> OriginalIconPathsCore.OpenExternal to null
        MioIconKey.Layout -> OriginalIconPathsCore.Layout to null
        MioIconKey.DragHandle -> OriginalIconPathsCore.DragHandle to null
        MioIconKey.ScrollToBottom -> OriginalIconPathsCore.ScrollToBottom to null

        // 底部与首页核心导航（6）
        MioIconKey.HomeTab -> OriginalIconPathsCore.HomeTab to null
        MioIconKey.HomePets -> OriginalIconPathsCore.HomePets to null
        MioIconKey.HomeCreation -> OriginalIconPathsCore.HomeCreation to null
        MioIconKey.HomeSettings -> OriginalIconPathsCore.HomeSettings to null
        MioIconKey.ChatText -> OriginalIconPathsCore.ChatText to null
        MioIconKey.Tools -> OriginalIconPathsCore.Tools to null

        // 通用高频操作（16）
        MioIconKey.Add -> OriginalIconPathsCore.Add to null
        MioIconKey.Search -> OriginalIconPathsCore.Search to null
        MioIconKey.Check -> OriginalIconPathsCore.Check to null
        MioIconKey.Clear -> OriginalIconPathsCore.Clear to null
        MioIconKey.Clean -> OriginalIconPathsCore.Clean to null
        MioIconKey.Copy -> OriginalIconPathsCore.Copy to null
        MioIconKey.Delete -> OriginalIconPathsCore.Delete to null
        MioIconKey.Edit -> OriginalIconPathsCore.Edit to null
        MioIconKey.SettingsEdit -> OriginalIconPathsCore.SettingsEdit to null
        MioIconKey.Save -> OriginalIconPathsCore.Save to null
        MioIconKey.Refresh -> OriginalIconPathsCore.Refresh to null
        MioIconKey.Retry -> OriginalIconPathsCore.Retry to null
        MioIconKey.History -> OriginalIconPathsCore.History to null
        MioIconKey.Export -> OriginalIconPathsCore.Export to null
        MioIconKey.Import -> OriginalIconPathsCore.Import to null
        MioIconKey.DatamanageExport -> OriginalIconPathsCore.DatamanageExport to null

        // 导入导出补充 & 独立可见性（4）
        MioIconKey.NetcaptureExport -> OriginalIconPathsChatAndTheme.NetcaptureExport to null
        MioIconKey.ContainerImport -> OriginalIconPathsChatAndTheme.ContainerImport to null
        MioIconKey.Visibility -> OriginalIconPathsChatAndTheme.Visibility to null
        MioIconKey.VisibilityOff -> OriginalIconPathsChatAndTheme.VisibilityOff to null

        // 聊天与输入区（15）
        MioIconKey.Send -> OriginalIconPathsChatAndTheme.Send to null
        MioIconKey.Stop -> OriginalIconPathsChatAndTheme.Stop to OriginalIconPathsChatAndTheme.StopFill
        MioIconKey.NewChat -> OriginalIconPathsChatAndTheme.NewChat to null
        MioIconKey.AttachFile -> OriginalIconPathsChatAndTheme.AttachFile to null
        MioIconKey.AttachImage -> OriginalIconPathsChatAndTheme.AttachImage to null
        MioIconKey.AttachCamera -> OriginalIconPathsChatAndTheme.AttachCamera to null
        MioIconKey.AiAgent -> OriginalIconPathsChatAndTheme.AiAgent to null
        MioIconKey.Thinking -> OriginalIconPathsChatAndTheme.Thinking to null
        MioIconKey.ModelTest -> OriginalIconPathsChatAndTheme.ModelTest to null
        MioIconKey.ModelGet -> OriginalIconPathsChatAndTheme.ModelGet to null
        MioIconKey.ModelTagArrow -> OriginalIconPathsChatAndTheme.ModelTagArrow to null
        MioIconKey.ChatTask -> OriginalIconPathsChatAndTheme.ChatTask to null
        MioIconKey.ChatGauge -> OriginalIconPathsChatAndTheme.ChatGauge to null
        MioIconKey.ChatDuration -> OriginalIconPathsChatAndTheme.ChatDuration to null
        MioIconKey.ContextCompress -> OriginalIconPathsChatAndTheme.ContextCompress to null

        // 状态、安全与信息（3）
        MioIconKey.Info -> OriginalIconPathsChatAndTheme.Info to null
        MioIconKey.Security -> OriginalIconPathsChatAndTheme.Security to null
        MioIconKey.Warning -> OriginalIconPathsChatAndTheme.Warning to null

        // 外观、主题、字体、壁纸与日夜（9）
        MioIconKey.Theme -> OriginalIconPathsChatAndTheme.Theme to null
        MioIconKey.AppearanceUi -> OriginalIconPathsChatAndTheme.AppearanceUi to null
        MioIconKey.SettingsRender -> OriginalIconPathsChatAndTheme.SettingsRender to null
        MioIconKey.Font -> OriginalIconPathsChatAndTheme.Font to null
        MioIconKey.Wallpaper -> OriginalIconPathsChatAndTheme.Wallpaper to null
        MioIconKey.Sun -> OriginalIconPathsChatAndTheme.Sun to null
        MioIconKey.Moon -> OriginalIconPathsChatAndTheme.Moon to null
        MioIconKey.TimeSun -> OriginalIconPathsChatAndTheme.TimeSun to null
        MioIconKey.TimeMoon -> OriginalIconPathsChatAndTheme.TimeMoon to null

        // 设置、工具与工作环境高频入口（35）
        MioIconKey.SettingsConfig -> OriginalIconPathsSettingsAndTools.SettingsConfig to null
        MioIconKey.SettingsModel -> OriginalIconPathsSettingsAndTools.SettingsModel to null
        MioIconKey.SettingsAssistant -> OriginalIconPathsSettingsAndTools.SettingsAssistant to null
        MioIconKey.SettingsPreset -> OriginalIconPathsSettingsAndTools.SettingsPreset to null
        MioIconKey.SettingsRegex -> OriginalIconPathsSettingsAndTools.SettingsRegex to null
        MioIconKey.SettingsMcp -> OriginalIconPathsSettingsAndTools.SettingsMcp to null
        MioIconKey.SettingsMcpOutline -> OriginalIconPathsSettingsAndTools.SettingsMcpOutline to null
        MioIconKey.SettingsKnowledge -> OriginalIconPathsSettingsAndTools.SettingsKnowledge to null
        MioIconKey.SettingsContainer -> OriginalIconPathsSettingsAndTools.SettingsContainer to null
        MioIconKey.SettingsMemory -> OriginalIconPathsSettingsAndTools.SettingsMemory to null
        MioIconKey.SettingsSkill -> OriginalIconPathsSettingsAndTools.SettingsSkill to null
        MioIconKey.SettingsVoice -> OriginalIconPathsSettingsAndTools.SettingsVoice to null
        MioIconKey.SettingsServer -> OriginalIconPathsSettingsAndTools.SettingsServer to null
        MioIconKey.SettingsNetcapture -> OriginalIconPathsSettingsAndTools.SettingsNetcapture to null
        MioIconKey.SettingsMediaRelay -> OriginalIconPathsSettingsAndTools.SettingsMediaRelay to null
        MioIconKey.SettingsLogcat -> OriginalIconPathsSettingsAndTools.SettingsLogcat to null
        MioIconKey.SettingsDeveloper -> OriginalIconPathsSettingsAndTools.SettingsDeveloper to null
        MioIconKey.SettingsFeature -> OriginalIconPathsSettingsAndTools.SettingsFeature to null
        MioIconKey.SettingsDataUsage -> OriginalIconPathsSettingsAndTools.SettingsDataUsage to null
        MioIconKey.ToolBrowser -> OriginalIconPathsSettingsAndTools.ToolBrowser to null
        MioIconKey.ToolDevice -> OriginalIconPathsSettingsAndTools.ToolDevice to null
        MioIconKey.ToolGoal -> OriginalIconPathsSettingsAndTools.ToolGoal to null
        MioIconKey.ToolGoogle -> OriginalIconPathsSettingsAndTools.ToolGoogle to null
        MioIconKey.ToolSchedule -> OriginalIconPathsSettingsAndTools.ToolSchedule to null
        MioIconKey.ToolTodo -> OriginalIconPathsSettingsAndTools.ToolTodo to null
        MioIconKey.ToolVideo -> OriginalIconPathsSettingsAndTools.ToolVideo to null
        MioIconKey.ToolWebFetch -> OriginalIconPathsSettingsAndTools.ToolWebFetch to null
        MioIconKey.Folder -> OriginalIconPathsSettingsAndTools.Folder to null
        MioIconKey.File -> OriginalIconPathsSettingsAndTools.File to null
        MioIconKey.Shell -> OriginalIconPathsSettingsAndTools.Shell to null
        MioIconKey.CharacterCard -> OriginalIconPathsSettingsAndTools.CharacterCard to null
        MioIconKey.TavernBinding -> OriginalIconPathsSettingsAndTools.TavernBinding to null
    }
}
