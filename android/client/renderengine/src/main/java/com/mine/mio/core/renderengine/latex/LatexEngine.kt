package com.mine.mio.core.renderengine.latex

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import com.hrm.latex.renderer.export.ExportConfig
import com.hrm.latex.renderer.export.ImageFormat
import com.hrm.latex.renderer.export.rememberLatexExporter
import com.hrm.latex.renderer.measure.LatexMeasurerState
import com.hrm.latex.renderer.measure.rememberLatexMeasurer
import com.hrm.latex.renderer.model.LatexConfig
import com.hrm.latex.renderer.model.LatexTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import com.mine.mio.core.model.cache.WeightedLruCache

// 公式渲染引擎适配层：隔离 huarangmeng/latex（MIT，直接依赖不 vendor，详见模块 README.md 与 android/THIRD_PARTY_NOTICES.md）。
// com.hrm.* 类型只准出现在本文件，feature 层只 import 本适配层 API（LatexFormula / LatexInlineMeasurer）。

// 渲染配置：字号 + 前景色；背景恒透明，颜色由调用方主题决定。
private fun latexConfig(fontSize: TextUnit, color: Color): LatexConfig = LatexConfig(
    fontSize = fontSize,
    theme = LatexTheme.light(color = color, backgroundColor = Color.Transparent),
)

// 块级公式进程级位图缓存

// 缓存键：公式原文 + 影响栅格化结果的全部环境量（值类结构化相等）。
private data class BlockKey(
    val latex: String,
    val fontSize: TextUnit,
    val color: Color,
    val density: Float,
    val fontScale: Float,
    val environmentEpoch: Long,
)

// 缓存值：离屏栅格化成品（1:1 屏幕像素），纯 androidx 类型，不持有 com.hrm.* 引用。
private class BlockBitmap(
    val bitmap: ImageBitmap,
    val widthPx: Int,
    val heightPx: Int,
) {
    val sizeBytes: Long get() = widthPx.toLong() * heightPx * 4
}

