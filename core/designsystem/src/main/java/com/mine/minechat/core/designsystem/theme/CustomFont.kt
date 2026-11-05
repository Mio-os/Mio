package com.mine.minechat.core.designsystem.theme

import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import java.io.File

// 自定义字体组（.ttf/.otf 绝对路径）解析成 FontFamily：英文槽优先、中文槽回退，
// 有效才入栈；两槽都无效/为空 → 系统默认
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