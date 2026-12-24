package com.mine.mio.core.contentui.render

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import com.mine.mio.core.contentui.SharedPreparation
import com.mine.mio.core.designsystem.theme.CodeHighlightColors
import com.mine.mio.core.highlight.HighlightedCodeLines
import com.mine.mio.core.model.cache.WeightedLruCache
import java.util.concurrent.atomic.AtomicInteger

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

internal const val CodeLayoutChunkLines = 8

internal class CodeLayoutChunk(
    val topY: Float,
    val bottomY: Float,
    val layout: TextLayoutResult,
)

internal class CachedCodeBlockLayout(
    val text: AnnotatedString,
    val chunks: List<CodeLayoutChunk>,
    val widthPx: Int,
    val heightPx: Int,
    val weightBytes: Long,
) {
    val layout: TextLayoutResult
        get() = chunks.first().layout
}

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
        val style = TextStyle(
            color = key.primaryColor,
            fontFamily = FontFamily.Monospace,
            fontSize = fontSize,
            lineHeight = lineHeight,
        )
        val chunks = if (lines.lineCount <= CodeLayoutChunkLines) {
            val singleLayout = measurer.measure(
                text = text,
                style = style,
                softWrap = false,
                constraints = Constraints(),
            )
            listOf(CodeLayoutChunk(topY = 0f, bottomY = singleLayout.size.height.toFloat(), layout = singleLayout))
        } else {
            val builtChunks = ArrayList<CodeLayoutChunk>((lines.lineCount + CodeLayoutChunkLines - 1) / CodeLayoutChunkLines)
            var startLine = 0
            var accY = 0f
            while (startLine < lines.lineCount) {
                val endLine = (startLine + CodeLayoutChunkLines).coerceAtMost(lines.lineCount)
                val chunkText = buildLineAnnotatedString(lines, startLine, endLine, key.colors)
                val chunkLayout = measurer.measure(
                    text = chunkText,
                    style = style,
                    softWrap = false,
                    constraints = Constraints(),
                )
                val h = chunkLayout.size.height.toFloat()
                builtChunks.add(CodeLayoutChunk(topY = accY, bottomY = accY + h, layout = chunkLayout))
                accY += h
                startLine = endLine
            }
            builtChunks
        }
        val totalWidth = chunks.maxOf { it.layout.size.width }
        val totalHeight = chunks.last().bottomY.toInt()
        val weight = 2_048L + text.length * 16L + text.spanStyles.size * 48L + chunks.size * 512L
        return CachedCodeBlockLayout(
            text = text,
            chunks = chunks,
            widthPx = totalWidth,
            heightPx = totalHeight,
            weightBytes = weight,
        )
    }

    fun clear() = cache.clear()

    fun trimToFraction(fraction: Float) = cache.trimToFraction(fraction)

    internal fun measureCountForTest(): Int = measureCount.get()

    internal fun resetMeasureCountForTest() {
        measureCount.set(0)
    }
}
