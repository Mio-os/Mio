package com.mine.minechat.feature.settings.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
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
import com.mine.minechat.core.model.ColorMode
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import kotlinx.coroutines.launch

// 切换动画时长（毫秒）
private const val ColorModeIconAnimMs = 350

/**
 * 颜色模式图标：太阳（浅色）↔ 月亮（深色），随「实际主题明暗」动态切换。
 *
 * 切换动画：旧图标旋转渐隐 + 新图标反向旋转实体化（不是左右滑动）。
 * 触发条件是「实际明暗是否变化」（Light=浅色 / Dark=深色 / System=跟随系统），
 * 而非滑动方向——例如 System（系统为深色）↔ Dark 时实际仍是深色，图标保持月亮不切。
 */
@Composable
internal fun ColorModeIcon(
    colorMode: ColorMode,
    modifier: Modifier = Modifier,
) {
    // 实际主题明暗：与 MainActivity 判定主题明暗的逻辑完全一致
    val dark = when (colorMode) {
        ColorMode.Light -> false
        ColorMode.Dark -> true
        ColorMode.System -> isSystemInDarkTheme()
    }
    val tint = MaterialTheme.colorScheme.primary

    // 两组独立的透明度/旋转值，换档时旧图标转出去、新图标转进来
    val moonAlpha = remember { Animatable(if (dark) 1f else 0f) }
    val moonRotation = remember { Animatable(0f) }
    val sunAlpha = remember { Animatable(if (dark) 0f else 1f) }
    val sunRotation = remember { Animatable(0f) }

    // 首次组合不播动画，只在「实际明暗」真正变化时才切换
    var initialized by remember { mutableStateOf(false) }
    LaunchedEffect(dark) {
        if (initialized) {
            if (dark) {
                // 切到深色：月亮转进来、太阳转出去
                launch { moonRotation.snapTo(-90f); moonRotation.animateTo(0f, tween(ColorModeIconAnimMs)) }
                launch { moonAlpha.animateTo(1f, tween(ColorModeIconAnimMs)) }
                launch { sunRotation.animateTo(90f, tween(ColorModeIconAnimMs)) }
                launch { sunAlpha.animateTo(0f, tween(ColorModeIconAnimMs)) }
            } else {
                // 切到浅色：太阳转进来、月亮转出去
                launch { sunRotation.snapTo(-90f); sunRotation.animateTo(0f, tween(ColorModeIconAnimMs)) }
                launch { sunAlpha.animateTo(1f, tween(ColorModeIconAnimMs)) }
                launch { moonRotation.animateTo(90f, tween(ColorModeIconAnimMs)) }
                launch { moonAlpha.animateTo(0f, tween(ColorModeIconAnimMs)) }
            }
        }
        initialized = true
    }

    Box(modifier = modifier) {
        Icon(
            imageVector = AppIcons.Settings_Moon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.graphicsLayer {
                rotationZ = moonRotation.value
                alpha = moonAlpha.value
            },
        )
        Icon(
            imageVector = AppIcons.Settings_Sun,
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
    MineChatTheme(darkTheme = true) {
        ColorModeIcon(colorMode = ColorMode.Dark)
    }
}