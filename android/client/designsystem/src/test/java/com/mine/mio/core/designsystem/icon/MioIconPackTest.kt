package com.mine.mio.core.designsystem.icon

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Modifier

class MioIconPackTest {

    @Test
    fun t17_everyAppIconsImageVectorPropertyIsCoveredByMioIconKeyWithExactIdentity() {
        val appIconGetters = AppIcons::class.java.declaredMethods
            .filter { method ->
                Modifier.isPublic(method.modifiers) &&
                    !Modifier.isStatic(method.modifiers) &&
                    method.parameterCount == 0 &&
                    method.name.startsWith("get") &&
                    method.returnType == ImageVector::class.java
            }
            .sortedBy { it.name }

        assertEquals(
            "Expected AppIcons to expose 96 ImageVector properties, got ${appIconGetters.size}",
            96,
            appIconGetters.size,
        )

        val resolvedByKey: Map<MioIconKey, ImageVector> = MioIconKey.entries.associateWith { key ->
            DefaultMioIconPack.resolve(key)
        }
        val missing = mutableListOf<String>()
        for (getter in appIconGetters) {
            val propertyName = getter.name.removePrefix("get")
            val appIconValue = getter.invoke(AppIcons) as ImageVector
            val matchedKey = resolvedByKey.entries.firstOrNull { (_, resolved) -> resolved === appIconValue }?.key
            if (matchedKey == null) {
                missing += propertyName
            } else {
                assertSame(
                    "DefaultMioIconPack.resolve($matchedKey) must be identical (===) to AppIcons.$propertyName",
                    appIconValue,
                    DefaultMioIconPack.resolve(matchedKey),
                )
            }
        }

        assertTrue(
            "All 96 AppIcons properties must have exact MioIconKey mappings; missing ${missing.size}: $missing",
            missing.isEmpty(),
        )
    }

