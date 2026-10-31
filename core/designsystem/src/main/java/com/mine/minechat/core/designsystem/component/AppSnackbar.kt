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

// 绿条自动消失计时：3 秒（产品定值；M3 SnackbarHost 只有 Short=4s / Long=10s 两档死值，不可传入任意时长）。
// 红条不自动消失——报错是信息不是装饰，3 秒读不完（2026-10-31 用户拍板，见 shouldAutoDismiss）
private const val snackbarDurationMillis = 3_000L

// 收起态最多 3 行，超出才出「详情」；展开后限高 + 内部滚动（值见 Dimens.snackbarExpandedMaxHeight）
internal const val SnackbarCollapsedMaxLines = 3

// 进出场动画：短促淡入淡出 + 沿放置方向滑入滑出（Top 从顶滑下 / Bottom 从底滑上；
// 替代原 0.92 缩放——原地缩放是 Toast 语言，方向滑动才是 Snackbar 语言）
private const val snackbarAnimMillis = 150

/**
 * 提示条放置位置：
 * - [Top]：**全项目唯一宿主**——挂在 app 根层（`AppSnackbarRoot`，MainActivity 的 `setContent` 内、
 *   导航容器之外），参照系 = Activity 根盒顶边（= 整个窗口），并自带
 *   `safeDrawing(Top + Horizontal)` inset 自适应（读系统值，不写常量）；
 * - [Bottom]：**只给独立窗口层用**（`ModalBottomSheet`/Dialog 内的临时宿主，如 netcapture 详情弹层）——
 *   那种场合屏幕级宿主会被窗口层盖住，必须在层内自挂一个本地 state（`remember { AppSnackbarState() }`），
 *   参照系 = 该弹层自己的盒子底边。
 */
enum class AppSnackbarPlacement { Top, Bottom }

/** 提示语义类型：只两色（对标 rikkahub/Sonner richColors 的克制版）——[Success] 绿 = 成功/操作完成，[Error] 红 = 报错/失败。无中性档。 */
enum class AppSnackbarType { Success, Error }

/**
 * 单条提示：消息 + 语义类型 + 自增 token；再带两个**用户态**（固定 / 展开）。
 *
 * - [pinned]：用户点按条身 ⇒ 固定在屏上。固定条**不自动消失**、**不被后续提示顶掉**
 *   （新提示进 [AppSnackbarState.queued] 排队，关掉固定条后补显），只有叉号能关。
 * - [expanded]：内容超 [SnackbarCollapsedMaxLines] 行时的「详情」态；展开**同时自动固定**
 *   （展开着读全文时被 3 秒计时带走 = 原痛点复现，故禁止）。
 *
 * 每次 [AppSnackbarState.show] 都产生新实例（引用即身份），连续两条相同文案不会被结构化相等去重，
 * 新实例的两态恒为 false——固定/展开天然不跨条继承。
 */
class AppSnackbarEntry internal constructor(
    val message: String,
    val type: AppSnackbarType,
    internal val token: Long,
) {
    /** 已固定：只有叉号能关，且不被新提示顶掉。 */
    var pinned: Boolean by mutableStateOf(false)
        internal set

    /** 已展开全文（收起态是折叠 3 行 + 「详情」）。 */
    var expanded: Boolean by mutableStateOf(false)
        internal set
}

/**
 * 存活策略（唯一判据，宿主只问它要不要计时）：
 * - 绿条（Success）3 秒自消；
 * - 红条（Error）**不自消**——长报错读不完是原痛点，红条一律留到用户点叉；
 * - 固定条（不论颜色）不自消。
 */
internal fun AppSnackbarEntry.shouldAutoDismiss(): Boolean =
    type == AppSnackbarType.Success && !pinned && !expanded

/**
 * 提示条状态持有器：当前一条 + 一个待显示槽（[queued]）。
 *
 * **抢占式**（对齐 rikkahub/Sonner 的克制口径）：新 show() 默认直接顶掉上一条，不排队——
 * 5 条提示逐条播完的 20 秒是最差体验。**唯一例外 = 已固定的条**：它是用户亲手钉住的信息资产，
 * 不许被任何新提示静默顶掉；此时新提示进 [queued]（只留最新一条），关掉固定条后补显。
 */
@Stable
class AppSnackbarState {

    /** 当前应显示的条目；null = 无提示。 */
    var current: AppSnackbarEntry? by mutableStateOf(null)
        private set

    /** 固定条占槽时排队的新提示（只留最新一条）；固定条关闭后自动补显。 */
    var queued: AppSnackbarEntry? by mutableStateOf(null)
        private set

    private var nextToken = 0L

    /** 发一条提示：默认立即接管提示条；当前条已固定时改为排队。 */
    fun show(message: String, type: AppSnackbarType = AppSnackbarType.Success) {
        val next = AppSnackbarEntry(message, type, nextToken++)
        if (current?.pinned == true) {
            queued = next
        } else {
            current = next
            queued = null
        }
    }

