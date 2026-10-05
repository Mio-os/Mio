package com.mine.minechat.core.designsystem.theme

import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import java.io.File

/**
 * 自定义字体组（.ttf/.otf 绝对路径）解析成 FontFamily。
 * 合成规则：英文槽优先、中文槽回退——按 Font(File) 逐个校验，有效才入栈；两槽都无效/为空 → 系统默认。
 * 中文槽字体通常内含基础拉丁字形，英文槽排前才能让拉丁字形命中英文槽、中文字形命中中文槽；
 * 若某个字形两槽都没覆盖，仍由渲染层系统默认兜底，无需任何 Font 承担中英双全。
 */
fun resolveCustomFontFamily(latinPath: String, cjkPath: String): FontFamily {
    val fonts = buildList {
        addFont(latinPath)
        addFont(cjkPath)
    }
    return if (fonts.isEmpty()) FontFamily.Default else FontFamily(fonts)
}

private fun MutableList<Font>.addFont(path: String) {
    path.takeIf { it.isNotBlank() }?.let { fontFromFile(it) }?.let(::add)
}

private fun fontFromFile(path: String): Font? {
    val file = File(path)
    if (!file.isFile) return null
    return runCatching { Font(file) }.getOrNull()
}