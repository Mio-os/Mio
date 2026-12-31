package com.mine.mio.core.contentui.render

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.mine.mio.core.model.cache.WeightedLruCache

internal data class ParagraphLayoutKey(
    val text: AnnotatedString,
    val style: TextStyle,
    val minWidthPx: Int,
    val maxWidthPx: Int,
    val density: Float,
    val fontScale: Float,
    val layoutDirection: LayoutDirection,
    val fontFamilyResolver: FontFamily.Resolver,
)

internal data class TextMeasurerKey(
    val density: Float,
    val fontScale: Float,
    val layoutDirection: LayoutDirection,
    val fontFamilyResolver: FontFamily.Resolver,
)

internal class CachedParagraphLayout(
    val layout: TextLayoutResult,
    val weightBytes: Long,
)

/**
 * L0 纯内容寻址定稿段落排版缓存（只读派生，零节点状态）：
 * 定稿非选字态短段落/标题/列表项按（着色文本 + 样式 + 容器宽 + 字体环境）缓存 `TextLayoutResult`，
 * 消除列表回滚与 Lookahead/Approach 双遍测量时每段重建 `StaticLayout`（38 块长气泡 6~10ms → <0.5ms）。
 */
internal object ParagraphLayoutCache {
    private const val MaxEntries = 2_048
    private const val MaxWeightBytes = 24L * 1024L * 1024L
    internal const val MaxMeasurerEntries = 8

    private val cache = WeightedLruCache<ParagraphLayoutKey, CachedParagraphLayout>(
        maxEntries = MaxEntries,
        maxWeight = MaxWeightBytes,
        weigh = { _, value -> value.weightBytes },
    )

    private val measurerCache = WeightedLruCache<TextMeasurerKey, TextMeasurer>(
        maxEntries = MaxMeasurerEntries,
        maxWeight = MaxMeasurerEntries.toLong(),
        weigh = { _, _ -> 1L },
    )

    internal fun getOrCreateMeasurer(
        density: Density,
        layoutDirection: LayoutDirection,
        fontFamilyResolver: FontFamily.Resolver,
    ): TextMeasurer {
        val key = TextMeasurerKey(
            density = density.density,
            fontScale = density.fontScale,
            layoutDirection = layoutDirection,
            fontFamilyResolver = fontFamilyResolver,
        )
        synchronized(measurerCache) {
            measurerCache.get(key)?.let { return it }
            val created = TextMeasurer(
                defaultFontFamilyResolver = fontFamilyResolver,
                defaultDensity = density,
                defaultLayoutDirection = layoutDirection,
                cacheSize = 0,
            )
            measurerCache.put(key, created)
            return created
        }
    }

    fun getOrMeasure(
        text: AnnotatedString,
        style: TextStyle,
        textAlign: TextAlign?,
        constraints: Constraints,
        density: Density,
        layoutDirection: LayoutDirection,
        fontFamilyResolver: FontFamily.Resolver,
    ): TextLayoutResult {
        val resolvedAlign = textAlign ?: style.textAlign
        val effectiveStyle = style.copy(
            color = Color.Unspecified,
            textAlign = resolvedAlign,
        )
        val minW = if (resolvedAlign == TextAlign.Start || resolvedAlign == TextAlign.Left || resolvedAlign == TextAlign.Unspecified) {
            0
        } else {
            constraints.minWidth
        }
        val maxW = constraints.maxWidth
        val key = ParagraphLayoutKey(
            text = text,
            style = effectiveStyle,
            minWidthPx = minW,
            maxWidthPx = maxW,
            density = density.density,
            fontScale = density.fontScale,
            layoutDirection = layoutDirection,
            fontFamilyResolver = fontFamilyResolver,
        )
        cache.get(key)?.let { return it.layout }
        val measurer = getOrCreateMeasurer(
            density = density,
            layoutDirection = layoutDirection,
            fontFamilyResolver = fontFamilyResolver,
        )
        val layout = measurer.measure(
            text = text,
            style = effectiveStyle,
            constraints = Constraints(minWidth = minW, maxWidth = maxW),
            density = density,
        )
        val weight = 1_024L + text.length * 12L + text.spanStyles.size * 48L
        cache.put(key, CachedParagraphLayout(layout = layout, weightBytes = weight))
        return layout
    }

    fun clear() {
        cache.clear()
        synchronized(measurerCache) { measurerCache.clear() }
    }

    fun trimToFraction(fraction: Float) {
        cache.trimToFraction(fraction)
        if (fraction <= 0f) {
            synchronized(measurerCache) { measurerCache.clear() }
        }
    }

    internal fun measurerCacheSizeForTest(): Int = synchronized(measurerCache) {
        measurerCache.stats().entries
    }

    internal fun cacheStatsForTest() = cache.stats()
}
