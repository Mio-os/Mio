package com.mine.minechat.core.designsystem.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.mine.minechat.core.designsystem.theme.Dimens
import kotlinx.coroutines.delay

// 绿条自动消失计时 3 秒；红条不自动消失——报错要读完（见 shouldAutoDismiss）
private const val snackbarDurationMillis = 3_000L

// 收起态最多 3 行，超出才出「详情」；展开后限高 + 内部滚动
internal const val SnackbarCollapsedMaxLines = 3

// 进出场动画：短促淡入淡出 + 沿放置方向滑入滑出
private const val snackbarAnimMillis = 150

// 提示条放置位置：Top = 全项目唯一宿主（app 根层，自带 safeDrawing 避让）；
// Bottom = 独立窗口层（ModalBottomSheet/Dialog）内自挂的临时宿主
enum class AppSnackbarPlacement { Top, Bottom }

// 提示语义类型：Success 绿 = 成功，Error 红 = 报错，无中性档
enum class AppSnackbarType { Success, Error }

// 单条提示：每次 show 产生新实例（固定/展开两态不跨条继承）
class AppSnackbarEntry internal constructor(
    val message: String,
    val type: AppSnackbarType,
    internal val token: Long,
) {
    // 已固定：只有叉号能关，且不被新提示顶掉
    var pinned: Boolean by mutableStateOf(false)
        internal set

    // 已展开全文（收起态折叠 3 行 + 「详情」）
    var expanded: Boolean by mutableStateOf(false)
        internal set
}

// 存活策略：绿条 3 秒自消；红条与固定条不自消，留到用户点叉
internal fun AppSnackbarEntry.shouldAutoDismiss(): Boolean =
    type == AppSnackbarType.Success && !pinned && !expanded

// 提示条状态持有器：抢占式（新 show 顶掉上一条）；唯一例外 = 已固定的条，新提示排队补显
@Stable
class AppSnackbarState {

    // 当前应显示的条目；null = 无提示
    var current: AppSnackbarEntry? by mutableStateOf(null)
        private set

    // 固定条占槽时排队的新提示（只留最新一条）
    var queued: AppSnackbarEntry? by mutableStateOf(null)
        private set

    private var nextToken = 0L

    // 发一条提示：默认立即接管提示条；当前条已固定时改为排队
    fun show(message: String, type: AppSnackbarType = AppSnackbarType.Success) {
        val next = AppSnackbarEntry(message, type, nextToken++)
        if (current?.pinned == true) {
            queued = next
        } else {
            current = next
            queued = null
        }
    }

    // 点按条身：固定当前条（幂等），固定后不自动消失、不被顶掉
    fun pin() {
        current?.pinned = true
    }

    // 详情 / 收起：切换展开态；展开即固定
    fun toggleExpanded() {
        val entry = current ?: return
        entry.expanded = !entry.expanded
        if (entry.expanded) entry.pinned = true
    }

    // 收起当前提示；若有排队提示则立即补显
    fun dismiss() {
        current = null
        val next = queued
        if (next != null) {
            queued = null
            current = next
        }
    }
}

// 全局提示条状态通道：app 根层 provide 全进程唯一实例；缺省 null 时由 rememberAppSnackbarState 兜底本地 remember
val LocalAppSnackbarState: ProvidableCompositionLocal<AppSnackbarState?> =
    staticCompositionLocalOf { null }

// 取提示条状态：根层有全局提供就用全局份，否则就地 remember 本地态（@Preview / 独立窗口层）
@Composable
fun rememberAppSnackbarState(): AppSnackbarState =
    LocalAppSnackbarState.current ?: remember { AppSnackbarState() }

// 全项目统一提示条宿主（替代 M3 SnackbarHost）：抢占式、绿条 3 秒/红条留叉、满宽横条左对齐、
// 语义双色、右上角手动关闭、超长折叠 + 点条身固定；[placement] 决定顶/底放置与滑入方向
@Composable
fun AppSnackbarHost(
    state: AppSnackbarState,
    modifier: Modifier = Modifier,
    placement: AppSnackbarPlacement = AppSnackbarPlacement.Bottom,
    glassBlur: Boolean = false,
) {
    val entry = state.current
    // 记住最近一条：退场动画期间仍有文案可画；新条到达则同帧换字
    var retained by remember { mutableStateOf(entry) }
    if (entry != null) retained = entry

    LaunchedEffect(entry, entry?.pinned, entry?.expanded) {
        val shown = entry ?: return@LaunchedEffect
        if (!shown.shouldAutoDismiss()) return@LaunchedEffect
        delay(snackbarDurationMillis)
        state.dismiss()
    }

    val top = placement == AppSnackbarPlacement.Top
    Box(
        modifier = modifier
            .fillMaxWidth()
            // 顶部放置避让系统栏/刘海/挖孔（读 safeDrawing 实值）；底部放置由弹层自带安全区，不重复避让
            .then(
                if (top) {
                    Modifier.windowInsetsPadding(
                        WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                    )
                } else {
                    Modifier
                },
            ),
        contentAlignment = if (top) Alignment.TopCenter else Alignment.BottomCenter,
    ) {
        AnimatedVisibility(
            visible = entry != null,
            enter = fadeIn(tween(snackbarAnimMillis)) +
                slideInVertically(tween(snackbarAnimMillis)) { if (top) -it else it },
            exit = fadeOut(tween(snackbarAnimMillis)) +
                slideOutVertically(tween(snackbarAnimMillis)) { if (top) -it else it },
        ) {
            AppSnackbarContent(
                message = retained?.message.orEmpty(),
                type = retained?.type ?: AppSnackbarType.Success,
                glassBlur = glassBlur,
                pinned = retained?.pinned == true,
                expanded = retained?.expanded == true,
                onPin = state::pin,
                onToggleExpanded = state::toggleExpanded,
                onDismiss = state::dismiss,
                modifier = Modifier
                    .padding(Dimens.snackbarOuterMargin)
                    .widthIn(max = Dimens.snackbarMaxWidth)
                    .fillMaxWidth(),
            )
        }
    }
}
