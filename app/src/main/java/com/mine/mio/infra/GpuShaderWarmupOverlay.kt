package com.mine.mio.infra

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState

private val WarmupWidth = 96.dp
private val WarmupHeight = 64.dp
private val WarmupCorner = 20.dp
private const val WarmupAlpha = 0.01f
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
 * 以极低不透明度（`alpha = 0.01f`）且无任何交互/指针拦截的方式在真实绘制帧上触发当前
 * `SurfaceSlot.Composer`、Haze 模糊与中英文字形管线编译，连续完成 2 帧真实绘制后立即回调收尾并卸载。
 */
@Composable
internal fun GpuShaderWarmupOverlay(
    active: Boolean,
    onCompleted: () -> Unit,
) {
    if (!active) return
    val hazeState = rememberHazeState()
    val style = LocalSurfaceEngine.current.surface(
        slot = SurfaceSlot.Composer,
        hazeState = hazeState,
    )
    val shape = LocalMioStyleKit.current.shapes.shapeFor(WarmupCorner)
    val currentOnCompleted by rememberUpdatedState(onCompleted)

    LaunchedEffect(active) {
        withFrameNanos { }
        withFrameNanos { }
        currentOnCompleted()
    }

    Box(
        modifier = Modifier
            .size(width = WarmupWidth, height = WarmupHeight)
            .graphicsLayer { alpha = WarmupAlpha }
            .clearAndSetSemantics {},
    ) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .hazeSource(hazeState)
                .background(MaterialTheme.colorScheme.background),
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
