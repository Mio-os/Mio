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

// 自动消失计时：3 秒（产品定值；M3 SnackbarHost 只有 Short=4s / Long=10s 两档死值，不可传入任意时长）
private const val snackbarDurationMillis = 3_000L

// 进出场动画：短促淡入淡出 + 沿放置方向滑入滑出（Top 从顶滑下 / Bottom 从底滑上；
// 2026-10-02 替代原 0.92 缩放——原地缩放是 Toast 语言，方向滑动才是 Snackbar 语言）
private const val snackbarAnimMillis = 150

/**
 * 提示条放置位置（2026-10-26 全局单宿主化后只剩两种合法用法）：
 * - [Top]：**全项目唯一宿主**——挂在 app 根层（`AppSnackbarRoot`，MainActivity 的 `setContent` 内、
 *   导航容器之外），参照系 = Activity 根盒顶边（= 整个窗口），并自带
 *   `safeDrawing(Top + Horizontal)` inset 自适应（读系统值，不写常量）；
 * - [Bottom]：**只给独立窗口层用**（`ModalBottomSheet`/Dialog 内的临时宿主，如 netcapture 详情弹层）——
 *   那种场合屏幕级宿主会被窗口层盖住，必须在层内自挂一个本地 state（`remember { AppSnackbarState() }`），
 *   参照系 = 该弹层自己的盒子底边。
 */
enum class AppSnackbarPlacement { Top, Bottom }

/** 提示语义类型：只两色（对标 rikkahub/Sonner richColors 的克制版）——[Success] 绿 = 成功/操作完成，[Error] 红 = 报错/失败。无中性档（旧 Notice 全归绿，2026-10-18）。 */
enum class AppSnackbarType { Success, Error }

/**
 * 单条提示：消息 + 语义类型 + 自增 token。每次 [AppSnackbarState.show] 都产生新实例（引用即身份），
 * 连续两条相同文案也不会被结构化相等去重，照常顶掉旧条并重新计时。
 */
class AppSnackbarEntry internal constructor(
    val message: String,
    val type: AppSnackbarType,
    internal val token: Long,
)

/**
 * 提示条状态持有器：只保留「当前这一条」——抢占式。
 * 新 show() 直接覆盖旧值，上一条无论显示中还是退场动画中都立即被顶掉；
 * 不像 M3 SnackbarHostState 用 mutex 串行排队（5 条提示会逐条播完 = 20 秒）。
 */
@Stable
class AppSnackbarState {

    /** 当前应显示的条目；null = 无提示。 */
    var current: AppSnackbarEntry? by mutableStateOf(null)
        private set

    private var nextToken = 0L

    /** 发一条提示：立即接管提示条并重新计时 3 秒；连发时只有最后一条生效。 */
    fun show(message: String, type: AppSnackbarType = AppSnackbarType.Success) {
        current = AppSnackbarEntry(message, type, nextToken++)
    }

    /** 收起当前提示（host 计时到点调用；外部也可手动收起）。 */
    fun dismiss() {
        current = null
    }
}

/**
 * 全局提示条状态通道（2026-10-26 全局单宿主化，口径对拍 rikkahub `LocalToaster`）：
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
 * **宿主只有一处**（2026-10-26 全局单宿主化，口径对拍 rikkahub `Toaster`）：app 根层 `AppSnackbarRoot`
 * 以 [AppSnackbarPlacement.Top] 挂在导航容器之外 ⇒ 换页/进详情/开抽屉都不重挂，
 * 参照系恒为「Activity 根盒顶边（= 整个窗口）」，并自带 `safeDrawing` inset 自适应。
 * 独立窗口层（`ModalBottomSheet`/Dialog）内另有一种用法：本地 state + [AppSnackbarPlacement.Bottom]，
 * 参照系 = 弹层自己的盒子底边（屏幕级宿主会被窗口层盖住，见 netcapture 详情弹层）。
 * 与 M3 版的差异：
 * - 抢占式：新提示到达上一条立即消失（[AppSnackbarState] 只存当前一条，不排队）；
 * - 计时 3 秒：M3 只有 Short=4s / Long=10s / Indefinite 三档死值，任意时长必须自建计时器；
 * - 形态是**满宽横条 + 文字左对齐**（外边距 [Dimens.snackbarOuterMargin]、总宽封顶 [Dimens.snackbarMaxWidth]），
 *   不是居中随内容撑宽的小气泡；[placement] 决定顶/底放置与滑入方向；
 * - **语义双色**（2026-10-18，方案 D7 修订；值结构对拍 Sonner 0.4.0 richColors）：[AppSnackbarType.Success] 绿 /
 *   [AppSnackbarType.Error] 红——底 = ExtendColors 档1（浅=粉彩近纸 / 暗=语义染黑）作噪点宿主 + 档2 同系描边 +
 *   3dp 投影，字色 = 语义饱和档（浅深字 / 暗亮字，明暗镜像自动成对）；恒 MineSolid 语义槽（玻璃线退出 snackbar，
 *   语义色是信息不是装饰，不随玻璃闸变脸）；[glassBlur] 仅决定读哪个风格包（未来 styleId 化时随全局换）；
 * - **手动关闭**（2026-10-18，对拍 Sonner showCloseButton）：右上角圆叉（20dp 圆 + 1dp 同系描边 + 语义色 X），
 *   文字左对齐右侧留白区恒显；点按即 [AppSnackbarState.dismiss]，走既有 150ms 退场动画（长报错文案 3 秒读不完的刚需）。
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

    LaunchedEffect(entry) {
        if (entry != null) {
            delay(snackbarDurationMillis)
            state.dismiss()
        }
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
                onDismiss = state::dismiss,
                modifier = Modifier
                    .padding(Dimens.snackbarOuterMargin)
                    .widthIn(max = Dimens.snackbarMaxWidth)
                    .fillMaxWidth(),
            )
        }
    }
}
