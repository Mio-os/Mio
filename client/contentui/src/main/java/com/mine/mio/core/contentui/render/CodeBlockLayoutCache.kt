package com.mine.mio.core.contentui.render

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import com.mine.mio.core.designsystem.theme.CodeHighlightColors
import com.mine.mio.core.highlight.HighlightedCodeLines
import com.mine.mio.core.model.cache.WeightedLruCache

internal data class CodeBlockLayoutKey(
    val language: String,
    val preview: String,
    val colors: CodeHighlightColors,
    val primaryColor: Color,
    val density: Float,
    val fontScale: Float,
    val layoutDirection: LayoutDirection,
    val fontFamilyResolver: FontFamily.Resolver,
)

internal class CachedCodeBlockLayout(
    val text: AnnotatedString,
    val layout: TextLayoutResult,
    val weightBytes: Long,
)

/**
 * L0 纯内容寻址代码块排版缓存（只读派生，零节点状态）：
 * 定稿代码块 `softWrap = false` 排版与容器宽无关，缓存 `AnnotatedString` + `TextLayoutResult` 后，
 * 列表上下回滚与 Lookahead/Approach 双遍测量直接 O(1) 复用，消除每次入屏重建 StaticLayout（2~3ms/块）。
 */
internal object CodeBlockLayoutCache {
    private const val MaxEntries = 256
    private const val MaxWeightBytes = 16L * 1024L * 1024L

    private val cache = WeightedLruCache<CodeBlockLayoutKey, CachedCodeBlockLayout>(
        maxEntries = MaxEntries,
        maxWeight = MaxWeightBytes,
        weigh = { _, value -> value.weightBytes },
    )

    fun get(key: CodeBlockLayoutKey): CachedCodeBlockLayout? = cache.get(key)

    fun getOrMeasure(
        key: CodeBlockLayoutKey,
        lines: HighlightedCodeLines,
        fontSize: TextUnit,
        lineHeight: TextUnit,
        density: Density,
    ): CachedCodeBlockLayout {
        cache.get(key)?.let { return it }
        val text = buildLineAnnotatedString(lines, 0, lines.lineCount, key.colors)
        val measurer = TextMeasurer(
            defaultFontFamilyResolver = key.fontFamilyResolver,
            defaultDensity = density,
            defaultLayoutDirection = key.layoutDirection,
            cacheSize = 0,
        )
        val layout = measurer.measure(
            text = text,
            style = TextStyle(
                color = key.primaryColor,
                fontFamily = FontFamily.Monospace,
                fontSize = fontSize,
                lineHeight = lineHeight,
            ),
            softWrap = false,
            constraints = Constraints(),
        )
        val weight = 2_048L + text.length * 16L + text.spanStyles.size * 48L
        val built = CachedCodeBlockLayout(text = text, layout = layout, weightBytes = weight)
        cache.put(key, built)
        return built
    }

    fun clear() = cache.clear()

    fun trimToFraction(fraction: Float) = cache.trimToFraction(fraction)
}
