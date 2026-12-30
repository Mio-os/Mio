package com.mine.mio.feature.chat.message.parts

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * T-A2：NativeSearchSources 搜索建议 WebView HTML 包装器严格注入 SandboxThemeCss、color-scheme 与锐角覆盖。
 */
class NativeSearchSuggestionsThemeTest {

    @Test
    fun `亮暗与锐角模式下注入对应 SandboxThemeCss 变量与 color-scheme 元标签`() {
        val rawHtml = "<div class=\"chip\"><a href=\"https://www.google.com/search?q=mio\">Mio</a></div>"
        val darkScheme = darkColorScheme(
            background = Color(0xFF101218),
            onBackground = Color(0xFFEAECEF),
            primary = Color(0xFF7FA6FF),
        )
        val lightScheme = lightColorScheme(
            background = Color(0xFFFDFCFB),
            onBackground = Color(0xFF1C1B1F),
            primary = Color(0xFF8C4A27),
        )

        val darkDoc = buildSearchSuggestionsDocument(
            html = rawHtml,
            colorScheme = darkScheme,
            darkTheme = true,
            sharpGeometry = false,
            fontFamilyCss = "ui-monospace, monospace",
            borderWidthDp = 2f,
        )
        assertTrue(darkDoc.contains("""<meta name="color-scheme" content="dark">"""))
        assertTrue(darkDoc.contains("color-scheme:dark"))
        assertTrue(darkDoc.contains("--color-background-primary:#101218"))
        assertTrue(darkDoc.contains("--color-text-primary:#EAECEF"))
        assertTrue(darkDoc.contains("--color-ring-primary:#7FA6FF"))
        assertTrue(darkDoc.contains("--font-sans:ui-monospace, monospace"))
        assertTrue(darkDoc.contains("--border-width-regular:2px"))
        assertTrue(darkDoc.contains(rawHtml))

        val sharpLightDoc = buildSearchSuggestionsDocument(
            html = rawHtml,
            colorScheme = lightScheme,
            darkTheme = false,
            sharpGeometry = true,
        )
        assertTrue(sharpLightDoc.contains("""<meta name="color-scheme" content="light">"""))
        assertTrue(sharpLightDoc.contains("color-scheme:light"))
        assertTrue(sharpLightDoc.contains("--color-background-primary:#FDFCFB"))
        assertTrue(sharpLightDoc.contains("--border-radius-md:0px"))
        assertTrue(sharpLightDoc.contains("--border-radius-full:0px"))
        assertTrue(sharpLightDoc.contains("border-radius:0px!important"))
        assertFalse(sharpLightDoc.contains("9999px"))
    }
}
