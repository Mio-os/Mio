package com.mine.mio.core.designsystem.theme

import android.graphics.Typeface
import android.icu.text.BreakIterator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.TextUnitType
import com.mine.mio.core.model.FontSettings
import com.mine.mio.core.model.cache.SynchronizedLruCache
import com.mine.mio.core.model.cache.WeightedLruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

private const val MinFontWeightValue = 100
private const val MaxFontWeightValue = 900
private const val DefaultBodyLineHeightRatio = 1.5f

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
    val fontFamily: FontFamily? = null,
    val fontSizeSp: Int? = null,
    val fontWeightValue: Int? = null,
) {
    val fontSize: TextUnit
        get() = fontSizeSp?.let { TextUnit(it.toFloat(), TextUnitType.Sp) } ?: TextUnit.Unspecified

    val fontWeight: FontWeight?
        get() = fontWeightValue?.let(::FontWeight)

    val fontScaleFactor: Float
        get() = (fontSizeSp ?: FontSettings.DEFAULT_FONT_SIZE).toFloat() / FontSettings.DEFAULT_FONT_SIZE.toFloat()

    /** 将 1 包 1 字体与用户个人阅读字号/字重真实投影到正文 [TextStyle]：
     * - `base.fontSize` 为正 `sp` 时按 `fontScaleFactor`（`sizeSp / 16f`）等比缩放，保住 `bodySmall(12sp)` 等小号正文层级；
     * - `base.fontSize` 未指定时回落为 `sizeSp.sp`；行高同步按比例缩放。
     */
    fun applyToStyle(base: TextStyle): TextStyle {
        if (this === System) return base
        val resolvedFamily = fontFamily ?: base.fontFamily
        val sizeSp = fontSizeSp
        val scale = fontScaleFactor
        val resolvedSize = if (sizeSp != null) {
            if (base.fontSize.isSp && base.fontSize.value > 0f) {
                TextUnit(base.fontSize.value * scale, TextUnitType.Sp)
            } else {
                TextUnit(sizeSp.toFloat(), TextUnitType.Sp)
            }
        } else {
            base.fontSize
        }
        val resolvedWeight = fontWeightValue?.let(::FontWeight) ?: base.fontWeight
        val resolvedLineHeight = if (sizeSp != null) {
            when {
                base.lineHeight.isSp && base.lineHeight.value > 0f ->
                    TextUnit(base.lineHeight.value * scale, TextUnitType.Sp)
                resolvedSize.isSp && resolvedSize.value > 0f ->
                    TextUnit(resolvedSize.value * DefaultBodyLineHeightRatio, TextUnitType.Sp)
                else -> TextUnit(sizeSp.toFloat() * DefaultBodyLineHeightRatio, TextUnitType.Sp)
            }
        } else {
            base.lineHeight
        }
        return base.copy(
            fontFamily = resolvedFamily,
            fontSize = resolvedSize,
            fontWeight = resolvedWeight,
            lineHeight = resolvedLineHeight,
        )
    }

    /** 标题层级按用户字号等比缩放（保留标题自身加粗层级，防止被压成正文字号）。 */
    fun applyToHeadingStyle(base: TextStyle): TextStyle {
        if (this === System) return base
        val resolvedFamily = fontFamily ?: base.fontFamily
        val scale = fontScaleFactor
        val resolvedSize = if (fontSizeSp != null && base.fontSize.isSp) {
            TextUnit(base.fontSize.value * scale, TextUnitType.Sp)
        } else {
            base.fontSize
        }
        val resolvedLineHeight = if (fontSizeSp != null && base.lineHeight.isSp) {
            TextUnit(base.lineHeight.value * scale, TextUnitType.Sp)
        } else {
            base.lineHeight
        }
        return base.copy(
            fontFamily = resolvedFamily,
            fontSize = resolvedSize,
            lineHeight = resolvedLineHeight,
        )
    }

    @Composable
    fun rememberText(text: String): AnnotatedString = remember(this, text) { applyTo(AnnotatedString(text)) }

    fun applyTo(text: AnnotatedString, cacheable: Boolean = true): AnnotatedString {
        if (this === System || text.isEmpty()) return text
        if (presetStyle == null && latin == null && cjk == null) return text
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

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CustomTextFonts) return false
        if (latin != null || cjk != null || other.latin != null || other.cjk != null) return false
        return presetStyle == other.presetStyle &&
            fontFamily == other.fontFamily &&
            fontSizeSp == other.fontSizeSp &&
            fontWeightValue == other.fontWeightValue
    }

    override fun hashCode(): Int {
        if (latin != null || cjk != null) return java.lang.System.identityHashCode(this)
        var result = presetStyle?.hashCode() ?: 0
        result = 31 * result + (fontFamily?.hashCode() ?: 0)
        result = 31 * result + (fontSizeSp ?: 0)
        result = 31 * result + (fontWeightValue ?: 0)
        return result
    }

    companion object {
        val System = CustomTextFonts(null, null)

        fun preset(family: FontFamily): CustomTextFonts =
            if (family == FontFamily.Default) {
                System
            } else {
                CustomTextFonts(
                    latin = null,
                    cjk = null,
                    presetStyle = SpanStyle(fontFamily = family),
                    fontFamily = family,
                )
            }

        /**
         * 1 包 1 字体正文排版配置：绑定当前 StylePack 主字体 + 个人阅读字号（10..32）与字重（100..900）。
         */
        fun forStylePack(
            fontFamily: FontFamily,
            fontSizeSp: Int = FontSettings.DEFAULT_FONT_SIZE,
            fontWeight: Int = FontSettings.DEFAULT_FONT_WEIGHT,
        ): CustomTextFonts {
            val clampedSize = fontSizeSp.coerceIn(FontSettings.MIN_FONT_SIZE, FontSettings.MAX_FONT_SIZE)
            val clampedWeight = fontWeight.coerceIn(MinFontWeightValue, MaxFontWeightValue)
            return CustomTextFonts(
                latin = null,
                cjk = null,
                presetStyle = if (fontFamily == FontFamily.Default) null else SpanStyle(fontFamily = fontFamily),
                fontFamily = fontFamily,
                fontSizeSp = clampedSize,
                fontWeightValue = clampedWeight,
            )
        }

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
    return ImportedFont(SpanStyle(fontFamily = FontFamily(Font(file))), coverage)
}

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

/** 全应用唯一正文排版 Local（由 `ProvideMioStyleHost` 与 `ChatScreenMounts` 同源注入）。 */
val LocalBodyFonts = compositionLocalOf { CustomTextFonts.System }

@Composable
fun rememberStylePackBodyFonts(
    fontFamily: FontFamily,
    fontSettings: FontSettings,
): CustomTextFonts = remember(fontFamily, fontSettings.fontSize, fontSettings.fontWeight) {
    CustomTextFonts.forStylePack(
        fontFamily = fontFamily,
        fontSizeSp = fontSettings.fontSize,
        fontWeight = fontSettings.fontWeight,
    )
}