// 已栅格化块级公式的进程级 LRU（字节预算 8MB，超限逐出最久未用），跨组合跨消息存活，滚回旧公式首帧即终尺寸。
// 只在主线程组合期读写，不加锁；字体字节就绪后 exporter 自动重建重导出覆盖旧位图。
private object BlockLatexBitmapCache {
    private val store = WeightedLruCache<BlockKey, BlockBitmap>(256, 8L * 1024 * 1024) { key, value ->
        key.latex.length * 2L + value.sizeBytes
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    private val pending = HashMap<BlockKey, Deferred<BlockBitmap?>>()

    fun get(key: BlockKey): BlockBitmap? = store.get(key)

    suspend fun prepare(key: BlockKey, export: () -> BlockBitmap?): BlockBitmap? {
        store.get(key)?.let { return it }
        val task = synchronized(pending) {
            pending[key] ?: scope.async(start = CoroutineStart.LAZY) {
                try { store.get(key) ?: export()?.also { store.put(key, it) } }
                finally { synchronized(pending) { pending.remove(key) } }
            }.also { pending[key] = it }
        }
        task.start()
        return task.await()
    }

    fun trimToFraction(fraction: Float) = store.trimToFraction(fraction)
    fun clear() = store.clear()
}

// 块级公式位图缓存的内存压力收口入口（由 ContentRenderMemoryGate 统一调度）。
object LatexRenderMemoryGate {
    fun trimToFraction(fraction: Float) = BlockLatexBitmapCache.trimToFraction(fraction)
    fun clear() = BlockLatexBitmapCache.clear()
}

// 栅格化配置：1:1 屏幕像素、PNG、透明背景。
private val BlockExportConfig = ExportConfig(
    scale = 1f,
    format = ImageFormat.PNG,
    transparentBackground = true,
)

private val DefaultBlockFormulaFontSize = 20.sp

// 屏幕级公式测量器通道：宿主创建一次并 provide，行内段落与块级占位共享同一实例；无 provider 读到 null 时各自回退。
val LocalLatexMeasurer = staticCompositionLocalOf<LatexInlineMeasurer?> { null }

// 块级公式渲染原语：缓存命中首帧同步直绘终尺寸位图；未命中先同步测量占位 + 后台栅格化回填。
// 失败返回 null 由调用方降级，绝不抛异常；容器语义（居中/滚动/内边距）由调用方负责。
@Composable
fun LatexFormula(
    latex: String,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = DefaultBlockFormulaFontSize,
    color: Color = Color.Unspecified,
) {
    val resolvedColor = if (color != Color.Unspecified) color else LocalContentColor.current
    val config = remember(fontSize, resolvedColor) { latexConfig(fontSize, resolvedColor) }
    val density = LocalDensity.current
    val environment = LocalLatexEnvironment.current ?: rememberLatexEnvironment()
    val key = remember(latex, fontSize, resolvedColor, density, environment) {
        BlockKey(latex, fontSize, resolvedColor, density.density, density.fontScale, environment.cacheEpoch)
    }

    // 命中：跳过导出管线，同步直绘
    val cached = BlockLatexBitmapCache.get(key)
    if (cached != null) {
        BlockBitmapCanvas(cached, modifier)
        return
    }

    // 未命中：异步离屏栅格化，完成后写入进程缓存并上屏
    var exported by remember { mutableStateOf<BlockBitmap?>(null) }
    LaunchedEffect(key) {
        val bitmap = BlockLatexBitmapCache.prepare(key) {
            val result =
            runCatching {
                environment.exporter.export(
                    latex = key.latex,
                    config = config,
                    exportConfig = BlockExportConfig,
                    isDarkTheme = false,
                )
            }.getOrNull()
            result?.takeIf { it.width > 0 && it.height > 0 }?.let { BlockBitmap(it.imageBitmap, it.width, it.height) }
        }
        if (bitmap != null) exported = bitmap
    }

    // 导出完成前：同步测量终尺寸占位；流式增量期保持上一帧成品位图不塌零
    val current = exported
    if (current != null) {
        BlockBitmapCanvas(current, modifier)
    } else {
        BlockPlaceholder(modifier, latex, fontSize, resolvedColor)
    }
}

// 导出完成前的占位：同步测量终尺寸撑起布局；测量失败或无 provider 时零尺寸占位，绝不抛。
@Composable
private fun BlockPlaceholder(modifier: Modifier, latex: String, fontSize: TextUnit, color: Color) {
    val measurer = LocalLatexMeasurer.current ?: rememberLatexInlineMeasurer()
    val size = androidx.compose.runtime.produceState<Size?>(null, measurer, latex, fontSize, color) {
        value = withContext(Dispatchers.Default) { measurer.blockSize(latex, fontSize, color) }
    }.value
    if (size != null && size.width > 0f && size.height > 0f) {
        val density = LocalDensity.current
        val widthDp = with(density) { size.width.toDp() }
        val heightDp = with(density) { size.height.toDp() }
        Spacer(modifier.size(widthDp, heightDp))
    } else {
        Spacer(modifier.size(with(LocalDensity.current) { fontSize.toDp() }))
    }
}

// 栅格化成品 → 终尺寸 Canvas 同步直绘（1:1 无缩放）。
@Composable
private fun BlockBitmapCanvas(artifact: BlockBitmap, modifier: Modifier) {
    val density = LocalDensity.current
    val widthDp = with(density) { artifact.widthPx.toDp() }
    val heightDp = with(density) { artifact.heightPx.toDp() }
    Canvas(modifier = modifier.size(widthDp, heightDp)) {
        drawImage(artifact.bitmap)
    }
}

// 行内公式位图绘件：复用进程级 BlockLatexBitmapCache，命中首帧直接 Canvas.drawImage（零主线程 LaTeX 解析与重排），
// 未命中后台单路离屏导出且外层 Placeholder 已占终尺寸（零跳动）。
@Composable
private fun InlineLatexFormula(
    latex: String,
    fontSize: TextUnit,
    color: Color,
) {
    val config = remember(fontSize, color) { latexConfig(fontSize, color) }
    val density = LocalDensity.current
    val environment = LocalLatexEnvironment.current ?: rememberLatexEnvironment()
    val key = remember(latex, fontSize, color, density, environment) {
        BlockKey(latex, fontSize, color, density.density, density.fontScale, environment.cacheEpoch)
    }
    val cached = BlockLatexBitmapCache.get(key)
    if (cached != null) {
        InlineBitmapCanvas(cached)
        return
    }
    var exported by remember(key) { mutableStateOf<BlockBitmap?>(null) }
    LaunchedEffect(key) {
        val bitmap = BlockLatexBitmapCache.prepare(key) {
            val result = runCatching {
                environment.exporter.export(
                    latex = key.latex,
                    config = config,
                    exportConfig = BlockExportConfig,
                    isDarkTheme = false,
                )
            }.getOrNull()
            result?.takeIf { it.width > 0 && it.height > 0 }?.let { BlockBitmap(it.imageBitmap, it.width, it.height) }
        }
        if (bitmap != null) exported = bitmap
    }
    val current = exported
    if (current != null) {
        InlineBitmapCanvas(current)
    } else {
        Spacer(Modifier.fillMaxSize())
    }
}

@Composable
private fun InlineBitmapCanvas(artifact: BlockBitmap) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val dx = ((size.width - artifact.widthPx) / 2f).roundToInt()
        val dy = ((size.height - artifact.heightPx) / 2f).roundToInt()
        drawImage(artifact.bitmap, dstOffset = IntOffset(dx, dy))
    }
}

