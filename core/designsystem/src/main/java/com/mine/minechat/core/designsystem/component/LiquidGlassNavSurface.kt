package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.rememberCanvasBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.mine.minechat.core.model.NavBarMode

// 全局导航栏模式下发（MainActivity 根层提供，默认 Normal 不开启液态玻璃）
val LocalNavBarMode = compositionLocalOf { NavBarMode.Normal }

private val DefaultGlassBlur = 8.dp
private val DefaultRefractionHeight = 18.dp
private val DefaultRefractionAmount = 24.dp
private val LensRefractionHeight = 10.dp
private val LensRefractionAmount = 14.dp
private val LightGlassTint = Color(0xFFFAFAFA).copy(alpha = 0.42f)
private val DarkGlassTint = Color(0xFF14161C).copy(alpha = 0.46f)
private val LightLensTint = Color(0xFFFFFFFF).copy(alpha = 0.34f)
private val DarkLensTint = Color(0xFFFFFFFF).copy(alpha = 0.14f)

// 悬浮导航栏 / 分段轨道液态玻璃表面（折射背后内容 + 边缘高光描边；Android 13+ AGSL 硬件加速，低版本自动降级）
@Composable
fun Modifier.liquidGlassNavBar(
    backdrop: Backdrop? = null,
    blurRadius: Dp = DefaultGlassBlur,
    refractionHeight: Dp = DefaultRefractionHeight,
    refractionAmount: Dp = DefaultRefractionAmount,
): Modifier {
    val isDark = MaterialTheme.colorScheme.background.luminance() <= 0.5f
    val fallbackBg = MaterialTheme.colorScheme.surfaceContainerLow
    val resolvedBackdrop = backdrop ?: rememberCanvasBackdrop { drawRect(fallbackBg) }
    val surfaceTint = if (isDark) DarkGlassTint else LightGlassTint
    return drawBackdrop(
        backdrop = resolvedBackdrop,
        shape = { CircleShape },
        effects = {
            vibrancy()
            blur(blurRadius.toPx())
            lens(refractionHeight.toPx(), refractionAmount.toPx())
        },
        highlight = { Highlight.Default },
        onDrawSurface = { drawRect(surfaceTint) },
    )
}

// 分段滑块内的液态玻璃选中透镜胶囊（带轻微色散折射与高光边）
@Composable
fun Modifier.liquidGlassLensPill(
    backdrop: Backdrop? = null,
): Modifier {
    val isDark = MaterialTheme.colorScheme.background.luminance() <= 0.5f
    val fallbackBg = MaterialTheme.colorScheme.surfaceContainerHigh
    val resolvedBackdrop = backdrop ?: rememberCanvasBackdrop { drawRect(fallbackBg) }
    val lensTint = if (isDark) DarkLensTint else LightLensTint
    return drawBackdrop(
        backdrop = resolvedBackdrop,
        shape = { CircleShape },
        effects = {
            lens(
                refractionHeight = LensRefractionHeight.toPx(),
                refractionAmount = LensRefractionAmount.toPx(),
                chromaticAberration = true,
            )
        },
        highlight = { Highlight.Default },
        onDrawSurface = { drawRect(lensTint) },
    )
}
