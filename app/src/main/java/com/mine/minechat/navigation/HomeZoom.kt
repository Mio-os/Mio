package com.mine.minechat.navigation

import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import com.mine.minechat.core.designsystem.component.HomeZoomAnchor
import com.mine.minechat.core.designsystem.component.LocalHomeZoomAnchor

// —— 主页转场参数（2026-10-23 用户拍板：焦点缩放 → **Container Transform 同款**——
// 形状自胶囊矩形逐帧 morph 至全屏 + 新旧内容交叉淡化；参照 AOSP SystemUI `TransitionAnimator`
// 〔bounds+圆角逐帧 lerp、SRC 挖洞〕与 MDC `MaterialContainerTransform`〔drawable mask、分段
// 阈值交叉淡化〕，参照库拉于 D:\Mine。两页各自的「在场度」进度源与转场载体机制原样保留）——
internal const val HomeEnterMillis = 240   // 进 Home 时长（2026-10-24 用户令 360→240：按人眼感知折算——原 360 里约 69% 时长只是内容已到位后的边缘扩张）
internal const val HomeExitMillis = 200    // 回 Chat 时长（镜像回放；2026-10-24 用户令 300→200，维持进出 1.2 比例）
/** 形状内容淡入速度倍率（进场 40% 即全不透明——交叉淡化的「新页」侧）。 */
private const val HomeAlphaSpeed = 2.5f
/** 聊天页（旧内容侧）交叉淡化完成点：在场度低于此值即全透明。 */
private const val ChatFadeBelow = 0.4f
// 回退胶囊位形（锚点未上报时的兜底，对齐真实胶囊 128×32dp + 全圆角）
private val FallbackPillWidth = 128.dp
private val FallbackPillHeight = 32.dp
private const val FallbackPillCenterX = 0.5f   // 横向居中
private const val FallbackPillCenterY = 0.9f    // 靠底，胶囊大致位置

/** 回退胶囊矩形（锚点未上报时）：按 layer 尺寸与密度现算一个胶囊位形。 */
internal fun fallbackPillRect(layerWidth: Float, layerHeight: Float, density: Float): Rect {
    val cx = layerWidth * FallbackPillCenterX
    val cy = layerHeight * FallbackPillCenterY
    val hw = FallbackPillWidth.value * density / 2f
    val hh = FallbackPillHeight.value * density / 2f
    return Rect(cx - hw, cy - hh, cx + hw, cy + hh)
}

/**
 * 本页「在场度」（1 = 完全在场 / 0 = 完全离场）：取 nav3 为每个场景内容提供的子转场
 * （[LocalNavAnimatedContentScope]，NavDisplay.kt 逐内容注入），入场 `PreEnter→Visible` ⇒ 0→1、
 * 出场 `Visible→PostExit` ⇒ 1→0，**每页各持一根**。预测返回的 seek 会递归子转场
 * （Transition.kt `seekAnimations`）⇒ 手势进度直接驱动 morph。
 *
 * [millisFor] 按**导航方向**给时长，调用方各自映射；该值必须与 AppNavHost 所用载体
 * [NavTransitions.HomePush]/[HomePop] 的时长同值，转场时钟才与进度落在同一条时间轴上。
 */
@Composable
private fun pageVisibility(millisFor: (EnterExitState) -> Int): State<Float> {
    val transition = LocalNavAnimatedContentScope.current.transition
    return transition.animateFloat(
        transitionSpec = { tween(millisFor(targetState), easing = FastOutSlowInEasing) },
        label = "pageVisibility",
    ) { state -> if (state == EnterExitState.Visible) 1f else 0f }
}

/**
 * 主页在场度（**只在 chat ↔ home 这一对里演 morph**，由 app 壳的 `zoomNav` 闸门判定）：
 * 是 morph 对 ⇒ 进场（双击胶囊）= [HomeEnterMillis]，出场（点 + / 系统返回）= [HomeExitMillis]；
 * 不是（home 推/收设置子页）⇒ 恒 [fullVisibility]，home 作一张完全在场的普通页参与
 * [NavTransitions.Push] / [Pop] 的左右滑动（缩放/形态全短路）。
 */
@Composable
internal fun homeVisibility(zoomPair: Boolean): State<Float> =
    if (zoomPair) {
        pageVisibility { state ->
            if (state == EnterExitState.Visible) HomeEnterMillis else HomeExitMillis
        }
    } else {
        fullVisibility()
    }

/**
 * 聊天页在场度：时长与主页**反向**——同一段转场里两页必须同长，而聊天页在「进 Home」时是出场页、
 * 在「回 Chat」时是入场页；按角色取时长会让两层差 60ms（morph 与淡出不同步）。
 */
@Composable
internal fun chatVisibility(): State<Float> = pageVisibility { state ->
    if (state == EnterExitState.PostExit) HomeEnterMillis else HomeExitMillis
}

