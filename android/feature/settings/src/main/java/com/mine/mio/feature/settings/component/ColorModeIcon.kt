package com.mine.mio.feature.settings.component

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.model.ColorMode
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.mioTween
import kotlinx.coroutines.launch

// 切换动画时长（毫秒）
private const val ColorModeIconAnimMs = 350

// 颜色模式图标：太阳 ↔ 月亮，随「实际主题明暗」变化做旋转渐隐切换
@Composable
internal fun ColorModeIcon(
    colorMode: ColorMode,
    modifier: Modifier = Modifier,
) {
    // 实际主题明暗判定
    val dark = when (colorMode) {
        ColorMode.Light -> false
        ColorMode.Dark -> true
        ColorMode.System -> isSystemInDarkTheme()
    }
    val tint = MaterialTheme.styleColors.colorScheme.primary

    // 两组独立的透明度/旋转值，换档时旧图标转出去、新图标转进来
    val moonAlpha = remember { Animatable(if (dark) 1f else 0f) }
    val moonRotation = remember { Animatable(0f) }
    val sunAlpha = remember { Animatable(if (dark) 0f else 1f) }
    val sunRotation = remember { Animatable(0f) }

    // 首次组合不播动画，只在「实际明暗」真正变化时才切换
    val animSpec = mioTween<Float>(ColorModeIconAnimMs)
    var initialized by remember { mutableStateOf(false) }
    LaunchedEffect(dark) {
        if (initialized) {
            if (dark) {
                // 切到深色：月亮转进来、太阳转出去
                launch { moonRotation.snapTo(-90f); moonRotation.animateTo(0f, animSpec) }
                launch { moonAlpha.animateTo(1f, animSpec) }
                launch { sunRotation.animateTo(90f, animSpec) }
                launch { sunAlpha.animateTo(0f, animSpec) }
            } else {
                // 切到浅色：太阳转进来、月亮转出去
                launch { sunRotation.snapTo(-90f); sunRotation.animateTo(0f, animSpec) }
                launch { sunAlpha.animateTo(1f, animSpec) }
                launch { moonRotation.animateTo(90f, animSpec) }
                launch { moonAlpha.animateTo(0f, animSpec) }
            }
        }
        initialized = true
    }

    val iconPack = LocalMioIconPack.current
    Box(modifier = modifier) {
        Icon(
            imageVector = iconPack.resolve(MioIconKey.Moon),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.graphicsLayer {
                rotationZ = moonRotation.value
                alpha = moonAlpha.value
            },
        )
        Icon(
            imageVector = iconPack.resolve(MioIconKey.Sun),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.graphicsLayer {
                rotationZ = sunRotation.value
                alpha = sunAlpha.value
            },
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun ColorModeIconPreview() {
    MioTheme(darkTheme = true) {
        ColorModeIcon(colorMode = ColorMode.Dark)
    }
}