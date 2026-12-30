package com.mine.mio.core.designsystem.component

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties

// 锚点浮层唯一收口件（规则权威 = `design/claude/ui-rules.md` §3.12「浮层语义」）：
// 一个 AppPopover 同时给出四件事，缺一件就会退化成「只开不收」或「点了收不掉」：
//   ① 开关语义：状态持有 `toggle()` —— 有就关、没有就开（触发点一律用 `state::toggle`，不写 `= true`）；
//   ② 无焦点：浮层本身一律 `PopupProperties(focusable = false)` —— 不抢窗口焦点、不收键盘、不断焦点链；
//   ③ 拦截层：开着时铺一层全屏透明 Popup 接住一切点按（点它 = 收）。这一层同时解决三件事：
//      · 二次点锚点 → 点击落在拦截层（锚点收不到），于是「再点一次 = 收」成立；
//      · 点外部 → 收，且**不穿透**到底层控件（不会顺手触发背后的行/气泡）；
//      · focusless 下 Popup 的 onDismissRequest 不触发（无焦点窗口收不到 ACTION_OUTSIDE），
//        外点关闭只能由拦截层负责 —— 这就是本件存在的根本原因；
//   ④ 返回键归属：开着时由本件注册 BackHandler（宿主不必记得补，否则返回会直接 pop 页面）。
//
// ⚠ 约束：content 里必须再嵌一个**独立窗口**的浮层（DropdownMenu / Popup）。拦截层盖全屏，
//   行内直挂的普通布局会被它吃掉点击 —— 内容层不是窗口就别往这里放。
// ⚠ 取舍：整段手势归拦截层窗口（点按与拖动都不落到背后）⇒ 浮层开着时底层不可滚也不能误触，
//   与 FocuslessScrimDialog 同口径；这是标准菜单语义，不是副作用。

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

// 派生状态形态（一行一浮层、共享一个「当前开哪张」的枚举时用）：开合由外部状态决定。
@Composable
fun AppPopover(
    expanded: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    // 前台资格对齐 MorphPopup：非栈顶页自动收口，不残留后台 BackHandler 或全屏拦截层。
    val isForeground = LocalNavForeground.current
    val currentDismiss by rememberUpdatedState(onDismiss)
    LaunchedEffect(expanded, isForeground) {
        if (expanded && !isForeground) currentDismiss()
    }
    // Popup 会在宿主布局生成零尺寸节点。收进同一个 Box，避免开合改变外层 Row 的子项间距。
    Box(modifier = modifier) {
        if (expanded && isForeground) {
            // Preview 没有返回键派发者时跳过注册。
            if (LocalOnBackPressedDispatcherOwner.current != null) {
                BackHandler(onBack = currentDismiss)
            }
            // 先挂拦截层，后挂内容中的菜单，保证菜单在拦截层之上。
            PopoverScrim(onDismiss = currentDismiss)
        }
        content()
    }
}

// 锚点直挂浮窗形态（如长按预览统计明细）：统一收口无焦点 Popup、前台资格守卫与返回键关闭，
// 业务层不再裸调 `androidx.compose.ui.window.Popup`。
// 绑定在锚点容器的 `BoxScope` 上并通过 `Modifier.matchParentSize()` 同步父锚点完整尺寸，
// 确保 `Popup(alignment, offset)` 基于真实锚点边界而非 0x0 容器计算偏移；关闭态零 Box/LaunchedEffect 分配。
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
    val isForeground = LocalNavForeground.current
    val currentDismiss by rememberUpdatedState(onDismiss)
    LaunchedEffect(isForeground) {
        if (!isForeground) currentDismiss()
    }
    if (!isForeground) return
    Box(modifier = Modifier.matchParentSize().then(modifier)) {
        if (LocalOnBackPressedDispatcherOwner.current != null) {
            BackHandler(onBack = currentDismiss)
        }
        if (interceptOutsideTouch) {
            PopoverScrim(onDismiss = currentDismiss)
        }
        Popup(
            alignment = alignment,
            offset = offset,
            properties = PopupProperties(focusable = false),
            onDismissRequest = currentDismiss,
            content = content,
        )
    }
}

// 全屏透明拦截层：无焦点，点按即收。窗口尺寸由 fillMaxSize 撑满（与 FocuslessScrimDialog 同构）。
@Composable
private fun PopoverScrim(onDismiss: () -> Unit) {
    Popup(
        properties = PopupProperties(
            focusable = false,
            // 无焦点窗口收不到 ACTION_OUTSIDE：外点关闭只走本层 clickable，关掉 Popup 自带的判定防双入口。
            dismissOnClickOutside = false,
            dismissOnBackPress = false,
        ),
        onDismissRequest = onDismiss,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
        )
    }
}