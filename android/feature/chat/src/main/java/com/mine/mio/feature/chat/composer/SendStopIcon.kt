package com.mine.mio.feature.chat.composer

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.mioTween
import kotlinx.coroutines.launch
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.mioIcons

// 发送/停止图标切换动画时长（毫秒）
private const val SendStopIconAnimMs = 350
// 预览容器边长（图标本体尺寸走 MaterialTheme.mioIcons.md）
private val sendStopPreviewSize = 48.dp

// 发送（箭头）↔ 停止（方框）图标：随 generating 切换，旧图标旋转渐隐 + 新图标反向旋转实体化。
// 两个 Icon 叠放同一 Box 各自独立 alpha/rotation；无障碍描述由外层按钮提供，内层置空。
@Composable
internal fun SendStopIcon(
    generating: Boolean,
    modifier: Modifier = Modifier,
) {
    // 两组独立的透明度/旋转值：换档时旧图标转出去、新图标转进来
    val sendAlpha = remember { Animatable(if (generating) 0f else 1f) }
    val sendRotation = remember { Animatable(0f) }
    val stopAlpha = remember { Animatable(if (generating) 1f else 0f) }
    val stopRotation = remember { Animatable(0f) }

    // 首次组合不播动画，只在 [generating] 真正变化时才切换
    val animSpec = mioTween<Float>(SendStopIconAnimMs)
    var initialized by remember { mutableStateOf(false) }
    LaunchedEffect(generating) {
        if (initialized) {
            if (generating) {
                // 生成中：停止方块转进来、发送箭头转出去
                launch { stopRotation.snapTo(-90f); stopRotation.animateTo(0f, animSpec) }
                launch { stopAlpha.animateTo(1f, animSpec) }
                launch { sendRotation.animateTo(90f, animSpec) }
                launch { sendAlpha.animateTo(0f, animSpec) }
            } else {
                // 空闲：发送箭头转进来、停止方块转出去
                launch { sendRotation.snapTo(-90f); sendRotation.animateTo(0f, animSpec) }
                launch { sendAlpha.animateTo(1f, animSpec) }
                launch { stopRotation.animateTo(90f, animSpec) }
                launch { stopAlpha.animateTo(0f, animSpec) }
            }
        }
        initialized = true
    }

    val iconPack = LocalMioIconPack.current
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Icon(
            imageVector = iconPack.resolve(MioIconKey.Stop),
            contentDescription = null,
            modifier = Modifier
                .size(MaterialTheme.mioIcons.md)
                .graphicsLayer {
                    rotationZ = stopRotation.value
                    alpha = stopAlpha.value
                },
        )
        Icon(
            imageVector = iconPack.resolve(MioIconKey.Send),
            contentDescription = null,
            modifier = Modifier
                .size(MaterialTheme.mioIcons.md)
                .graphicsLayer {
                    rotationZ = sendRotation.value
                    alpha = sendAlpha.value
                },
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun SendStopIconPreview() {
    MioTheme {
        Box(Modifier.size(sendStopPreviewSize)) {
            SendStopIcon(generating = false)
        }
    }
}
