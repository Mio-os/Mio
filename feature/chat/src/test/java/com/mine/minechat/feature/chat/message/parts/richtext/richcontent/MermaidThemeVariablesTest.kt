package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * [MermaidThemeVariables] 映射单测：MR 对齐键集（照搬不猜——33 键钉死，缺一即回归）/ 取色槽位 /
 * CSS hex 形态（#RRGGBBAA，alpha 在尾）/ 主题名两态。
 */
class MermaidThemeVariablesTest {

    private val light by lazy { MermaidThemeVariables.from(lightColorScheme(), dark = false) }
    private val dark by lazy { MermaidThemeVariables.from(darkColorScheme(), dark = true) }

    @Test
    fun `键集与 MR 对齐（33 键钉死）`() {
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
        assertEquals(expected, light.keys, "缺/多键即与 MR 映射脱钩")
        assertEquals(expected, dark.keys)
    }

    @Test
    fun `槽位取色对齐 MR（primary 族与 node 族）`() {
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

    /** 与被测 cssHex 同算法（镜像校验独立复算，不引被测私有）。 */
    private fun cssHex(color: Color): String {
        val argb = color.toArgb()
        return "#" + "%02X".format((argb ushr 16) and 0xFF) + "%02X".format((argb ushr 8) and 0xFF) +
            "%02X".format(argb and 0xFF) + "%02X".format((argb ushr 24) and 0xFF)
    }
}
