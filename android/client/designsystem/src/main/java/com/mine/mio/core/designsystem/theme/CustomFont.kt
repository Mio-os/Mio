package com.mine.mio.core.designsystem.theme

import android.graphics.Typeface
import android.icu.text.BreakIterator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import com.mine.mio.core.model.cache.SynchronizedLruCache
import com.mine.mio.core.model.cache.WeightedLruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

private class ImportedFont(val style: SpanStyle, val coverage: FontGlyphCoverage) {
    fun covers(text: String, start: Int, end: Int): Boolean {
        var i = start
        while (i < end) {
            val cp = text.codePointAt(i)
            // 连接符和变体选择符属于前面的字，不能单独切出字体段。
            if (cp != 0x200C && cp != 0x200D && cp !in 0xFE00..0xFE0F && cp !in 0xE0100..0xE01EF &&
                !coverage.supports(cp)
            ) return false
            i += Character.charCount(cp)
        }
        return true
    }
}

class CustomTextFonts private constructor(
    private val latin: ImportedFont?,
    private val cjk: ImportedFont?,
    private val presetStyle: SpanStyle? = null,
) {
    @Composable
    fun rememberText(text: String): AnnotatedString = remember(this, text) { applyTo(AnnotatedString(text)) }

    fun applyTo(text: AnnotatedString, cacheable: Boolean = true): AnnotatedString {
        if (this === System || text.isEmpty()) return text
        val key = FontTextKey(this, text)
        fontRuns.get(key)?.let { return it }
        val styled = AnnotatedString.Builder(text.length)
        if (presetStyle != null) {
            styled.addStyle(presetStyle, 0, text.length)
        } else {
            // 按用户看到的完整字符择槽。相邻同字体合成一段，保留字距与连字。
            val chars = BreakIterator.getCharacterInstance(Locale.ROOT)
            chars.setText(text.text)
            var start = chars.first()
            var runStart = start
            var runStyle: SpanStyle? = null
            var end = chars.next()
            while (end != BreakIterator.DONE) {
                val cjkFirst = prefersCjk(text.text.codePointAt(start))
                val first = if (cjkFirst) cjk else latin
                val second = if (cjkFirst) latin else cjk
                val style = when {
                    first?.covers(text.text, start, end) == true -> first.style
                    second?.covers(text.text, start, end) == true -> second.style
                    else -> null
                }
                if (style !== runStyle) {
                    runStyle?.let { styled.addStyle(it, runStart, start) }
                    runStart = start
                    runStyle = style
                }
                start = end
                end = chars.next()
            }
            runStyle?.let { styled.addStyle(it, runStart, start) }
        }
        // 原文的样式和批注后加入：行内代码等显式字体优先，链接、公式与选择偏移保持原位。
        styled.append(text)
        return styled.toAnnotatedString().also { if (cacheable) fontRuns.put(key, it) }
    }

    companion object {
        val System = CustomTextFonts(null, null)

        fun preset(family: FontFamily): CustomTextFonts =
            if (family == FontFamily.Default) System else CustomTextFonts(null, null, SpanStyle(fontFamily = family))

        internal fun load(latinPath: String, cjkPath: String): CustomTextFonts {
            val latin = loadFont(latinPath)
            val cjk = if (cjkPath == latinPath) latin else loadFont(cjkPath)
            return if (latin == null && cjk == null) System else CustomTextFonts(latin, cjk)
        }
    }
}

private data class FontTextKey(val fonts: CustomTextFonts, val text: AnnotatedString)
private val fontRuns = WeightedLruCache<FontTextKey, AnnotatedString>(1024, 8L * 1024 * 1024) { key, value ->
    2L * (key.text.length + value.length) + (key.text.spanStyles.size + value.spanStyles.size) * 48L
}

private fun prefersCjk(cp: Int): Boolean = when (Character.UnicodeScript.of(cp)) {
    Character.UnicodeScript.HAN, Character.UnicodeScript.BOPOMOFO, Character.UnicodeScript.HIRAGANA,
    Character.UnicodeScript.KATAKANA, Character.UnicodeScript.HANGUL -> true
    else -> cp in 0x3000..0x303F || cp in 0xFF01..0xFF60 && !Character.isLetterOrDigit(cp)
}

private fun loadFont(path: String): ImportedFont? {
    if (path.isEmpty()) return null
    val file = File(path)
    if (!file.isFile) return null
    val typeface = Typeface.Builder(file).build() ?: return null
    val coverage = FontGlyphCoverage.load(file, typeface) ?: return null
    // 单文件 FontFamily 让 Compose 按正文样式合成粗体和斜体。
    return ImportedFont(SpanStyle(fontFamily = FontFamily(Font(file))), coverage)
}

// 导入的文件路径是不可变的。预览与聊天共用最近解析的组，返回聊天时可直接使用。
private val loadedGroups = SynchronizedLruCache<Pair<String, String>, CustomTextFonts>(4)

fun resolveCustomFonts(latinPath: String, cjkPath: String): CustomTextFonts {
    val paths = latinPath to cjkPath
    return loadedGroups.get(paths) ?: CustomTextFonts.load(latinPath, cjkPath).also {
        if (it !== CustomTextFonts.System) loadedGroups.put(paths, it)
    }
}

@Composable
fun rememberCustomFonts(latinPath: String, cjkPath: String): CustomTextFonts {
    if (latinPath.isEmpty() && cjkPath.isEmpty()) return CustomTextFonts.System
    return key(latinPath, cjkPath) {
        loadedGroups.get(latinPath to cjkPath) ?: produceState(CustomTextFonts.System) {
            value = withContext(Dispatchers.IO) { resolveCustomFonts(latinPath, cjkPath) }
        }.value
    }
}