// 行内公式测量器：把 latex 变成可塞进 Text(inlineContent = …) 的 InlineTextContent，内置 LRU 缓存。
// cacheKey 按密度/字号缩放/字体就绪代次做值相等，跨会话切换保持 RichInlineCache 命中，字体就绪时自动失效。
class LatexInlineMeasurer internal constructor(
    private val state: LatexMeasurerState,
    val cacheKey: Any,
) {

    // latex → 行内公式内容（精确尺寸 Placeholder + 进程级位图缓存直绘，消除回收重进屏的主线程公式重排）。
    @Synchronized fun inlineContent(latex: String, fontSize: TextUnit, color: Color): InlineTextContent? {
        val raw = state.inlineContent(latex, latexConfig(fontSize, color)) ?: return null
        return InlineTextContent(raw.placeholder) {
            InlineLatexFormula(latex = latex, fontSize = fontSize, color = color)
        }
    }

    // latex → 块级公式同步终尺寸（px），供冷绑定同步占位；返回 null 时调用方降级零尺寸占位。
    @Synchronized fun blockSize(latex: String, fontSize: TextUnit, color: Color): Size? =
        state.measure(latex, latexConfig(fontSize, color))?.let { Size(it.widthPx, it.heightPx) }
}

// 创建行内公式测量器（每个段落级 composition 一个即可）。
@Composable
fun rememberLatexInlineMeasurer(): LatexInlineMeasurer {
    val density = LocalDensity.current
    val state = rememberLatexMeasurer()
    val seenState = remember(density) { arrayOfNulls<LatexMeasurerState>(1) }
    val fontEpoch = remember(density, state) {
        val prev = seenState[0]
        seenState[0] = state
        if (prev != null && prev !== state) currentLatexFontEpoch() + 1L else currentLatexFontEpoch()
    }
    val key = remember(fontEpoch, density.density, density.fontScale) {
        LatexMeasurerCacheKey(density.density, density.fontScale, fontEpoch)
    }
    return remember(state, key) { LatexInlineMeasurer(state, key) }
}

@Composable
internal fun rememberLatexInlineMeasurer(
    fontEpoch: Long,
    density: Float,
    fontScale: Float,
): LatexInlineMeasurer {
    val state = rememberLatexMeasurer()
    val key = remember(fontEpoch, density, fontScale) { LatexMeasurerCacheKey(density, fontScale, fontEpoch) }
    return remember(state, key) { LatexInlineMeasurer(state, key) }
}
