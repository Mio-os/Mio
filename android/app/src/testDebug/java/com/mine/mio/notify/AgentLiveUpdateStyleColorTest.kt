package com.mine.mio.notify

import androidx.compose.ui.graphics.toArgb
import com.mine.mio.AppTestStyleBootstrapApplication
import com.mine.mio.MioApp
import com.mine.mio.core.color.AndroidColorSource
import com.mine.mio.core.color.PresetThemes
import com.mine.mio.core.designsystem.theme.style.StyleResolver
import com.mine.mio.core.designsystem.theme.style.packs.debug.DebugStylePackController
import com.mine.mio.core.designsystem.theme.style.packs.debug.DevEinkPack
import com.mine.mio.core.designsystem.theme.style.packs.original.MioOriginalPack
import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.model.ColorMode
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.ThemeSettings
import java.lang.reflect.Proxy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * T-A1（真入口 Robolectric 验证）：
 * 经由真实 `MioApp.resolveCurrentNotificationAccentColors` 与 `AgentLiveUpdateRenderer` 实例，
 * 实证通知栏前景强调色严格经激活 `StylePack` 单咽喉派生，彻底淘汰硬编码 0xFF2563EB / 0xFFDC2626。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = AppTestStyleBootstrapApplication::class)
class AgentLiveUpdateStyleColorTest {

    @Before
    fun enableTouchstones() {
        DebugStylePackController.setEnabled(true)
    }

    @After
    fun disableTouchstones() {
        DebugStylePackController.setEnabled(false)
    }

    @Test
    fun `MioApp 与真实 AgentLiveUpdateRenderer 随 DevEink 与 Claude 原风主题动态解析精确 StylePack 强调色`() {
        val app = RuntimeEnvironment.getApplication()
        val claudePreset = requireNotNull(PresetThemes.firstOrNull { it.id == "claude" }) {
            "PresetThemes must contain 'claude' preset"
        }

        val themeSettings = ThemeSettings(
            colorMode = ColorMode.Light,
            themeId = claudePreset.id,
            dynamicColor = false,
        )
        var activeStyleKitId = DevEinkPack.id
        val settingsRepo = Proxy.newProxyInstance(
            SettingsRepository::class.java.classLoader,
            arrayOf(SettingsRepository::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "themeSettingsSnapshot" -> themeSettings
                "effectSettingsSnapshot" -> EffectSettings(styleKitId = activeStyleKitId)
                else -> error("Unexpected SettingsRepository.${method.name}")
            }
        } as SettingsRepository

        val baseInput = AndroidColorSource.resolveBaseColorInput(
            context = app,
            themeSettings = themeSettings,
            isDark = false,
        )
        val expectedEink = StyleResolver.resolve(DevEinkPack, emptyMap(), baseInput, allowGlass = false).colors.colorScheme
        val expectedClaude = StyleResolver.resolve(MioOriginalPack, emptyMap(), baseInput, allowGlass = false).colors.colorScheme

        val einkColors = MioApp.resolveCurrentNotificationAccentColors(app, settingsRepo)
        assertEquals(expectedEink.primary.toArgb(), einkColors.brandArgb)
        assertEquals(expectedEink.error.toArgb(), einkColors.dangerArgb)

        activeStyleKitId = MioOriginalPack.id
        val claudeColors = MioApp.resolveCurrentNotificationAccentColors(app, settingsRepo)
        assertEquals(expectedClaude.primary.toArgb(), claudeColors.brandArgb)
        assertEquals(expectedClaude.error.toArgb(), claudeColors.dangerArgb)

        assertNotEquals(einkColors.brandArgb, claudeColors.brandArgb)
        assertNotEquals(einkColors.dangerArgb, claudeColors.dangerArgb)

        // 绝不可回退至已退役硬编码十六进制色值
        val retiredBlue = 0xFF2563EB.toInt()
        val retiredRed = 0xFFDC2626.toInt()
        assertNotEquals(retiredBlue, einkColors.brandArgb)
        assertNotEquals(retiredRed, einkColors.dangerArgb)
        assertNotEquals(retiredBlue, claudeColors.brandArgb)
        assertNotEquals(retiredRed, claudeColors.dangerArgb)

        // 实例化真实 AgentLiveUpdateRenderer，验证不同阶段按实时 StylePack 返回精确品牌色与危险色
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val renderer = AgentLiveUpdateRenderer(
                app = app,
                scope = scope,
                resolveAccentColors = { MioApp.resolveCurrentNotificationAccentColors(app, settingsRepo) },
            )

            activeStyleKitId = DevEinkPack.id
            assertEquals(einkColors.dangerArgb, renderer.accentColorFor(LiveStage.AWAITING_APPROVAL))
            assertEquals(einkColors.brandArgb, renderer.accentColorFor(LiveStage.WRITING))

            activeStyleKitId = MioOriginalPack.id
            assertEquals(claudeColors.dangerArgb, renderer.accentColorFor(LiveStage.AWAITING_APPROVAL))
            assertEquals(claudeColors.brandArgb, renderer.accentColorFor(LiveStage.WRITING))
            assertNotEquals(einkColors.brandArgb, renderer.accentColorFor(LiveStage.WRITING))
            assertNotEquals(einkColors.dangerArgb, renderer.accentColorFor(LiveStage.AWAITING_APPROVAL))
        } finally {
            scope.cancel()
        }
    }
}
