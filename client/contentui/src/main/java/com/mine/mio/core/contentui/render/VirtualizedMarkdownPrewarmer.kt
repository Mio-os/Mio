package com.mine.mio.core.contentui.render

import android.util.Log
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.mine.mio.core.contentui.ContentPreparationDispatcher
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.InlineNode
import com.mine.mio.core.designsystem.theme.CodeHighlightColors
import com.mine.mio.core.designsystem.theme.CustomTextFonts
import com.mine.mio.core.designsystem.theme.codeHighlightColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.renderengine.latex.LatexInlineMeasurer
import com.mine.mio.core.renderengine.latex.LocalLatexMeasurer
import com.mine.mio.core.renderengine.latex.rememberLatexInlineMeasurer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.coroutineContext

internal const val PrewarmLookaheadMultiplier = 1.75f
internal const val PrewarmNeutralMultiplier = 1.5f
internal const val MaxPrewarmBatchSegments = 24
private const val MaxCompletedPrewarmKeys = 512
private const val PrewarmLogTag = "MioPrewarm"

/**
 * Computes ordered lookahead segment indices `1.5–1.75×` viewport ahead in [scrollDirection],
 * excluding indices already mounted in [activeRange].
 */
internal fun computePrewarmIndices(
    index: FenwickHeightIndex,
    activeRange: IntRange,
    localTop: Float,
    localBottom: Float,
    viewportHeightPx: Float,
    scrollDirection: Int,
    maxCount: Int = MaxPrewarmBatchSegments,
): IntArray {
    val total = index.size
    if (total <= 0 || maxCount <= 0) return IntArray(0)
    val vpH = if (viewportHeightPx.isFinite() && viewportHeightPx > 0f) viewportHeightPx else DefaultFallbackViewportPx
    val out = ArrayList<Int>(minOf(maxCount, total))

    fun collectDownward(multiplier: Float) {
        val band = index.intersectingRange(localBottom, localBottom + vpH * multiplier)
        if (band.isEmpty()) return
        val start = if (activeRange.isEmpty()) band.first else maxOf(band.first, activeRange.last + 1)
        for (i in start..band.last) {
            if (out.size >= maxCount) return
            out.add(i)
        }
    }

    fun collectUpward(multiplier: Float) {
        val band = index.intersectingRange((localTop - vpH * multiplier).coerceAtLeast(0f), localTop)
        if (band.isEmpty()) return
        val end = if (activeRange.isEmpty()) band.last else minOf(band.last, activeRange.first - 1)
        for (i in end downTo band.first) {
            if (out.size >= maxCount) return
            out.add(i)
        }
    }

    when {
        scrollDirection > 0 -> collectDownward(PrewarmLookaheadMultiplier)
        scrollDirection < 0 -> collectUpward(PrewarmLookaheadMultiplier)
        else -> {
            collectDownward(PrewarmNeutralMultiplier)
            collectUpward(PrewarmNeutralMultiplier)
        }
    }
    return out.toIntArray()
}

/** Immutable snapshot of Main-thread CompositionLocals safe to read on [ContentPreparationDispatcher]. */
internal data class PrewarmEnvironment(
    val htmlEnabled: Boolean,
    val paragraphEnv: ParagraphEnvironment,
    val codeColors: CodeHighlightColors,
    val codePrimaryColor: Color,
    val colorScheme: ColorScheme,
    val typography: Typography,
    val baseStyle: TextStyle,
    val resolvedTextColor: Color,
    val contentColors: MarkdownContentColors,
    val bodyFonts: CustomTextFonts,
    val latexMeasurer: LatexInlineMeasurer,
    val density: Density,
    val layoutDirection: LayoutDirection,
    val fontFamilyResolver: FontFamily.Resolver,
    val cellPadHPx: Int,
    val cellPadVPx: Int,
    val minCellWidthPx: Int,
) {
    fun toTableEnvironment(widthPx: Int): TableEnvironment = TableEnvironment(
        paragraph = paragraphEnv,
        viewportWidth = widthPx,
        horizontalPadding = cellPadHPx,
        verticalPadding = cellPadVPx,
        minCellWidth = minCellWidthPx,
        density = density.density,
        fontScale = density.fontScale,
        fontResolver = fontFamilyResolver,
        direction = layoutDirection,
    )
}