/** 「非 morph 转场」用的常驻在场度：恒 1 ⇒ 形态全短路、[TransitionInputBlocker] 恒不挂。 */
@Composable
internal fun fullVisibility(): State<Float> = remember { mutableFloatStateOf(1f) }

/**
 * 动画期输入拦截层（在场度 0 < p < 1 时挂在页内容之上的最顶层兄弟，Initial pass 先于一切子节点）：
 * 转场播放期间触点一律拒收——morph 期两页同框，山下正在淡出的聊天页不吃事件 ⇒ 不拦会穿透
 * （点中气泡弹菜单 / 点中输入栏弹键盘，随即随动画消失）。
 */
@Composable
private fun TransitionInputBlocker(visible: State<Float>) {
    val blocking by remember(visible) {
        derivedStateOf { visible.value > 0f && visible.value < 1f }
    }
    if (!blocking) return
    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                    }
                }
            },
    )
}

/**
 * 聊天页 = 交叉淡化的**旧内容侧**（2026-10-23 起：不再收拢缩小——形状 morph 交由主页层独演，
 * 聊天页静默淡出让位）：在场度跌破 [ChatFadeBelow] 即全透明；graphicsLayer 纯 alpha
 * （RenderThread 变换，聊天重树 markdown/haze 零参与）；完全在场时短路恒等，日常聊天零开销。
 *
 * [onMorphActiveChanged] = 「morph 进行中」（在场度 ∈ 开区间）上报：**转场空窗期手势拦截**的信号源
 * ——转场播放期间 nav3 无法立刻接管 predictive seek，系统会抢播默认预览（整页缩小+向左）；
 * 壳层据此启用 [PredictiveBackHandler] 消费手势（见 AppNavDisplay），系统预览不播、松手正常 pop
 * （morph 自当前位置反向续播——ColorOS 同款中断续播）。
 */
@Composable
internal fun ChatZoomPane(
    visible: State<Float>,
    onMorphActiveChanged: (Boolean) -> Unit = {},
    content: @Composable () -> Unit,
) {
    val morphActive by remember(visible) { derivedStateOf { visible.value > 0f && visible.value < 1f } }
    LaunchedEffect(morphActive) { onMorphActiveChanged(morphActive) }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                val p = visible.value
                alpha = if (p >= ChatFadeBelow) 1f else (p / ChatFadeBelow).coerceIn(0f, 1f)
            },
    ) {
        content()
        TransitionInputBlocker(visible)
    }
}

/**
 * 主页 = **morph 形状层**（Container Transform 同款，2026-10-23）：
 *  - **形状**：bounds 自胶囊矩形（含全圆角 = 胶囊半径）逐帧 lerp 至全屏（圆角归零）——
 *    你点的那颗胶囊**就是**动画第一帧（起点 bounds 与胶囊完全重合），「无缝」由此成立；
 *  - **内容**：视窗式——整页主页内容透过不断变大的圆角矩形窗口露出（内容全屏布局，仅 clip）；
 *  - **交叉淡化**：形状内先铺 `surfaceContainerLow` 底色再画内容 + 外层 graphicsLayer
 *    快速淡入（[HomeAlphaSpeed]）——任何一帧看到的都是「那张有底色的形状」在长大，
 *    与聊天页淡出（[ChatZoomPane]）交错；
 *  - 进度 = 各页在场度（nav3 子转场，预测返回 seek 跟手）；Path 成员复用每帧 rewind，
 *    进度稳态后零重绘（draw 依赖只在变化时失效）。
 */
@Composable
internal fun HomeZoomPane(
    visible: State<Float>,
    content: @Composable () -> Unit,
) {
    val anchor = LocalHomeZoomAnchor.current
    val backgroundColor = MaterialTheme.colorScheme.surfaceContainerLow
    val morphPath = remember { Path() }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = (visible.value * HomeAlphaSpeed).coerceIn(0f, 1f) }
            .drawWithContent {
                val p = visible.value
                if (p >= 1f) {
                    // 完全在场短路：整页底色 + 内容（无 clip 开销）
                    drawRect(backgroundColor)
                    drawContent()
                    return@drawWithContent
                }
                val density = this.density
                val pill = anchor?.pillRect?.takeIf { it.width > 0f && it.height > 0f }
                    ?: fallbackPillRect(size.width, size.height, density)
                val left = lerp(pill.left, 0f, p)
                val top = lerp(pill.top, 0f, p)
                val right = lerp(pill.right, size.width, p)
                val bottom = lerp(pill.bottom, size.height, p)
                val radius = lerp(pill.height / 2f, 0f, p)
                morphPath.rewind()
                morphPath.addRoundRect(
                    androidx.compose.ui.geometry.RoundRect(left, top, right, bottom, radius, radius),
                )
                clipPath(morphPath) {
                    drawRect(backgroundColor)
                    this@drawWithContent.drawContent()
                }
            },
    ) {
        content()
        TransitionInputBlocker(visible)
    }
}