    @Test
    fun allIconKeysResolveCleanlyInDefaultPack() {
        assertTrue(
            "Expected expanded MioIconKey catalog (>= 80 keys, got ${MioIconKey.entries.size})",
            MioIconKey.entries.size >= 80,
        )
        for (key in MioIconKey.entries) {
            val vector = DefaultMioIconPack.resolve(key)
            assertTrue("Expected non-blank icon name for $key", vector.name.isNotBlank())
        }
        // 原有 16 个核心键映射保持零回归
        assertEquals(AppIcons.Back, DefaultMioIconPack.resolve(MioIconKey.Back))
        assertEquals(AppIcons.Close, DefaultMioIconPack.resolve(MioIconKey.Close))
        assertEquals(AppIcons.Settings_Check, DefaultMioIconPack.resolve(MioIconKey.Check))
        assertEquals(AppIcons.More_Vertical, DefaultMioIconPack.resolve(MioIconKey.MoreVertical))
        assertEquals(AppIcons.Add, DefaultMioIconPack.resolve(MioIconKey.Add))
        assertEquals(AppIcons.Search, DefaultMioIconPack.resolve(MioIconKey.Search))
        assertEquals(AppIcons.Chat_CopyOutline, DefaultMioIconPack.resolve(MioIconKey.Copy))
        assertEquals(AppIcons.Home_Tab, DefaultMioIconPack.resolve(MioIconKey.HomeTab))
        assertEquals(AppIcons.Home_Pets, DefaultMioIconPack.resolve(MioIconKey.HomePets))
        assertEquals(AppIcons.Home_Generation, DefaultMioIconPack.resolve(MioIconKey.HomeCreation))
        assertEquals(AppIcons.Settings_Preference, DefaultMioIconPack.resolve(MioIconKey.HomeSettings))
        assertEquals(AppIcons.Chat_Text, DefaultMioIconPack.resolve(MioIconKey.ChatText))

        // 扩充主路径壳体 / 聊天 / 附件 / 设置 / 状态 / 主题 / 工具高频键映射
        assertEquals(AppIcons.Chat_Menu, DefaultMioIconPack.resolve(MioIconKey.Menu))
        assertEquals(AppIcons.Chat_More, DefaultMioIconPack.resolve(MioIconKey.MoreHorizontal))
        assertEquals(AppIcons.Chevron_Right, DefaultMioIconPack.resolve(MioIconKey.ChevronRight))
        assertEquals(AppIcons.Chevron_Left, DefaultMioIconPack.resolve(MioIconKey.ChevronLeft))
        assertEquals(AppIcons.Chat_Expand, DefaultMioIconPack.resolve(MioIconKey.Expand))
        assertEquals(AppIcons.Browser_Minimize, DefaultMioIconPack.resolve(MioIconKey.Collapse))
        assertEquals(AppIcons.Browser_Restore, DefaultMioIconPack.resolve(MioIconKey.Restore))
        assertEquals(AppIcons.Open_External, DefaultMioIconPack.resolve(MioIconKey.OpenExternal))
        assertEquals(AppIcons.Layout, DefaultMioIconPack.resolve(MioIconKey.Layout))
        assertEquals(AppIcons.Provider_Drag, DefaultMioIconPack.resolve(MioIconKey.DragHandle))
        assertEquals(AppIcons.Chat_ScrollToBottom, DefaultMioIconPack.resolve(MioIconKey.ScrollToBottom))
        assertEquals(AppIcons.Settings_Tools, DefaultMioIconPack.resolve(MioIconKey.Tools))
        assertEquals(AppIcons.Clean, DefaultMioIconPack.resolve(MioIconKey.Clean))
        assertEquals(AppIcons.Settings_Delete, DefaultMioIconPack.resolve(MioIconKey.Delete))
        assertEquals(AppIcons.Chat_Edit, DefaultMioIconPack.resolve(MioIconKey.Edit))
        assertEquals(AppIcons.Settings_Edit, DefaultMioIconPack.resolve(MioIconKey.SettingsEdit))
        assertEquals(AppIcons.Save, DefaultMioIconPack.resolve(MioIconKey.Save))
        assertEquals(AppIcons.Refresh, DefaultMioIconPack.resolve(MioIconKey.Refresh))
        assertEquals(AppIcons.Chat_Retry, DefaultMioIconPack.resolve(MioIconKey.Retry))
        assertEquals(AppIcons.History, DefaultMioIconPack.resolve(MioIconKey.History))
        assertEquals(AppIcons.Export, DefaultMioIconPack.resolve(MioIconKey.Export))
        assertEquals(AppIcons.Datamanage_Import, DefaultMioIconPack.resolve(MioIconKey.Import))
        assertEquals(AppIcons.Chat_Send, DefaultMioIconPack.resolve(MioIconKey.Send))
        assertEquals(AppIcons.Chat_Stop, DefaultMioIconPack.resolve(MioIconKey.Stop))
        assertEquals(AppIcons.Chat_New, DefaultMioIconPack.resolve(MioIconKey.NewChat))
        assertEquals(AppIcons.Composer_File, DefaultMioIconPack.resolve(MioIconKey.AttachFile))
        assertEquals(AppIcons.Composer_Image, DefaultMioIconPack.resolve(MioIconKey.AttachImage))
        assertEquals(AppIcons.Composer_Camera, DefaultMioIconPack.resolve(MioIconKey.AttachCamera))
        assertEquals(AppIcons.Agent, DefaultMioIconPack.resolve(MioIconKey.AiAgent))
        assertEquals(AppIcons.Model_Thinking, DefaultMioIconPack.resolve(MioIconKey.Thinking))
        assertEquals(AppIcons.Model_TagArrow, DefaultMioIconPack.resolve(MioIconKey.ModelTagArrow))
        assertEquals(AppIcons.Chat_Task, DefaultMioIconPack.resolve(MioIconKey.ChatTask))
        assertEquals(AppIcons.Chat_Gauge, DefaultMioIconPack.resolve(MioIconKey.ChatGauge))
        assertEquals(AppIcons.Chat_Duration, DefaultMioIconPack.resolve(MioIconKey.ChatDuration))
        assertEquals(AppIcons.Settings_ContextCompress, DefaultMioIconPack.resolve(MioIconKey.ContextCompress))
        assertEquals(AppIcons.Workenv_Info, DefaultMioIconPack.resolve(MioIconKey.Info))
        assertEquals(AppIcons.Chat_Permission, DefaultMioIconPack.resolve(MioIconKey.Security))
        assertEquals(AppIcons.Chat_Permission, DefaultMioIconPack.resolve(MioIconKey.Warning))
        assertEquals(AppIcons.Settings_Theme, DefaultMioIconPack.resolve(MioIconKey.Theme))
        assertEquals(AppIcons.Settings_Ui, DefaultMioIconPack.resolve(MioIconKey.AppearanceUi))
        assertEquals(AppIcons.Settings_Render, DefaultMioIconPack.resolve(MioIconKey.SettingsRender))
        assertEquals(AppIcons.Settings_Render, DefaultMioIconPack.resolve(MioIconKey.Font))
        assertEquals(AppIcons.Composer_Image, DefaultMioIconPack.resolve(MioIconKey.Wallpaper))
        assertEquals(AppIcons.Settings_Sun, DefaultMioIconPack.resolve(MioIconKey.Sun))
        assertEquals(AppIcons.Settings_Moon, DefaultMioIconPack.resolve(MioIconKey.Moon))
        assertEquals(AppIcons.Time_Sun, DefaultMioIconPack.resolve(MioIconKey.TimeSun))
        assertEquals(AppIcons.Time_Moon, DefaultMioIconPack.resolve(MioIconKey.TimeMoon))
        assertEquals(AppIcons.Settings_Config, DefaultMioIconPack.resolve(MioIconKey.SettingsConfig))
        assertEquals(AppIcons.Settings_Model, DefaultMioIconPack.resolve(MioIconKey.SettingsModel))
        assertEquals(AppIcons.Settings_Assistant, DefaultMioIconPack.resolve(MioIconKey.SettingsAssistant))
        assertEquals(AppIcons.Settings_Preset, DefaultMioIconPack.resolve(MioIconKey.SettingsPreset))
        assertEquals(AppIcons.Settings_Regex, DefaultMioIconPack.resolve(MioIconKey.SettingsRegex))
        assertEquals(AppIcons.Settings_Mcp, DefaultMioIconPack.resolve(MioIconKey.SettingsMcp))
        assertEquals(AppIcons.Settings_Knowledge, DefaultMioIconPack.resolve(MioIconKey.SettingsKnowledge))
        assertEquals(AppIcons.Settings_WorkEnv, DefaultMioIconPack.resolve(MioIconKey.SettingsWorkEnv))
        assertEquals(AppIcons.Settings_Memory, DefaultMioIconPack.resolve(MioIconKey.SettingsMemory))
        assertEquals(AppIcons.Settings_Skill, DefaultMioIconPack.resolve(MioIconKey.SettingsSkill))
        assertEquals(AppIcons.Settings_Voice, DefaultMioIconPack.resolve(MioIconKey.SettingsVoice))
        assertEquals(AppIcons.Settings_Server, DefaultMioIconPack.resolve(MioIconKey.SettingsServer))
        assertEquals(AppIcons.Settings_Netcapture, DefaultMioIconPack.resolve(MioIconKey.SettingsNetcapture))
        assertEquals(AppIcons.Settings_MediaRelay, DefaultMioIconPack.resolve(MioIconKey.SettingsMediaRelay))
        assertEquals(AppIcons.Settings_Logcat, DefaultMioIconPack.resolve(MioIconKey.SettingsLogcat))
        assertEquals(AppIcons.Settings_Developer, DefaultMioIconPack.resolve(MioIconKey.SettingsDeveloper))
        assertEquals(AppIcons.Settings_Feature, DefaultMioIconPack.resolve(MioIconKey.SettingsFeature))
        assertEquals(AppIcons.Settings_DataUsage, DefaultMioIconPack.resolve(MioIconKey.SettingsDataUsage))
        assertEquals(AppIcons.Tool_Video, DefaultMioIconPack.resolve(MioIconKey.ToolVideo))
        assertEquals(AppIcons.Workenv_Folder, DefaultMioIconPack.resolve(MioIconKey.Folder))
        assertEquals(AppIcons.Workenv_File, DefaultMioIconPack.resolve(MioIconKey.File))
        assertEquals(AppIcons.Workenv_Shell, DefaultMioIconPack.resolve(MioIconKey.Shell))
        assertEquals(AppIcons.Assistant_CharacterCard, DefaultMioIconPack.resolve(MioIconKey.CharacterCard))
        assertEquals(AppIcons.Assistant_TavernBinding, DefaultMioIconPack.resolve(MioIconKey.TavernBinding))

        // T17 补齐的全部 16 个新增键精确引用映射
        assertSame(AppIcons.Model_Test, DefaultMioIconPack.resolve(MioIconKey.ModelTest))
        assertSame(AppIcons.Model_Get, DefaultMioIconPack.resolve(MioIconKey.ModelGet))
        assertSame(AppIcons.Settings_Mcp_Outline, DefaultMioIconPack.resolve(MioIconKey.SettingsMcpOutline))
        assertSame(AppIcons.Netcapture_Export, DefaultMioIconPack.resolve(MioIconKey.NetcaptureExport))
        assertSame(AppIcons.Workenv_Import, DefaultMioIconPack.resolve(MioIconKey.WorkenvImport))
        assertSame(AppIcons.Datamanage_Export, DefaultMioIconPack.resolve(MioIconKey.DatamanageExport))
        assertSame(AppIcons.Tool_Browser, DefaultMioIconPack.resolve(MioIconKey.ToolBrowser))
        assertSame(AppIcons.Tool_Device, DefaultMioIconPack.resolve(MioIconKey.ToolDevice))
        assertSame(AppIcons.Tool_Goal, DefaultMioIconPack.resolve(MioIconKey.ToolGoal))
        assertSame(AppIcons.Tool_Google, DefaultMioIconPack.resolve(MioIconKey.ToolGoogle))
        assertSame(AppIcons.Tool_Hanime, DefaultMioIconPack.resolve(MioIconKey.ToolHanime))
        assertSame(AppIcons.Tool_Moegirl, DefaultMioIconPack.resolve(MioIconKey.ToolMoegirl))
        assertSame(AppIcons.Tool_Schedule, DefaultMioIconPack.resolve(MioIconKey.ToolSchedule))
        assertSame(AppIcons.Tool_Todo, DefaultMioIconPack.resolve(MioIconKey.ToolTodo))
        assertSame(AppIcons.Tool_Vercel, DefaultMioIconPack.resolve(MioIconKey.ToolVercel))
        assertSame(AppIcons.Tool_WebGrab, DefaultMioIconPack.resolve(MioIconKey.ToolWebGrab))
    }

