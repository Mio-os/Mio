package com.mine.mio.core.designsystem.theme.style.packs.debug.eink

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.vector.ImageVector
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.icon.MioIconPack
import java.util.concurrent.ConcurrentHashMap

/**
 * 电子墨水独立原生图标包（100 / 100 单色钢笔细线矢量，1.35dp Butt/Miter，零默认回落）。
 */
@Immutable
internal object DevEinkIconPack : MioIconPack {
    private val cache = ConcurrentHashMap<MioIconKey, ImageVector>()

    override fun resolve(key: MioIconKey): ImageVector =
        cache.computeIfAbsent(key) { target ->
            val (strokePath, fillPath) = pathsFor(target)
            devEinkStrokeVector(target.name, strokePath, fillPath)
        }

    private fun pathsFor(key: MioIconKey): Pair<String, String?> = when (key) {
        // 顶栏 / 导航 / 菜单 / 展开收起
        MioIconKey.Back -> DevEinkIconPathsCore.Back to null
        MioIconKey.Close -> DevEinkIconPathsCore.Close to null
        MioIconKey.Menu -> DevEinkIconPathsCore.Menu to null
        MioIconKey.MoreVertical -> DevEinkIconPathsCore.MoreVertical to DevEinkIconPathsCore.MoreVerticalFill
        MioIconKey.MoreHorizontal -> DevEinkIconPathsCore.MoreHorizontal to DevEinkIconPathsCore.MoreHorizontalFill
        MioIconKey.ChevronRight -> DevEinkIconPathsCore.ChevronRight to null
        MioIconKey.ChevronLeft -> DevEinkIconPathsCore.ChevronLeft to null
        MioIconKey.ChevronDown -> DevEinkIconPathsCore.ChevronDown to null
        MioIconKey.Expand -> DevEinkIconPathsCore.Expand to null
        MioIconKey.Collapse -> DevEinkIconPathsCore.Collapse to null
        MioIconKey.Restore -> DevEinkIconPathsCore.Restore to null
        MioIconKey.OpenExternal -> DevEinkIconPathsCore.OpenExternal to null
        MioIconKey.Layout -> DevEinkIconPathsCore.Layout to null
        MioIconKey.DragHandle -> DevEinkIconPathsCore.DragHandle to null
        MioIconKey.ScrollToBottom -> DevEinkIconPathsCore.ScrollToBottom to null

        // 底部与首页核心导航
        MioIconKey.HomeTab -> DevEinkIconPathsCore.HomeTab to null
        MioIconKey.HomePets -> DevEinkIconPathsCore.HomePets to null
        MioIconKey.HomeCreation -> DevEinkIconPathsCore.HomeCreation to null
        MioIconKey.HomeSettings -> DevEinkIconPathsCore.HomeSettings to null
        MioIconKey.ChatText -> DevEinkIconPathsCore.ChatText to null
        MioIconKey.Tools -> DevEinkIconPathsCore.Tools to null

        // 通用高频操作
        MioIconKey.Add -> DevEinkIconPathsCore.Add to null
        MioIconKey.Search -> DevEinkIconPathsCore.Search to null
        MioIconKey.Check -> DevEinkIconPathsCore.Check to null
        MioIconKey.Clear -> DevEinkIconPathsCore.Clear to null
        MioIconKey.Clean -> DevEinkIconPathsCore.Clean to null
        MioIconKey.Copy -> DevEinkIconPathsCore.Copy to null
        MioIconKey.Delete -> DevEinkIconPathsCore.Delete to null
        MioIconKey.Edit -> DevEinkIconPathsCore.Edit to null
        MioIconKey.SettingsEdit -> DevEinkIconPathsCore.SettingsEdit to null
        MioIconKey.Save -> DevEinkIconPathsCore.Save to null
        MioIconKey.Refresh -> DevEinkIconPathsCore.Refresh to null
        MioIconKey.Retry -> DevEinkIconPathsCore.Retry to null
        MioIconKey.History -> DevEinkIconPathsCore.History to null
        MioIconKey.Export -> DevEinkIconPathsCore.Export to null
        MioIconKey.Import -> DevEinkIconPathsCore.Import to null
        MioIconKey.DatamanageExport -> DevEinkIconPathsCore.DatamanageExport to null
        MioIconKey.NetcaptureExport -> DevEinkIconPathsChatAndTheme.NetcaptureExport to null
        MioIconKey.ContainerImport -> DevEinkIconPathsChatAndTheme.ContainerImport to null
        MioIconKey.Visibility -> DevEinkIconPathsChatAndTheme.Visibility to null
        MioIconKey.VisibilityOff -> DevEinkIconPathsChatAndTheme.VisibilityOff to null

        // 聊天与输入区
        MioIconKey.Send -> DevEinkIconPathsChatAndTheme.Send to null
        MioIconKey.Stop -> DevEinkIconPathsChatAndTheme.Stop to null
        MioIconKey.NewChat -> DevEinkIconPathsChatAndTheme.NewChat to null
        MioIconKey.AttachFile -> DevEinkIconPathsChatAndTheme.AttachFile to null
        MioIconKey.AttachImage -> DevEinkIconPathsChatAndTheme.AttachImage to null
        MioIconKey.AttachCamera -> DevEinkIconPathsChatAndTheme.AttachCamera to null
        MioIconKey.AiAgent -> DevEinkIconPathsChatAndTheme.AiAgent to null
        MioIconKey.Thinking -> DevEinkIconPathsChatAndTheme.Thinking to null
        MioIconKey.ModelTest -> DevEinkIconPathsChatAndTheme.ModelTest to null
        MioIconKey.ModelGet -> DevEinkIconPathsChatAndTheme.ModelGet to null
        MioIconKey.ModelTagArrow -> DevEinkIconPathsChatAndTheme.ModelTagArrow to null
        MioIconKey.ChatTask -> DevEinkIconPathsChatAndTheme.ChatTask to null
        MioIconKey.ChatGauge -> DevEinkIconPathsChatAndTheme.ChatGauge to null
        MioIconKey.ChatDuration -> DevEinkIconPathsChatAndTheme.ChatDuration to null
        MioIconKey.ContextCompress -> DevEinkIconPathsChatAndTheme.ContextCompress to null

        // 状态、安全与信息
        MioIconKey.Info -> DevEinkIconPathsChatAndTheme.Info to null
        MioIconKey.Security -> DevEinkIconPathsChatAndTheme.Security to null
        MioIconKey.Warning -> DevEinkIconPathsChatAndTheme.Warning to null

        // 外观、主题、字体、壁纸与日夜
        MioIconKey.Theme -> DevEinkIconPathsChatAndTheme.Theme to null
        MioIconKey.AppearanceUi -> DevEinkIconPathsChatAndTheme.AppearanceUi to null
        MioIconKey.SettingsRender -> DevEinkIconPathsChatAndTheme.SettingsRender to null
        MioIconKey.Font -> DevEinkIconPathsChatAndTheme.Font to null
        MioIconKey.Wallpaper -> DevEinkIconPathsChatAndTheme.Wallpaper to null
        MioIconKey.Sun -> DevEinkIconPathsChatAndTheme.Sun to null
        MioIconKey.Moon -> DevEinkIconPathsChatAndTheme.Moon to null
        MioIconKey.TimeSun -> DevEinkIconPathsChatAndTheme.TimeSun to null
        MioIconKey.TimeMoon -> DevEinkIconPathsChatAndTheme.TimeMoon to null

        // 设置、工具与工作环境高频入口
        MioIconKey.SettingsConfig -> DevEinkIconPathsSettingsAndTools.SettingsConfig to null
        MioIconKey.SettingsModel -> DevEinkIconPathsSettingsAndTools.SettingsModel to null
        MioIconKey.SettingsAssistant -> DevEinkIconPathsSettingsAndTools.SettingsAssistant to null
        MioIconKey.SettingsPreset -> DevEinkIconPathsSettingsAndTools.SettingsPreset to null
        MioIconKey.SettingsRegex -> DevEinkIconPathsSettingsAndTools.SettingsRegex to null
        MioIconKey.SettingsMcp -> DevEinkIconPathsSettingsAndTools.SettingsMcp to null
        MioIconKey.SettingsMcpOutline -> DevEinkIconPathsSettingsAndTools.SettingsMcpOutline to null
        MioIconKey.SettingsKnowledge -> DevEinkIconPathsSettingsAndTools.SettingsKnowledge to null
        MioIconKey.SettingsContainer -> DevEinkIconPathsSettingsAndTools.SettingsContainer to null
        MioIconKey.SettingsMemory -> DevEinkIconPathsSettingsAndTools.SettingsMemory to null
        MioIconKey.SettingsSkill -> DevEinkIconPathsSettingsAndTools.SettingsSkill to null
        MioIconKey.SettingsVoice -> DevEinkIconPathsSettingsAndTools.SettingsVoice to null
        MioIconKey.SettingsServer -> DevEinkIconPathsSettingsAndTools.SettingsServer to null
        MioIconKey.SettingsNetcapture -> DevEinkIconPathsSettingsAndTools.SettingsNetcapture to null
        MioIconKey.SettingsMediaRelay -> DevEinkIconPathsSettingsAndTools.SettingsMediaRelay to null
        MioIconKey.SettingsLogcat -> DevEinkIconPathsSettingsAndTools.SettingsLogcat to null
        MioIconKey.SettingsDeveloper -> DevEinkIconPathsSettingsAndTools.SettingsDeveloper to null
        MioIconKey.SettingsFeature -> DevEinkIconPathsSettingsAndTools.SettingsFeature to null
        MioIconKey.SettingsDataUsage -> DevEinkIconPathsSettingsAndTools.SettingsDataUsage to null
        MioIconKey.ToolBrowser -> DevEinkIconPathsSettingsAndTools.ToolBrowser to null
        MioIconKey.ToolDevice -> DevEinkIconPathsSettingsAndTools.ToolDevice to null
        MioIconKey.ToolGoal -> DevEinkIconPathsSettingsAndTools.ToolGoal to null
        MioIconKey.ToolGoogle -> DevEinkIconPathsSettingsAndTools.ToolGoogle to null
        MioIconKey.ToolSchedule -> DevEinkIconPathsSettingsAndTools.ToolSchedule to null
        MioIconKey.ToolTodo -> DevEinkIconPathsSettingsAndTools.ToolTodo to null
        MioIconKey.ToolVideo -> DevEinkIconPathsSettingsAndTools.ToolVideo to null
        MioIconKey.ToolWebFetch -> DevEinkIconPathsSettingsAndTools.ToolWebFetch to null
        MioIconKey.Folder -> DevEinkIconPathsSettingsAndTools.Folder to null
        MioIconKey.File -> DevEinkIconPathsSettingsAndTools.File to null
        MioIconKey.Shell -> DevEinkIconPathsSettingsAndTools.Shell to null
        MioIconKey.CharacterCard -> DevEinkIconPathsSettingsAndTools.CharacterCard to null
        MioIconKey.TavernBinding -> DevEinkIconPathsSettingsAndTools.TavernBinding to null
    }
}