@Composable
internal fun rememberPrewarmEnvironment(htmlEnabled: Boolean): PrewarmEnvironment {
    val colorScheme = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val baseStyle = LocalTextStyle.current
    val contentColor = LocalContentColor.current
    val resolvedColor = baseStyle.color.takeOrElse { contentColor }
    val contentColors = rememberMarkdownContentColors()
    val bodyFonts = LocalBodyFonts.current
    val latexMeasurer = LocalLatexMeasurer.current ?: rememberLatexInlineMeasurer()
    val codeColors = MaterialTheme.codeHighlightColors
    val codePrimaryColor = MaterialTheme.textColors.primary
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val fontResolver = LocalFontFamilyResolver.current
    val paragraphEnv = ParagraphEnvironment(colorScheme, baseStyle, contentColor, latexMeasurer, bodyFonts, htmlEnabled, contentColors)
    val cellPadHPx = with(density) { CellPaddingHorizontal.roundToPx() }
    val cellPadVPx = with(density) { CellPaddingVertical.roundToPx() }
    val minCellWidthPx = with(density) { MinCellWidth.roundToPx() }

    return remember(
        htmlEnabled, colorScheme, typography, baseStyle, contentColor, contentColors, bodyFonts,
        latexMeasurer, codeColors, codePrimaryColor, density, layoutDirection, fontResolver,
    ) {
        PrewarmEnvironment(
            htmlEnabled = htmlEnabled,
            paragraphEnv = paragraphEnv,
            codeColors = codeColors,
            codePrimaryColor = codePrimaryColor,
            colorScheme = colorScheme,
            typography = typography,
            baseStyle = baseStyle,
            resolvedTextColor = resolvedColor,
            contentColors = contentColors,
            bodyFonts = bodyFonts,
            latexMeasurer = latexMeasurer,
            density = density,
            layoutDirection = layoutDirection,
            fontFamilyResolver = fontResolver,
            cellPadHPx = cellPadHPx,
            cellPadVPx = cellPadVPx,
            minCellWidthPx = minCellWidthPx,
        )
    }
}

/**
 * Directional lookahead background pre-warmer running strictly on [ContentPreparationDispatcher].
 * Cancels out-of-band jobs immediately on fling direction reversal so stale work never wastes CPU cores.
 */
internal class MarkdownPrewarmScheduler(
    private val scope: CoroutineScope,
) {
    private val lock = Any()
    private val activeJobs = HashMap<String, Job>()
    private val completedKeys = LinkedHashSet<String>()
    private var lastEnv: PrewarmEnvironment? = null
    private var lastWidthPx: Int = -1
    private val cancelledCount = AtomicInteger(0)
    private val launchedCount = AtomicInteger(0)

    fun schedule(
        segments: List<MarkdownRenderSegment>,
        targetIndices: IntArray,
        widthPx: Int,
        env: PrewarmEnvironment,
    ) {
        if (widthPx <= 0 || segments.isEmpty()) return

        var staleEnvJobs: List<Job> = emptyList()
        synchronized(lock) {
            if (lastWidthPx != widthPx || lastEnv != env) {
                if (activeJobs.isNotEmpty()) {
                    staleEnvJobs = activeJobs.values.toList()
                    activeJobs.clear()
                }
                completedKeys.clear()
                lastEnv = env
                lastWidthPx = widthPx
            }
        }
        for (job in staleEnvJobs) {
            if (job.isActive) cancelledCount.incrementAndGet()
            job.cancel()
        }

        val desiredKeys = HashSet<String>(targetIndices.size * 2 + 1)
        val pendingTargets = ArrayList<Pair<String, MarkdownRenderSegment>>(targetIndices.size)
        for (idx in targetIndices) {
            if (idx !in segments.indices) continue
            val seg = segments[idx]
            val jobKey = "${seg.stableSegmentKey()}:${seg.segmentSignature()}@$widthPx"
            if (desiredKeys.add(jobKey)) {
                pendingTargets.add(jobKey to seg)
            }
        }

        val jobsToCancel = ArrayList<Job>()
        synchronized(lock) {
            val it = activeJobs.entries.iterator()
            while (it.hasNext()) {
                val (key, job) = it.next()
                if (key !in desiredKeys) {
                    if (job.isActive) jobsToCancel.add(job)
                    it.remove()
                }
            }
        }
        for (job in jobsToCancel) {
            cancelledCount.incrementAndGet()
            job.cancel()
        }

        for ((jobKey, seg) in pendingTargets) {
            synchronized(lock) {
                if (jobKey in completedKeys || activeJobs[jobKey]?.isActive == true) return@synchronized
                launchedCount.incrementAndGet()
                val job = scope.launch(ContentPreparationDispatcher) {
                    try {
                        prewarmSegment(seg, widthPx, env)
                        synchronized(lock) {
                            if (lastWidthPx == widthPx && lastEnv == env) {
                                if (completedKeys.size >= MaxCompletedPrewarmKeys) {
                                    val first = completedKeys.iterator()
                                    if (first.hasNext()) {
                                        first.next()
                                        first.remove()
                                    }
                                }
                                completedKeys.add(jobKey)
                            }
                        }
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        runCatching { Log.w(PrewarmLogTag, "prewarmSegment failed for $jobKey", e) }
                    } finally {
                        synchronized(lock) {
                            if (activeJobs[jobKey] === coroutineContext[Job]) {
                                activeJobs.remove(jobKey)
                            }
                        }
                    }
                }
                activeJobs[jobKey] = job
            }
        }
    }

    fun cancelAll() {
        val jobs: List<Job>
        synchronized(lock) {
            jobs = activeJobs.values.toList()
            activeJobs.clear()
            completedKeys.clear()
        }
        for (job in jobs) {
            if (job.isActive) cancelledCount.incrementAndGet()
            job.cancel()
        }
    }

    internal fun activeJobCountForTest(): Int = synchronized(lock) { activeJobs.size }

    internal fun cancelledJobCountForTest(): Int = cancelledCount.get()

    internal fun launchedJobCountForTest(): Int = launchedCount.get()
}

