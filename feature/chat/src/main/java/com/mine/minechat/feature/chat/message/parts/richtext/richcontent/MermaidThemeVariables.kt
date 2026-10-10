package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb

/**
 * mermaid 主题变量映射（ColorScheme → themeVariables，方案 §3.4「MR 参考权 = 数据处理逻辑 + 配色照搬不猜」：
 * 键集与取色槽位逐条对齐 MR `buildMermaidHtml`——flowchart/sequence/gantt/state 四族变量全覆盖）。
 * 主题底 = [dark] ? "dark" : "default"（MR 同口径）；颜色转 CSS hex（#RRGGBBAA，CSS 8 位 = alpha 在尾）。
 * 主题变更经协调器 spec.themeStamp（dark/light）成新代次重渲，本映射只管值不管失效。
 */
internal object MermaidThemeVariables {

    fun themeName(dark: Boolean): String = if (dark) "dark" else "default"

    fun from(colorScheme: ColorScheme, dark: Boolean): Map<String, String> = buildMap {
        val primary = colorScheme.primaryContainer.cssHex()
        val onPrimary = colorScheme.onPrimaryContainer.cssHex()
        val secondary = colorScheme.secondaryContainer.cssHex()
        val onSecondary = colorScheme.onSecondaryContainer.cssHex()
        val tertiary = colorScheme.tertiaryContainer.cssHex()
        val onTertiary = colorScheme.onTertiaryContainer.cssHex()
        val background = colorScheme.background.cssHex()
        val surface = colorScheme.surface.cssHex()
        val onBackground = colorScheme.onBackground.cssHex()
        val error = colorScheme.error.cssHex()
        val onError = colorScheme.onError.cssHex()
        // 主/次/三色（MR primaryColor 族）
        put("primaryColor", primary)
        put("primaryTextColor", onPrimary)
        put("primaryBorderColor", primary)
        put("secondaryColor", secondary)
        put("secondaryTextColor", onSecondary)
        put("secondaryBorderColor", secondary)
        put("tertiaryColor", tertiary)
        put("tertiaryTextColor", onTertiary)
        put("tertiaryBorderColor", tertiary)
        // 底与节点
        put("background", background)
        put("mainBkg", primary)
        put("secondBkg", secondary)
        put("lineColor", onBackground)
        put("textColor", onBackground)
        put("nodeBkg", surface)
        put("nodeBorder", primary)
        put("clusterBkg", surface)
        put("clusterBorder", primary)
        // 序列图
        put("actorBorder", primary)
        put("actorBkg", surface)
        put("actorTextColor", onBackground)
        put("actorLineColor", primary)
        // 甘特图
        put("taskBorderColor", primary)
        put("taskBkgColor", primary)
        put("taskTextLightColor", onPrimary)
        put("taskTextDarkColor", onBackground)
        // 状态图与错误
        put("labelColor", onBackground)
        put("errorBkgColor", error)
        put("errorTextColor", onError)
    }

    private fun Color.cssHex(): String {
        val argb = toArgb()
        val a = (argb ushr 24) and 0xFF
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        return "#${"%02X".format(r)}${"%02X".format(g)}${"%02X".format(b)}${"%02X".format(a)}"
    }
}
