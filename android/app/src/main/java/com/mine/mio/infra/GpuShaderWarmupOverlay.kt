package com.mine.mio.infra

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.glassHazeStyle
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import java.util.concurrent.atomic.AtomicInteger

private val WarmupWidth = 96.dp
private val WarmupHeight = 64.dp
private val WarmupCorner = 20.dp
private val WarmupBlurRadius = 16.dp
private const val WarmupAlpha = 0.01f
private const val WarmupInitialScale = 0.96f
private const val RequiredWarmupDrawFrames = 2
private const val MaxWarmupWaitFrames = 30
private const val WarmupGlyphSample = "Aa模型"

/**
 * 纯函数判定系统启动屏是否继续保持：在硬预算截止前，只要首内容帧或冷启动非绘制预热任一未就绪则继续保持；
 * 到达硬预算（热启 600ms / 冷启 1200ms）后强制释放，绝不无限卡死启动屏。
 */
internal fun resolveSplashKeepOnScreen(
    coldStartReady: Boolean,
    nonDrawPrepReady: Boolean,
    nowMs: Long,
    deadlineMs: Long,
): Boolean = nowMs < deadlineMs && (!coldStartReady || !nonDrawPrepReady)

/**
 * 启动屏撤离后的 2 帧隐形 GPU / Haze / 字形着色器预热浮层：
 * - 以极低不透明度（`alpha = 0.01f`）且无任何交互/指针拦截的方式在真实绘制帧上同时触发：
 *   1) 独立 Haze 毛玻璃模糊管线（即使当前处于出厂默认 `Glass` 材质也真实预热 `RenderEffect`/模糊着色器）；
 *   2) 当前生效 `SurfaceSlot.Composer` 表面着色器与中英文字形图集；
 *   3) 第 1 帧 → 第 2 帧的动态缩放变换管线（`0.96f -> 1f`）。
 * - 严格基于 `drawWithContent` 真实绘制计数，完成 2 次真实绘制提交后再回调收尾卸载，杜绝动画前抢跑。
 */
@Composable
internal fun GpuShaderWarmupOverlay(
    active: Boolean,
    onCompleted: () -> Unit,
    onWarmupDrawPass: (drawCount: Int, hazeBlurAttached: Boolean) -> Unit = { _, _ -> },
) {
    if (!active) return
    val hazeState = rememberHazeState()
    val engine = LocalSurfaceEngine.current
    val style = engine.surface(
        slot = SurfaceSlot.Composer,
        hazeState = hazeState,
    )
    val warmupBackdropColor = engine.pageCanvasColor()
    val shape = LocalMioStyleKit.current.shapes.shapeFor(WarmupCorner)
    val warmupHazeStyle = glassHazeStyle(
        tint = MaterialTheme.styleColors.colorScheme.surfaceContainer,
        blurRadius = WarmupBlurRadius,
    )
    val currentOnCompleted by rememberUpdatedState(onCompleted)
    val currentOnWarmupDrawPass by rememberUpdatedState(onWarmupDrawPass)
    val drawCounter = remember(active) { AtomicInteger(0) }
    var warmupPhase by remember(active) { mutableIntStateOf(0) }

    LaunchedEffect(active) {
        var waited = 0
        while (drawCounter.get() < 1 && waited < MaxWarmupWaitFrames) {
            withFrameNanos { }
            waited++
        }
        // 触发第 2 帧缩放重绘，确保至少提交 2 个真实渲染帧并预热动态图层变换
        warmupPhase = 1
        while (drawCounter.get() < RequiredWarmupDrawFrames && waited < MaxWarmupWaitFrames) {
            withFrameNanos { }
            waited++
        }
        // 等第 2 帧渲染命令提交后再通知卸载
        withFrameNanos { }
        currentOnCompleted()
    }

    Box(
        modifier = Modifier
            .size(width = WarmupWidth, height = WarmupHeight)
            .graphicsLayer {
                val scale = if (warmupPhase == 0) WarmupInitialScale else 1f
                scaleX = scale
                scaleY = scale
                alpha = WarmupAlpha
            }
            .drawWithContent {
                // 在绘制阶段读取 warmupPhase，确保第 2 帧确实重新录制并提交绘制命令列表（而非仅更新 RenderNode 图层属性）
                @Suppress("UNUSED_VARIABLE")
                val phase = warmupPhase
                drawContent()
                val count = drawCounter.incrementAndGet()
                currentOnWarmupDrawPass(count, true)
            }
            .clearAndSetSemantics {},
    ) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .hazeSource(hazeState)
                .drawBehind { drawRect(warmupBackdropColor) },
        )
        Box(
            modifier = Modifier
                .matchParentSize()
                .clip(shape)
                .hazeBlur(HazeInput.Sources(hazeState), warmupHazeStyle),
        )
        Box(
            modifier = Modifier
                .matchParentSize()
                .surface(
                    style = style,
                    shape = shape,
                    hazeState = hazeState,
                ),
        ) {
            Text(text = WarmupGlyphSample)
        }
    }
}