internal suspend fun prewarmSegment(
    segment: MarkdownRenderSegment,
    widthPx: Int,
    env: PrewarmEnvironment,
) {
    coroutineContext.ensureActive()
    when (segment) {
        is MarkdownRenderSegment.ProseRun -> prewarmProseRun(segment, widthPx, env)
        is MarkdownRenderSegment.Single -> prewarmSingleBlock(segment.block, widthPx, env)
    }
}

private suspend fun prewarmSingleBlock(
    stable: StableMarkdownBlock,
    widthPx: Int,
    env: PrewarmEnvironment,
) {
    when (val block = stable.block) {
        is DocumentBlock.Table -> {
            val model = stable.tableModel ?: TablePreparation.modelFor(block) ?: return
            val tableEnv = env.toTableEnvironment(widthPx)
            if (TablePreparation.get(model, tableEnv, promoteToMain = true) != null) return
            val measurer = ParagraphLayoutCache.getOrCreateMeasurer(
                density = env.density,
                layoutDirection = env.layoutDirection,
                fontFamilyResolver = env.fontFamilyResolver,
            )
            TablePreparation.prepare(model, tableEnv, measurer, cacheable = true, previous = null)
        }
        is DocumentBlock.CodeFence -> {
            val source = stable.codeSource ?: markdownCodeSource(block)
            if (source.previewLines.lineCount <= 0) return
            val key = CodeBlockLayoutKey(
                language = source.language,
                preview = source.preview,
                colors = env.codeColors,
                primaryColor = env.codePrimaryColor,
                density = env.density.density,
                fontScale = env.density.fontScale,
                layoutDirection = env.layoutDirection,
                fontFamilyResolver = env.fontFamilyResolver,
            )
            if (CodeBlockLayoutCache.get(key) != null) return
            CodeBlockLayoutCache.prewarm(
                key = key,
                lines = source.previewLines,
                fontSize = CodeFontSize,
                lineHeight = CodeLineHeight,
                density = env.density,
            )
        }
        is DocumentBlock.Paragraph -> {
            if (block.inlines.isEmpty()) return
            if (env.htmlEnabled && (block.style != null || block.textAlign != null)) return
            if (hasInlineMath(block.inlines) || block.inlines.any { it is InlineNode.InlineImage }) return
            val styled = resolvePrewarmInline(block.inlines, env.baseStyle, env.paragraphEnv.color, stable.inlineSignatures, env)
            ParagraphLayoutCache.getOrMeasure(
                text = styled,
                style = env.baseStyle,
                textAlign = null,
                constraints = Constraints(minWidth = 0, maxWidth = widthPx.coerceAtLeast(1)),
                density = env.density,
                layoutDirection = env.layoutDirection,
                fontFamilyResolver = env.fontFamilyResolver,
            )
        }
        is DocumentBlock.Heading -> {
            if (block.inlines.isEmpty()) return
            if (env.htmlEnabled && (block.style != null || block.textAlign != null)) return
            if (hasInlineMath(block.inlines) || block.inlines.any { it is InlineNode.InlineImage }) return
            val headingStyle = env.baseStyle.merge(
                when (block.level) {
                    1 -> env.typography.headlineSmall
                    2 -> env.typography.titleLarge
                    3 -> env.typography.titleMedium
                    4 -> env.typography.titleSmall
                    else -> env.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold)
                },
            )
            val styled = resolvePrewarmInline(block.inlines, headingStyle, env.paragraphEnv.color, stable.inlineSignatures, env)
            ParagraphLayoutCache.getOrMeasure(
                text = styled,
                style = headingStyle,
                textAlign = null,
                constraints = Constraints(minWidth = 0, maxWidth = widthPx.coerceAtLeast(1)),
                density = env.density,
                layoutDirection = env.layoutDirection,
                fontFamilyResolver = env.fontFamilyResolver,
            )
        }
        else -> Unit
    }
}

