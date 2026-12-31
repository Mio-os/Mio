package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntOffset
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit

// 锚点浮层状态：唯一开合源。「点一次开 / 再点一次收」的语义住在这里，不散落在各页 onClick。
@Stable
class AppPopoverState private constructor(initialExpanded: Boolean) {
    var expanded by mutableStateOf(initialExpanded)
        private set

    /** 取反：开着就关，关着就开（触发点唯一正确写法）。 */
    fun toggle() {
        expanded = !expanded
    }

    /** 显式开（长按/手势类触发用：没有「再按一次」的对偶动作）。 */
    fun open() {
        expanded = true
    }

    /** 显式关（选中条目、点外部、返回键共用一条出口）。 */
    fun dismiss() {
        expanded = false
    }

    companion object {
        val Saver: Saver<AppPopoverState, Boolean> = Saver(
            save = { it.expanded },
            restore = { AppPopoverState(it) },
        )

        internal fun create(initialExpanded: Boolean = false) = AppPopoverState(initialExpanded)
    }
}

// 记住一个浮层开合状态（跨旋转保留，与 rememberSaveable 口径一致）。
@Composable
fun rememberAppPopoverState(initiallyExpanded: Boolean = false): AppPopoverState =
    rememberSaveable(saver = AppPopoverState.Saver) {
        AppPopoverState.create(initiallyExpanded)
    }

// 单锚点形态（绝大多数）：触发点 onClick = state::toggle，浮层 expanded = state.expanded。
@Composable
fun AppPopover(
    state: AppPopoverState,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    AppPopover(expanded = state.expanded, onDismiss = state::dismiss, modifier = modifier, content = content)
}

// 派生状态形态唯一 A 类门面（派发至 StylePack.compositeRenderer.AppPopover）。
@Composable
fun AppPopover(
    expanded: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    LocalMioStyleKit.current.compositeRenderer.AppPopover(
        expanded = expanded,
        onDismiss = onDismiss,
        modifier = modifier,
        content = content,
    )
}

// 锚点直挂浮窗形态（如长按预览统计明细）：关闭态零分配，展开态绑定父锚点完整尺寸并派发至 compositeRenderer.AppPopover。
@Composable
fun BoxScope.AppPopover(
    expanded: Boolean,
    onDismiss: () -> Unit,
    alignment: Alignment,
    offset: IntOffset = IntOffset.Zero,
    modifier: Modifier = Modifier,
    interceptOutsideTouch: Boolean = true,
    content: @Composable () -> Unit,
) {
    if (!expanded) return
    LocalMioStyleKit.current.compositeRenderer.AppPopover(
        expanded = true,
        onDismiss = onDismiss,
        modifier = Modifier.matchParentSize().then(modifier),
        alignment = alignment,
        offset = offset,
        interceptOutsideTouch = interceptOutsideTouch,
        content = { content() },
    )
}
