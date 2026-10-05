package com.mine.minechat.core.renderengine.latex

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hrm.latex.renderer.export.ExportConfig
import com.hrm.latex.renderer.export.ImageFormat
import com.hrm.latex.renderer.export.rememberLatexExporter
import com.hrm.latex.renderer.measure.LatexMeasurerState
import com.hrm.latex.renderer.measure.rememberLatexMeasurer
import com.hrm.latex.renderer.model.LatexConfig
import com.hrm.latex.renderer.model.LatexTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 公式渲染引擎适配层（自研；引擎 = huarangmeng/latex，MIT，直接依赖不 vendor，见 core/renderengine/NOTICE.md）。
 *
 * 模块铁律（core/renderengine/CLAUDE.md）：`com.hrm.*` 类型只允许出现在本文件——feature 层一律只 import
 * 本适配层 API（[LatexFormula] / [LatexInlineMeasurer]），将来换引擎或引擎 API 破坏性变更，
 * 改动范围收敛在本文件，调用方零感知。
 *
 * 引擎关键特性（消费侧依赖的行为契约）：
 * - 增量解析器：不完整 LaTeX（流式半截公式）安全解析可解析部分，绝不抛异常；
 * - 同步测量：[LatexInlineMeasurer.inlineContent] 在非 Composable 上下文可用（占位尺寸=实际渲染尺寸，同源测量）；
 * - 失败语义：空输入 / 解析失败 / 零尺寸测量 → 返回 null，由调用方降级（绝不静默吞公式）；
 * - 未识别命令以错误色渲染（可见失败，非空白）；
 * - KaTeX 字体族内置于引擎 AAR（compose-resources 异步加载，自动触发重组），消费方零配置。
 *
 * 块级路径（[LatexFormula]）不走引擎 `Latex()` 黑盒，而是走引擎**公开导出器**离屏栅格化 +
 * 进程级位图缓存：`Latex()` 的组合内状态随 LazyColumn 回收销毁，滚回含公式消息时每条公式重新
 * 「零高度首帧 → 后台解析 → 高度跳变」，fling 中连环再锚定 = 滚动卡顿主因（2026-09-19 用户
 * 开关二分定位）。缓存命中 → 首帧即终尺寸同步直绘位图，引擎零工作量、零跳变；
 * 未命中 → **同步测量终尺寸先占位**（借 [LocalLatexMeasurer] 的公开同步 measure 入口 + 其内置
 * LRU，每公式每进程至多付一次主线程几 ms）+ 异步栅格化回填像素——冷绑定也无高度跳变，
 * 只有像素淡入（2026-09-19 混合态手术，对齐 MR 的首帧正确性但账单小一个数量级）。
 *
 * 引擎 ABI 依赖面（升级前必查）：仅公开 API——`rememberLatexExporter` / `LatexExporterState.export` /
 * `ExportConfig` / `ExportResult` / `rememberLatexMeasurer` / `LatexMeasurerState.inlineContent` /
 * `LatexConfig` / `LatexTheme`；测量绘制内核（`LatexRenderer` / `toContext` / `defaultLatexFontFamilies`）
 * 在 1.5.5 元数据即 internal（master 同源），**不可直接调用**，勿再尝试。
 */

/** 渲染配置：字号 + 前景色；背景恒透明（气泡底色透出），颜色由调用方主题决定，不随系统深浅色。 */
private fun latexConfig(fontSize: TextUnit, color: Color): LatexConfig = LatexConfig(
    fontSize = fontSize,
    theme = LatexTheme.light(color = color, backgroundColor = Color.Transparent),
)

// ---------------------------------------------------------------------------
// 块级公式进程级位图缓存
// ---------------------------------------------------------------------------

/** 缓存键：公式原文 + 影响栅格化结果的全部环境量（字号 / 颜色 / 像素密度 / 字体缩放；值类结构化相等）。 */
private data class BlockKey(
    val latex: String,
    val fontSize: TextUnit,
    val color: Color,
    val density: Float,
    val fontScale: Float,
)

/** 缓存值：离屏栅格化成品（1:1 屏幕像素），纯 androidx 类型——不持有任何 `com.hrm.*` 引用。 */
private class BlockBitmap(
    val bitmap: ImageBitmap,
    val widthPx: Int,
    val heightPx: Int,
) {
    val sizeBytes: Long get() = widthPx.toLong() * heightPx * 4
}

