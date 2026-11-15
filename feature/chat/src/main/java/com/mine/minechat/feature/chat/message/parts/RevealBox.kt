package com.mine.minechat.feature.chat.message.parts

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import kotlin.math.roundToInt

// 揭示容器：满尺寸测一次 + 高度插值 + clipToBounds 裁剪，展开/收起共用；
// 流程详情在收起动画结束后释放子树，SaveableStateHolder 保留用户选择。
// 2026-11-08 用户 A/B 实验：外壳已零动画（BubbleParts 无 animateContentSize），
// 内容回旧弹簧（NoBouncy + MediumLow ≈300-400ms）观感对比；无外壳追尾，单层弹簧无空白。
@Composable
internal fun RevealBox(
    visible: Boolean,
    releaseWhenClosed: Boolean = false,
    content: @Composable () -> Unit,
) {
    val progress by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "revealBox",
    )
    var everComposed by remember { mutableStateOf(false) }
    if (!releaseWhenClosed && visible) everComposed = true
    val closing by remember { derivedStateOf { progress > 0f } }
    val holder = if (releaseWhenClosed) rememberSaveableStateHolder() else null
    if (visible || (if (releaseWhenClosed) closing else everComposed)) {
        Box(
            Modifier
                .clipToBounds()
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints)
                    val h = (placeable.height * progress).roundToInt()
                    // 顶边钉死：展开从首行起揭示（阅读序）
                    layout(placeable.width, h) { placeable.place(0, 0) }
                },
        ) {
            if (holder != null) holder.SaveableStateProvider("details", content)
            else content()
        }
    }
}