private suspend fun prewarmProseRun(
    segment: MarkdownRenderSegment.ProseRun,
    widthPx: Int,
    env: PrewarmEnvironment,
) {
    val entries = if (segment.entries.isNotEmpty()) {
        segment.entries
    } else {
        flattenProseBlocks(segment.blocks, env.htmlEnabled)
    }
    if (entries.isEmpty()) return
    val prepared = buildPreparedProseRun(
        entries = entries,
        colorScheme = env.colorScheme,
        typography = env.typography,
        baseStyle = env.baseStyle,
        resolvedColor = env.resolvedTextColor,
        linkColor = env.contentColors.listBullet,
        bodyFonts = env.bodyFonts,
        htmlEnabled = env.htmlEnabled,
        latexMeasurer = env.latexMeasurer,
        buildSemantics = false,
        contentColors = env.contentColors,
    )
    val bulletGapPx = with(env.density) { ProseListBulletEndGapDp.dp.roundToPx() }
    for (entry in prepared.entries) {
        coroutineContext.ensureActive()
        if (entry !is PreparedProseEntry.Text) continue
        val startPx = with(env.density) { entry.contentStartDp.dp.roundToPx() }
        val bullet = entry.bullet
        val availW = if (bullet != null) {
            val bulletLayout = ParagraphLayoutCache.getOrMeasure(
                text = bullet,
                style = entry.bulletStyle,
                textAlign = null,
                constraints = Constraints(minWidth = 0, maxWidth = widthPx.coerceAtLeast(1)),
                density = env.density,
                layoutDirection = env.layoutDirection,
                fontFamilyResolver = env.fontFamilyResolver,
            )
            (widthPx - startPx - bulletLayout.size.width - bulletGapPx).coerceAtLeast(1)
        } else {
            (widthPx - startPx).coerceAtLeast(1)
        }
        ParagraphLayoutCache.getOrMeasure(
            text = entry.text,
            style = entry.style,
            textAlign = null,
            constraints = Constraints(minWidth = 0, maxWidth = availW),
            density = env.density,
            layoutDirection = env.layoutDirection,
            fontFamilyResolver = env.fontFamilyResolver,
        )
    }
}

private fun resolvePrewarmInline(
    nodes: List<InlineNode>,
    style: TextStyle,
    color: Color,
    signatures: InlineSignatureIndex?,
    env: PrewarmEnvironment,
): AnnotatedString {
    val single = nodes.singleOrNull() as? InlineNode.Text
    if (single != null) {
        return env.bodyFonts.applyTo(AnnotatedString(single.value), cacheable = true)
    }
    val pEnv = ParagraphEnvironment(env.colorScheme, style, color, env.latexMeasurer, env.bodyFonts, env.htmlEnabled, env.contentColors)
    val sig = signatures?.get(nodes)
    val key = if (sig != null) pEnv.key(nodes, sig) else pEnv.key(nodes)
    val rendered = RichInlineCache.get(key) ?: pEnv.build(nodes).also { RichInlineCache.put(key, it) }
    return env.bodyFonts.applyTo(rendered.text, cacheable = true)
}