/**
 * 已栅格化块级公式的进程级 LRU（字节预算 8MB，超限逐出最久未用）。
 *
 * - 跨组合、跨消息存活：滚回旧公式 = 命中 = 首帧终尺寸，无「零高度→跳变」；
 * - 只在主线程组合期读写（导出在 [Dispatchers.Default]，但写缓存发生在回主线程之后），故不加锁；
 * - 字体字节就绪前导出的位图会被就绪后的自动重导出覆盖（`rememberLatexExporter` 内部
 *   remember(fontFamilies)，bytes 到达 → 实例重建 → LaunchedEffect 重启），无需额外门控。
 */
private object BlockLatexBitmapCache {
    private const val MAX_BYTES = 8L * 1024 * 1024
    private var totalBytes = 0L
    private val store = object : LinkedHashMap<BlockKey, BlockBitmap>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<BlockKey, BlockBitmap>): Boolean {
            if (totalBytes <= MAX_BYTES) return false
            totalBytes -= eldest.value.sizeBytes
            return true
        }
    }

    fun get(key: BlockKey): BlockBitmap? = store[key]

    fun put(key: BlockKey, value: BlockBitmap) {
        totalBytes += value.sizeBytes
        store[key] = value
    }
}

/** 栅格化配置：1:1 屏幕像素（尺寸=引擎 Canvas 渲染尺寸）、PNG、透明背景（气泡底色透出）。 */
private val BlockExportConfig = ExportConfig(
    scale = 1f,
    format = ImageFormat.PNG,
    transparentBackground = true,
)

/**
 * 屏幕级公式测量器通道（原 feature/chat 私有 `LocalLatexInlineMeasurer`，2026-09-19 上提至此：
 * [LatexFormula] 的块级同步占位在 core 层，够不着 feature 私有 Local）。
 *
 * 屏幕级宿主（如聊天 MessageList）创建一次并 provide：行内段落与块级占位共享同一实例，
 * 其测量 LRU 跨 LazyColumn item 回收存活，滚回全命中。
 * 无 provider 的调用点（Preview / 独立使用）读到 null → 各调用点自建回退，行为同旧版。
 */
val LocalLatexMeasurer = staticCompositionLocalOf<LatexInlineMeasurer?> { null }

/**
 * 块级公式渲染原语：整条公式一块自测量尺寸的 Canvas。
 *
 * 缓存命中 → 首帧同步直绘终尺寸位图（滚回零跳变）；未命中 → 同步测量终尺寸先占位（零高度跳变）+
 * 引擎公开导出器在 [Dispatchers.Default] 离屏栅格化（官方示例线程模型；解析/测量/绘制失败返回 null
 * 绝不抛，流式半截公式安全），完成后写入进程缓存并上屏；流式增量期显示上一帧成品（不塌零）。
 *
 * 调用方负责容器语义（居中 / 横向滚动 / 内边距等，见 feature/chat MathBlock）。
 */
@Composable
fun LatexFormula(
    latex: String,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 20.sp,
    color: Color = Color.Black,
) {
    val config = remember(fontSize, color) { latexConfig(fontSize, color) }
    val density = LocalDensity.current
    val key = remember(latex, fontSize, color, density) {
        BlockKey(latex, fontSize, color, density.density, density.fontScale)
    }

    // 命中：跳过导出管线，同步直绘（结构分支与 miss 路径不同，Compose 按组处理无碍）
    val cached = BlockLatexBitmapCache.get(key)
    if (cached != null) {
        BlockBitmapCanvas(cached, modifier)
        return
    }

    // 未命中：异步离屏栅格化；exporter 随字体字节就绪重建 → effect 重启 → 缓存自动刷新为终版
    val exporter = rememberLatexExporter()
    var exported by remember { mutableStateOf<BlockBitmap?>(null) }
    LaunchedEffect(exporter, key) {
        val result = withContext(Dispatchers.Default) {
            runCatching {
                exporter.export(
                    latex = key.latex,
                    config = config,
                    exportConfig = BlockExportConfig,
                    isDarkTheme = false,
                )
            }.getOrNull()
        }
        if (result != null && result.width > 0 && result.height > 0) {
            val bitmap = BlockBitmap(result.imageBitmap, result.width, result.height)
            BlockLatexBitmapCache.put(key, bitmap)
            exported = bitmap
        }
    }

    // 导出完成前：同步测量终尺寸占位（冷绑定零高度跳变，只剩像素淡入）；流式增量期 exported
    // 保持上一帧成品位图，不进本分支，不塌零
    val current = exported
    if (current != null) {
        BlockBitmapCanvas(current, modifier)
    } else {
        BlockPlaceholder(modifier, latex, fontSize, color)
    }
}

