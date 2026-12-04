package com.mine.mio.core.contentui.component

import com.mine.mio.core.contentui.component.LocalExpansionReadiness
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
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
// 手动展开只上报完整增量和停稳；是否脱离及补滚统一交给列表控制器。
@Composable
fun ContentReveal(
    visible: Boolean,
    releaseWhenClosed: Boolean = false,
    readiness: ExpansionReadiness? = null,
    onMeasured: (naturalHeight: Int, displayedHeight: Int, settled: Boolean) -> Unit = { _, _, _ -> },
    onCancel: () -> Unit = {},
    onHidden: () -> Unit = {},
    content: @Composable () -> Unit,
) {
    val progress by animateFloatAsState(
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
    val closing by remember { derivedStateOf { progress > 0f } }
    SideEffect {
        if (!visible) {
            onCancel()
            if (!closing) onHidden()
        }
    }
    val holder = if (releaseWhenClosed) rememberSaveableStateHolder() else null
    val ancestors = LocalExpansionReadiness.current
    val scopes = remember(ancestors, readiness) { if (readiness == null) ancestors else ancestors + readiness }
    if (visible || (if (releaseWhenClosed) closing else everComposed)) {
        val settledOpen = visible && progress == 1f
        Box(
            Modifier
                .then(if (settledOpen) Modifier else Modifier.clipToBounds())
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints)
                    val h = if (settledOpen) placeable.height else (placeable.height * progress).roundToInt()
                    if (!isLookingAhead) {
                        onMeasured(placeable.height, h, settledOpen)
                    }
                    // 顶边钉死：展开从首行起揭示（阅读序）
                    layout(placeable.width, h) { placeable.place(0, 0) }
                },
        ) {
            CompositionLocalProvider(LocalExpansionReadiness provides scopes) {
                if (holder != null) holder.SaveableStateProvider("details", content)
                else content()
            }
        }
    }
}
