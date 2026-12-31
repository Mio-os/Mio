package com.mine.mio.feature.chat.message.parts.richtext.richcontent

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// MermaidThemeVariables 映射单测：键集 33 键钉死、取色槽位、CSS hex 形态（#RRGGBBAA）、主题名两态。
class MermaidThemeVariablesTest {
    private val light by lazy { MermaidThemeVariables.from(lightColorScheme(), dark = false) }
    private val dark by lazy { MermaidThemeVariables.from(darkColorScheme(), dark = true) }

    @Test
    fun `键集钉死（33 键）`() {
        val expected = setOf(
            "primaryColor", "primaryTextColor", "primaryBorderColor",
            "secondaryColor", "secondaryTextColor", "secondaryBorderColor",
            "tertiaryColor", "tertiaryTextColor", "tertiaryBorderColor",
            "background", "mainBkg", "secondBkg", "lineColor", "textColor",
            "nodeBkg", "nodeBorder", "clusterBkg", "clusterBorder",
            "actorBorder", "actorBkg", "actorTextColor", "actorLineColor",
            "taskBorderColor", "taskBkgColor", "taskTextLightColor", "taskTextDarkColor",
            "labelColor", "errorBkgColor", "errorTextColor",
        )
        assertEquals(expected, light.keys, "缺/多键即键集脱钩")
        assertEquals(expected, dark.keys)
    }

    @Test
    fun `槽位取色（primary 族与 node 族）`() {
        val scheme = lightColorScheme()
        assertEquals(cssHex(scheme.primaryContainer), light["primaryColor"])
        assertEquals(cssHex(scheme.onPrimaryContainer), light["primaryTextColor"])
        assertEquals(cssHex(scheme.surface), light["nodeBkg"])
        assertEquals(cssHex(scheme.primaryContainer), light["nodeBorder"])
        assertEquals(cssHex(scheme.onBackground), light["lineColor"])
        assertEquals(cssHex(scheme.error), light["errorBkgColor"])
    }

    @Test
    fun `CSS hex 形态 alpha 在尾`() {
        val color = Color(red = 0x1B / 255f, green = 0x6E / 255f, blue = 0xF3 / 255f, alpha = 0.6f) // 默认 SRGB
        assertEquals(cssHex(color), MermaidThemeVariables.from(lightColorScheme().copy(primaryContainer = color), dark = false)["primaryColor"])
        val text = cssHex(color)
        assertTrue(text.startsWith("#"), text)
        assertEquals(9, text.length, "应为 #RRGGBBAA")
        assertEquals("#1B6EF399", text)
    }

    @Test
    fun `主题名两态`() {
        assertEquals("dark", MermaidThemeVariables.themeName(dark = true))
        assertEquals("default", MermaidThemeVariables.themeName(dark = false))
    }

    @Test
    fun `wrapMermaidDocument 对恶意 fontFamily 执行 Fail-Closed 拦截并保留合法字体栈`() {
        val baseVars = MermaidThemeVariables.from(lightColorScheme(), dark = false)
        val safeDoc = wrapMermaidDocument(
            source = "graph TD; A-->B;",
            themeName = "default",
            themeVariables = baseVars + ("fontFamily" to "Inter, 'Noto Sans', sans-serif"),
        )
        assertTrue(safeDoc.contains("body,#root{font-family:Inter, 'Noto Sans', sans-serif;}"))

        val payloads = listOf(
            "</style><script>alert(1)</script>",
            "foo; background: red",
            "Inter\nbody{color:red}",
            "Inter\u2028foo",
        )
        for (payload in payloads) {
            val doc = wrapMermaidDocument(
                source = "graph TD; A-->B;",
                themeName = "default",
                themeVariables = baseVars + ("fontFamily" to payload),
            )
            assertFalse(doc.contains("body,#root{font-family:"), "Malicious fontFamily must be omitted: $payload")
            assertFalse(doc.contains("<script>alert(1)</script>"), "Unescaped script tag must never appear: $payload")
        }
    }

    @Test
    fun `wrapMermaidDocument 拒绝非有限或非正 borderWidthDp 并正常输出合法正值`() {
        val baseVars = MermaidThemeVariables.from(lightColorScheme(), dark = false)
        val invalidWidths = listOf(Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NaN, 0f, -1f)
        for (invalid in invalidWidths) {
            val doc = wrapMermaidDocument(
                source = "graph TD; A-->B;",
                themeName = "default",
                themeVariables = baseVars,
                borderWidthDp = invalid,
            )
            assertFalse(doc.contains("stroke-width:"), "Invalid borderWidthDp=$invalid must not emit stroke-width")
            assertFalse(doc.contains("Infinity") || doc.contains("NaN"))
        }
        val validDoc = wrapMermaidDocument(
            source = "graph TD; A-->B;",
            themeName = "default",
            themeVariables = baseVars,
            borderWidthDp = 2f,
        )
        assertTrue(validDoc.contains("stroke-width:2px!important;"))
    }

    // 与被测 cssHex 同算法：镜像校验独立复算，不引被测私有。
    private fun cssHex(color: Color): String {
        val argb = color.toArgb()
        return "#" + "%02X".format((argb ushr 16) and 0xFF) + "%02X".format((argb ushr 8) and 0xFF) +
            "%02X".format(argb and 0xFF) + "%02X".format((argb ushr 24) and 0xFF)
    }
}