/**
 * 导出完成前的占位：同步测量终尺寸撑起布局。
 *
 * 测量走引擎公开同步入口（[LatexInlineMeasurer.blockSize]，解析+布局几 ms，不含栅格化），
 * 且经测量器内置 LRU（128 条；屏幕级 provider 下跨 item 回收存活）——每公式每进程至多付一次。
 * 无 provider / 测量失败（空输入、非法公式）→ 零尺寸占位，绝不抛（与旧行为一致）。
 */
@Composable
private fun BlockPlaceholder(modifier: Modifier, latex: String, fontSize: TextUnit, color: Color) {
    val measurer = LocalLatexMeasurer.current ?: rememberLatexInlineMeasurer()
    val size = measurer.blockSize(latex, fontSize, color)
    if (size != null && size.width > 0f && size.height > 0f) {
        val density = LocalDensity.current
        val widthDp = with(density) { size.width.toDp() }
        val heightDp = with(density) { size.height.toDp() }
        Spacer(modifier.size(widthDp, heightDp))
    } else {
        Spacer(modifier.size(0.dp))
    }
}

/** 栅格化成品 → 终尺寸 Canvas 同步直绘（位图像素 = 布局像素，1:1 无缩放）。 */
@Composable
private fun BlockBitmapCanvas(artifact: BlockBitmap, modifier: Modifier) {
    val density = LocalDensity.current
    val widthDp = with(density) { artifact.widthPx.toDp() }
    val heightDp = with(density) { artifact.heightPx.toDp() }
    Canvas(modifier = modifier.size(widthDp, heightDp)) {
        drawImage(artifact.bitmap)
    }
}

/**
 * 行内公式测量器：把 latex 变成可直接塞进 `Text(inlineContent = …)` 的 [InlineTextContent]。
 *
 * 构造依赖 composition（TextMeasurer / Density），只能经 [rememberLatexInlineMeasurer] 在
 * Composable 作用域创建后向下传递；`inlineContent` 本身是同步纯函数（可进 buildAnnotatedString），
 * 内置 LRU 缓存（128 条，按 latex+配置结构化相等命中），同段重复公式零成本。
 */
class LatexInlineMeasurer internal constructor(private val state: LatexMeasurerState) {

    /**
     * latex → 行内公式内容（Placeholder 尺寸与引擎实际渲染同源测量，TextCenter 垂直对齐）。
     * 返回 null = 空输入 / 解析失败 / 零尺寸 → 调用方应降级为字面量文本。
     */
    fun inlineContent(latex: String, fontSize: TextUnit, color: Color): InlineTextContent? =
        state.inlineContent(latex, latexConfig(fontSize, color))

    /**
     * latex → 块级公式同步终尺寸（px；与 [LatexFormula] 栅格化位图同源：同一 measure 内核，
     * 仅差 <1px 的取整）。供冷绑定同步占位（零高度跳变）；命中内置 LRU（128 条），
     * 返回 null = 空输入 / 解析失败 / 零尺寸 → 调用方降级零尺寸占位。
     */
    fun blockSize(latex: String, fontSize: TextUnit, color: Color): Size? =
        state.measure(latex, latexConfig(fontSize, color))?.let { Size(it.widthPx, it.heightPx) }
}

/** 创建行内公式测量器（每个段落级 composition 一个即可，引擎缓存随实例走）。 */
@Composable
fun rememberLatexInlineMeasurer(): LatexInlineMeasurer {
    val state = rememberLatexMeasurer()
    return remember(state) { LatexInlineMeasurer(state) }
}
