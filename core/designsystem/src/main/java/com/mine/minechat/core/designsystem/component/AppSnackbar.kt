package com.mine.minechat.core.designsystem.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.glassBorderColor
import com.mine.minechat.core.designsystem.theme.glassHazeStyle
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.hazeBlur
import kotlinx.coroutines.delay

// 自动消失计时：3 秒（产品定值；M3 SnackbarHost 只有 Short=4s / Long=10s 两档死值，不可传入任意时长）
private const val snackbarDurationMillis = 3_000L

// 进出场动画：短促淡入淡出 + 沿放置方向滑入滑出（Top 从顶滑下 / Bottom 从底滑上；
// 2026-10-02 替代原 0.92 缩放——原地缩放是 Toast 语言，方向滑动才是 Snackbar 语言）
private const val snackbarAnimMillis = 150

/** 提示条放置位置：chat 页走 [Top]（内容区顶部 overlay，键盘免疫 + 不挡视线焦点），列表页走 [Bottom]（M3 惯例，落 Scaffold snackbarHost 槽）。 */
enum class AppSnackbarPlacement { Top, Bottom }

/** 提示语义类型：[Notice] 轻提示中性样式；[Error] 报错加 error 色左竖条（克制表意，不整条染红）。 */
enum class AppSnackbarType { Notice, Error }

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
    fun show(message: String, type: AppSnackbarType = AppSnackbarType.Notice) {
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
 * 全项目统一的提示条宿主（替代 M3 SnackbarHost；chat 报错/轻提示 + preset 导出失败等五 feature 共用）。
 * 与 M3 版的差异：
 * - 抢占式：新提示到达上一条立即消失（[AppSnackbarState] 只存当前一条，不排队）；
 * - 计时 3 秒：M3 只有 Short=4s / Long=10s / Indefinite 三档死值，任意时长必须自建计时器；
 * - 形态是**满宽横条 + 文字左对齐**（外边距 [Dimens.snackbarOuterMargin]、总宽封顶 [Dimens.snackbarMaxWidth]），
 *   不是居中随内容撑宽的小气泡；实底 inverseSurface/inverseOnSurface 反色槽（M3 规范用色，
 *   替代旧的 primaryContainer 主题色大块），[placement] 决定顶/底放置与滑入方向；
 * - 玻璃双路线：[glassBlur] + [hazeState]（采样源，仅 chat 页有）都到位才走毛玻璃
 *   （theme/glassHazeStyle 配方 + 发丝描边 + 无阴影），否则实底 + 投影——全局「毛玻璃效果」一闸联动。
 */
@Composable
fun AppSnackbarHost(
    state: AppSnackbarState,
    modifier: Modifier = Modifier,
    placement: AppSnackbarPlacement = AppSnackbarPlacement.Bottom,
    glassBlur: Boolean = false,
    hazeState: HazeState? = null,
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
                type = retained?.type ?: AppSnackbarType.Notice,
                glassBlur = glassBlur,
                hazeState = hazeState,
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
 * 实底 = inverseSurface 反色 + [Dimens.snackbarElevation] 投影；玻璃 = 透明底 + hazeBlur（tint 仍取
 * inverseSurface，与「关玻璃时的底色槽」同槽对齐气泡配方惯例）+ 发丝描边、**无阴影**。
 * [AppSnackbarType.Error] 在首缘加一条 error 色竖条（整高贴边，圆角由 Surface clip 收口）。
 */
@Composable
private fun AppSnackbarContent(
    message: String,
    type: AppSnackbarType,
    glassBlur: Boolean,
    hazeState: HazeState?,
    modifier: Modifier = Modifier,
) {
    val baseColor = MaterialTheme.colorScheme.inverseSurface
    val shape = RoundedCornerShape(Dimens.snackbarCornerRadius)
    val useGlass = glassBlur && hazeState != null
    Surface(
        modifier = modifier.then(
            // 毛玻璃：先 clip 圆角再 hazeBlur——hazeBlur 画矩形不认 shape，必须先裁圆角（同气泡侧）
            if (useGlass) Modifier
                .clip(shape)
                .hazeBlur(HazeInput.Sources(hazeState), glassHazeStyle(baseColor, Dimens.snackbarBlurRadius))
                .border(Dimens.snackbarGlassBorderWidth, glassBorderColor(), shape)
            else Modifier
        ),
        shape = shape,
        color = if (useGlass) Color.Transparent else baseColor,
        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        shadowElevation = if (useGlass) 0.dp else Dimens.snackbarElevation,
    ) {
        // IntrinsicSize.Min：Error 竖条按整行实高拉伸（fillMaxHeight 在固有高度下取得行高）
        Row(Modifier.height(IntrinsicSize.Min)) {
            if (type == AppSnackbarType.Error) {
                Box(
                    Modifier
                        .fillMaxHeight()
                        .width(Dimens.snackbarErrorBarWidth)
                        .background(MaterialTheme.colorScheme.error),
                )
            }
            Text(
                text = message,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(
                    horizontal = Dimens.snackbarTextHPadding,
                    vertical = Dimens.snackbarTextVPadding,
                ),
            )
        }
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