    /** 点按条身：固定当前条（幂等）。固定后不自动消失、不被顶掉。 */
    fun pin() {
        current?.pinned = true
    }

    /** 详情 / 收起：切换展开态；展开即固定（展开着读全文时禁止被计时带走）。 */
    fun toggleExpanded() {
        val entry = current ?: return
        entry.expanded = !entry.expanded
        if (entry.expanded) entry.pinned = true
    }

    /** 收起当前提示（叉号 / 计时到点）；若有排队提示则立即补显。 */
    fun dismiss() {
        current = null
        val next = queued
        if (next != null) {
            queued = null
            current = next
        }
    }
}

/**
 * 全局提示条状态通道：
 * app 根层 `AppSnackbarRoot` provide 一份**全进程唯一**的 [AppSnackbarState]，
 * 页面/VM 回吐文案时照常 `rememberAppSnackbarState().show(...)` 即可，**不再每页挂宿主**。
 * 缺省 null = 没有根层提供（`@Preview`、独立窗口层内的本地宿主）→ 由 [rememberAppSnackbarState] 兜底本地 remember。
 */
val LocalAppSnackbarState: ProvidableCompositionLocal<AppSnackbarState?> =
    staticCompositionLocalOf { null }

/**
 * 取提示条状态：根层有全局提供就用全局那份（所有页面共享同一个宿主），否则就地 remember 一份本地态。
 * 后者只发生在 `@Preview` 与独立窗口层内自挂宿主的场合——页面代码一律无需关心区别。
 */
@Composable
fun rememberAppSnackbarState(): AppSnackbarState =
    LocalAppSnackbarState.current ?: remember { AppSnackbarState() }

/**
 * 全项目统一的提示条宿主（替代 M3 SnackbarHost）。
 * **宿主只有一处**：app 根层 `AppSnackbarRoot`
 * 以 [AppSnackbarPlacement.Top] 挂在导航容器之外 ⇒ 换页/进详情/开抽屉都不重挂，
 * 参照系恒为「Activity 根盒顶边（= 整个窗口）」，并自带 `safeDrawing` inset 自适应。
 * 独立窗口层（`ModalBottomSheet`/Dialog）内另有一种用法：本地 state + [AppSnackbarPlacement.Bottom]，
 * 参照系 = 弹层自己的盒子底边（屏幕级宿主会被窗口层盖住，见 netcapture 详情弹层）。
 * 与 M3 版的差异：
 * - 抢占式：新提示到达上一条立即消失（唯一例外 = 用户已固定的条，见 [AppSnackbarState.queued]）；
 * - 计时**按语义分档**（[shouldAutoDismiss]）：绿条 3 秒自消、红条留到点叉；M3 只有 Short/Long/Indefinite 死值；
 * - 形态是**满宽横条 + 文字左对齐**（外边距 [Dimens.snackbarOuterMargin]、总宽封顶 [Dimens.snackbarMaxWidth]），
 *   不是居中随内容撑宽的小气泡；[placement] 决定顶/底放置与滑入方向；
 * - **语义双色**：[AppSnackbarType.Success] 绿 /
 *   [AppSnackbarType.Error] 红——底 = ExtendColors 档1（浅=粉彩近纸 / 暗=语义染黑）作噪点宿主 + 档2 同系描边 +
 *   3dp 投影，字色 = 语义饱和档（浅深字 / 暗亮字，明暗镜像自动成对）；恒 MineSolid 语义槽（玻璃线退出 snackbar，
 *   语义色是信息不是装饰，不随玻璃闸变脸）；[glassBlur] 仅决定读哪个风格包（未来 styleId 化时随全局换）；
 * - **手动关闭**：右上角圆叉（20dp 圆 + 1dp 同系描边 + 语义色 X），点按即 [AppSnackbarState.dismiss]；
 * - **折叠 / 固定**（2026-10-31）：正文超 [SnackbarCollapsedMaxLines] 行折叠并出右下角「详情」，
 *   展开限高可滚（[Dimens.snackbarExpandedMaxHeight]）；点条身即固定（[AppSnackbarState.pin]），
 *   固定态只有叉号能关、且不被新提示顶掉。展开/收起的高度变化由条内 `animateContentSize` 补间（ui-rules §3.9）。
 */
@Composable
fun AppSnackbarHost(
    state: AppSnackbarState,
    modifier: Modifier = Modifier,
    placement: AppSnackbarPlacement = AppSnackbarPlacement.Bottom,
    glassBlur: Boolean = false,
) {
    val entry = state.current
    // 记住最近一条：entry 归 null（计时到点）后，退场动画期间仍有文案可画；新条到达则同帧换字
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
            // 顶部放置 = 贴着有系统栏/刘海/挖孔的那一侧 ⇒ 避让量一律读系统 inset 实值
            // （`safeDrawing` 的 Top + 横向，rikkahub Toaster 同款口径；横屏时还顺手躲开侧边挖孔）。
            // 底部放置只服务独立窗口层内的临时宿主（弹层自带安全区处理），此处不重复避让。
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
