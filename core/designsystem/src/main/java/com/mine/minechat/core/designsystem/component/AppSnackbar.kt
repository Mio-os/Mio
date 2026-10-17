package com.mine.minechat.core.designsystem.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.R
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.extendColors
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.core.designsystem.theme.style.surfaceStylePack
import kotlinx.coroutines.delay

// 自动消失计时：3 秒（产品定值；M3 SnackbarHost 只有 Short=4s / Long=10s 两档死值，不可传入任意时长）
private const val snackbarDurationMillis = 3_000L

// 进出场动画：短促淡入淡出 + 沿放置方向滑入滑出（Top 从顶滑下 / Bottom 从底滑上；
// 2026-10-02 替代原 0.92 缩放——原地缩放是 Toast 语言，方向滑动才是 Snackbar 语言）
private const val snackbarAnimMillis = 150

/** 提示条放置位置：chat 页走 [Top]（内容区顶部 overlay，键盘免疫 + 不挡视线焦点），列表页走 [Bottom]（M3 惯例，落 Scaffold snackbarHost 槽）。 */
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

@Composable
fun rememberAppSnackbarState(): AppSnackbarState = remember { AppSnackbarState() }

/**
 * 全项目统一的提示条宿主（替代 M3 SnackbarHost；chat 报错 + preset/worldbook/regex/logcat/netcapture/workenv 共用）。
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
        modifier = modifier.fillMaxWidth(),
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

/**
 * 提示条本体：满宽横条（宽度由宿主 modifier 给足），文字左对齐 bodyLarge。
 * 走表面风格层语义双槽（theme/style snackbarSuccess/snackbarError），值结构对拍 Sonner 0.4.0 richColors
 * （ToastColors 三件套）：底 = ExtendColors 档1（浅=粉彩近纸 / 暗=语义染黑，明暗镜像自动成对）作噪点宿主 +
 * 档2 同系描边 + [Dimens.snackbarElevation] 投影（由 Modifier.surface 装配）；字色 = 语义饱和档（组件直读
 * [MaterialTheme.extendColors]，Tag 同例）：绿 green7 / 红 red6——同档号通吃明暗，槽恒 MineSolid（玻璃线退出），
 * [glassBlur] 只选风格包。整条不再加 error 左竖条（底色已分级语义）。
 */
@Composable
private fun AppSnackbarContent(
    message: String,
    type: AppSnackbarType,
    glassBlur: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val pack = surfaceStylePack(glassBlur)
    val style = when (type) {
        AppSnackbarType.Success -> pack.snackbarSuccess
        AppSnackbarType.Error -> pack.snackbarError
    }
    // 字色：语义饱和档（明暗镜像自动取对值——浅=深字压粉彩底、暗=亮字压染黑底，对齐 Sonner #008A2E/#E60000 ↔ #59F3A6/#FF9EA1 区间）
    val contentColor = when (type) {
        AppSnackbarType.Success -> MaterialTheme.extendColors.green7
        AppSnackbarType.Error -> MaterialTheme.extendColors.red6
    }
    val shape = RoundedCornerShape(Dimens.snackbarCornerRadius)
    Surface(
        modifier = modifier.surface(style, shape),
        shape = shape,
        // Surface 只做壳；填充/描边/投影全由 Modifier.surface 装配（噪点底 + 语义字色）
        color = Color.Transparent,
        contentColor = contentColor,
    ) {
        // 右上角圆叉（对拍 Sonner showCloseButton；文字左对齐右侧留白区，长文案右侧避让 36dp）
        Row(verticalAlignment = Alignment.Top) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier
                    .weight(1f)
                    .padding(
                        start = Dimens.snackbarTextHPadding,
                        end = Dimens.snackbarTextEndReserve,
                        top = Dimens.snackbarTextVPadding,
                        bottom = Dimens.snackbarTextVPadding,
                    ),
            )
            SnackbarCloseButton(
                onClick = onDismiss,
                tint = contentColor,
                borderColor = style.stroke?.color ?: contentColor,
                modifier = Modifier.padding(
                    top = Dimens.snackbarCloseTopPadding,
                    end = Dimens.snackbarCloseEndPadding,
                ),
            )
        }
    }
}

/**
 * 提示条右上角关闭钮（对拍 Sonner `ToastCloseButton` 值结构：圆 + 描边 + tint 图标 + 角位偏移）：
 * [Dimens.snackbarCloseSize] 圆 + 1dp 同系描边（取条子 [borderColor]）+ [AppIcons.Close]（tint = 语义字色）。
 * 无涟漪（涟漪会跟噪点底打架）；点按即收条，走宿主既有 150ms 退场动画。
 */
@Composable
private fun SnackbarCloseButton(
    onClick: () -> Unit,
    tint: Color,
    borderColor: Color,
    modifier: Modifier = Modifier,
) {
    val description = stringResource(R.string.common_close)
    Box(
        modifier = modifier
            .size(Dimens.snackbarCloseSize)
            .clip(CircleShape)
            .border(Dimens.snackbarGlassBorderWidth, borderColor, CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = AppIcons.Close,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(Dimens.snackbarCloseIconSize),
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun AppSnackbarHostPreview() {
    MineChatTheme {
        // 预填一条（show 非挂起，可在 remember 初始化时调用），静态预览即可见
        val state = remember { AppSnackbarState().apply { show("导入成功") } }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(Dimens.spacingL),
            contentAlignment = Alignment.BottomCenter,
        ) {
            AppSnackbarHost(state)
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun AppSnackbarErrorTopPreview() {
    MineChatTheme {
        val state = remember {
            AppSnackbarState().apply { show("网络连接超时，请检查后重试", AppSnackbarType.Error) }
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(Dimens.spacingL),
            contentAlignment = Alignment.TopCenter,
        ) {
            AppSnackbarHost(state, placement = AppSnackbarPlacement.Top)
        }
    }
}
