package com.mine.mio.core.contentui.component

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

// 揭示容器：满尺寸测一次 + 高度插值 + clipToBounds 裁剪，展开/收起共用。
@Composable
fun ContentReveal(
    visible: Boolean,
    releaseWhenClosed: Boolean = false,
    content: @Composable () -> Unit,
) {
    val progressState = animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow,
            visibilityThreshold = 0.001f,
        ),
        visibilityThreshold = 0.001f,
        label = "revealBox",
    )
    var everComposed by remember { mutableStateOf(false) }
    if (!releaseWhenClosed && visible) everComposed = true
    val closing by remember { derivedStateOf { progressState.value > 0f } }
    val settledOpen by remember(visible) { derivedStateOf { visible && progressState.value == 1f } }
    val holder = if (releaseWhenClosed) rememberSaveableStateHolder() else null
    if (visible || (if (releaseWhenClosed) closing else everComposed)) {
        Box(
            Modifier
                .then(if (settledOpen) Modifier else Modifier.clipToBounds())
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints)
                    val p = progressState.value
                    val h = if (visible && p == 1f) placeable.height else (placeable.height * p).roundToInt()
                    // 顶边钉死：展开从首行起揭示（阅读序）
                    layout(placeable.width, h) { placeable.place(0, 0) }
                },
        ) {
            if (holder != null) holder.SaveableStateProvider("details", content)
            else content()
        }
    }
}