    @Test
    fun customIconPackOverridesCheckAndFallsBackForAllOtherKeys() {
        val customCheck = ImageVector.Builder(
            name = "CustomCheck",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(fill = SolidColor(Color.Black)) {
                moveTo(0f, 0f)
                lineTo(24f, 24f)
                close()
            }
        }.build()

        val customSend = ImageVector.Builder(
            name = "CustomSend",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(fill = SolidColor(Color.Black)) {
                moveTo(2f, 2f)
                lineTo(22f, 12f)
                lineTo(2f, 22f)
                close()
            }
        }.build()

        val customPack = object : DelegatingMioIconPack() {
            override fun resolve(key: MioIconKey): ImageVector = when (key) {
                MioIconKey.Check -> customCheck
                MioIconKey.Send -> customSend
                else -> super.resolve(key)
            }
        }

        assertSame(customCheck, customPack.resolve(MioIconKey.Check))
        assertSame(customSend, customPack.resolve(MioIconKey.Send))
        for (key in MioIconKey.entries) {
            if (key != MioIconKey.Check && key != MioIconKey.Send) {
                assertSame(
                    "Expected fallback to DefaultMioIconPack for $key",
                    DefaultMioIconPack.resolve(key),
                    customPack.resolve(key),
                )
            }
        }
    }
}
