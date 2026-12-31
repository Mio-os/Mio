package com.mine.mio.core.contentui.render

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import com.mine.mio.core.contentui.SharedPreparation
import com.mine.mio.core.designsystem.theme.CodeHighlightColors
import com.mine.mio.core.designsystem.theme.JetBrainsMono
import com.mine.mio.core.highlight.HighlightedCodeLines
import com.mine.mio.core.model.cache.WeightedLruCache
import java.util.concurrent.atomic.AtomicInteger

private val CodeBlockLetterSpacing = 0.sp
private val CodeBlockLineHeightStyle = LineHeightStyle(
    alignment = LineHeightStyle.Alignment.Center,
    trim = LineHeightStyle.Trim.None,
)
private val CodeBlockPlatformStyle = PlatformTextStyle(includeFontPadding = false)

// 流式 8 行分叶与定稿单排版缓存共享唯一权威代码块样式，消除生成结束瞬间继承 bodyLarge 与裸 TextStyle 切换引发的宽高跳变。
internal fun codeBlockTextStyle(
    primaryColor: Color,
    fontSize: TextUnit,
    lineHeight: TextUnit,
    fontFamily: FontFamily = JetBrainsMono,
): TextStyle = TextStyle(
    color = primaryColor,
    fontFamily = fontFamily,
    fontStyle = FontStyle.Normal,
    fontWeight = FontWeight.Normal,
    fontSize = fontSize,
    lineHeight = lineHeight,
    letterSpacing = CodeBlockLetterSpacing,
    lineHeightStyle = CodeBlockLineHeightStyle,
    platformStyle = CodeBlockPlatformStyle,
)

internal data class CodeBlockLayoutKey(
    val language: String,
    val preview: String,
    val colors: CodeHighlightColors,
    val primaryColor: Color,
    val density: Float,
    val fontScale: Float,
    val layoutDirection: LayoutDirection,
    val fontFamilyResolver: FontFamily.Resolver,
    val codeFontFamily: FontFamily = JetBrainsMono,
)

internal class CachedCodeBlockLayout(
    val text: AnnotatedString,
    val layout: TextLayoutResult,
    val weightBytes: Long,
)

/**
 * L0 纯内容寻址代码块排版缓存（只读派生，零节点状态）：
 * 定稿代码块 `softWrap = false` 排版与容器宽无关，复用共享无内部缓存池的 [TextMeasurer] 并通过
 * [SharedPreparation] 实现后台单飞去重预热，使列表回滚与前瞻入屏直接 O(1) 0ms 命中。
 */
internal object CodeBlockLayoutCache {
    private const val MaxEntries = 256
    private const val MaxWeightBytes = 16L * 1024L * 1024L

    private val cache = WeightedLruCache<CodeBlockLayoutKey, CachedCodeBlockLayout>(
        maxEntries = MaxEntries,
        maxWeight = MaxWeightBytes,
        weigh = { _, value -> value.weightBytes },
    )
    private val preparation = SharedPreparation(cache)
    private val measureCount = AtomicInteger(0)

    fun get(key: CodeBlockLayoutKey): CachedCodeBlockLayout? = cache.get(key)

    fun getOrMeasure(
        key: CodeBlockLayoutKey,
        lines: HighlightedCodeLines,
        fontSize: TextUnit,
        lineHeight: TextUnit,
        density: Density,
    ): CachedCodeBlockLayout {
        cache.get(key)?.let { return it }
        val built = measureAndBuild(key, lines, fontSize, lineHeight, density)
        cache.put(key, built)
        return built
    }

    /**
     * Bounded off-thread single-flight prewarm on [com.mine.mio.core.contentui.ContentPreparationDispatcher].
     * Concurrent callers requesting the same [key] share one in-flight build; cancelling one caller does not abort others.
     */
    suspend fun prewarm(
        key: CodeBlockLayoutKey,
        lines: HighlightedCodeLines,
        fontSize: TextUnit,
        lineHeight: TextUnit,
        density: Density,
    ): CachedCodeBlockLayout = preparation.get(key) {
        measureAndBuild(key, lines, fontSize, lineHeight, density)
    }

    private fun measureAndBuild(
        key: CodeBlockLayoutKey,
        lines: HighlightedCodeLines,
        fontSize: TextUnit,
        lineHeight: TextUnit,
        density: Density,
    ): CachedCodeBlockLayout {
        measureCount.incrementAndGet()
        val text = buildLineAnnotatedString(lines, 0, lines.lineCount, key.colors)
        val measurer = ParagraphLayoutCache.getOrCreateMeasurer(
            density = density,
            layoutDirection = key.layoutDirection,
            fontFamilyResolver = key.fontFamilyResolver,
        )
        val layout = measurer.measure(
            text = text,
            style = codeBlockTextStyle(key.primaryColor, fontSize, lineHeight, key.codeFontFamily),
            softWrap = false,
            constraints = Constraints(),
        )
        val weight = 2_048L + text.length * 16L + text.spanStyles.size * 48L
        return CachedCodeBlockLayout(text = text, layout = layout, weightBytes = weight)
    }

    fun clear() = cache.clear()

    fun trimToFraction(fraction: Float) = cache.trimToFraction(fraction)

    internal fun measureCountForTest(): Int = measureCount.get()

    internal fun resetMeasureCountForTest() {
        measureCount.set(0)
    }
}
