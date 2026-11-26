package com.mine.mio.core.renderengine.latex

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import com.hrm.latex.renderer.export.LatexExporterState
import com.hrm.latex.renderer.export.rememberLatexExporter

/** One renderer/font epoch per reading window. Font readiness replaces the exporter and this epoch. */
class LatexEnvironment internal constructor(
    internal val exporter: LatexExporterState,
    val measurer: LatexInlineMeasurer,
) {
    internal val cacheEpoch: Long = nextEnvironment.incrementAndGet()
}
private val nextEnvironment = java.util.concurrent.atomic.AtomicLong()

val LocalLatexEnvironment = compositionLocalOf<LatexEnvironment?> { null }

@Composable
fun rememberLatexEnvironment(): LatexEnvironment {
    val exporter = rememberLatexExporter()
    val measurer = rememberLatexInlineMeasurer()
    return remember(exporter, measurer) { LatexEnvironment(exporter, measurer) }
}
