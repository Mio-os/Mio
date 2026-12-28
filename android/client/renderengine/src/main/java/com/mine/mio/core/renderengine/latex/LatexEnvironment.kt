package com.mine.mio.core.renderengine.latex

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import com.hrm.latex.renderer.export.LatexExporterState
import com.hrm.latex.renderer.export.rememberLatexExporter
import java.util.concurrent.atomic.AtomicLong

/** Stable value key for inline-math caches across session switches; invalidates on density/fontScale/font-load change. */
internal data class LatexMeasurerCacheKey(
    val density: Float,
    val fontScale: Float,
    val fontEpoch: Long,
)

private val processFontEpoch = AtomicLong(1L)

internal fun currentLatexFontEpoch(): Long = processFontEpoch.get()

/** One renderer/font epoch per font-readiness state; survives session switches so process bitmap/inline caches hit. */
class LatexEnvironment internal constructor(
    internal val exporter: LatexExporterState,
    val measurer: LatexInlineMeasurer,
    internal val cacheEpoch: Long,
)

val LocalLatexEnvironment = compositionLocalOf<LatexEnvironment?> { null }

@Composable
fun rememberLatexEnvironment(): LatexEnvironment {
    val density = LocalDensity.current
    val exporter = rememberLatexExporter()
    // 仅在同密度挂载内 exporter 实例发生变化（即 KaTeX 字体异步加载完成）时推进全局字体代次；
    // 跨会话切换重新挂载保持同一代次，使 8MB 块公式位图仓与行内公式段落仓 100% 跨会话命中。
    val seenExporter = remember(density) { arrayOfNulls<LatexExporterState>(1) }
    val fontEpoch = remember(density, exporter) {
        val prev = seenExporter[0]
        seenExporter[0] = exporter
        if (prev != null && prev !== exporter) processFontEpoch.incrementAndGet() else processFontEpoch.get()
    }
    val measurer = rememberLatexInlineMeasurer(fontEpoch, density.density, density.fontScale)
    return remember(exporter, measurer, fontEpoch) { LatexEnvironment(exporter, measurer, fontEpoch) }
}
