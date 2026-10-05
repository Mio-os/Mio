package com.mine.minechat.navigation

import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isFinite
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.util.lerp
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import com.mine.minechat.core.designsystem.component.HomeZoomAnchor
import com.mine.minechat.core.designsystem.component.LocalHomeZoomAnchor

// —— 主页缩放转场参数（2026-09-21 用户拍板：拆共享元素飞行，改整页缩放）——
// 2026-09-22 真换页：home 改走 nav3 一等路由页（SinglePane, 原 OverlayScene 已删），缩放视觉与
// 时长/缓动全部保留；唯一变化 = 进度来源由单一 HomeZoomState 换成「各页自己的在场度」
// （nav3 每内容子转场，随预测返回 seek 自动跟手）。两层 graphicsLayer 数学一字未改。
internal const val HomeEnterMillis = 420   // 进 Home 时长（聊天页收拢缩小 + 主页锚点长出，同一进度）
internal const val HomeExitMillis = 360    // 回 Chat 时长（镜像回放，略快收尾不拖沓）
private const val ChatShrinkScale = 0.86f  // 聊天页缩小下限（离场到底时）
internal const val HomeGrowScale = 0.72f   // 主页长出起点（刚进场时；卡片展开感，两层同框可见）
internal const val HomeAlphaSpeed = 2.5f   // 主页淡入速度倍率（进场 40% 即全不透明，防过早盖死缩小过程）
private const val FallbackFocalX = 0.5f    // 未上报胶囊位时的默认锚点 X（横向居中）
private const val FallbackFocalY = 0.9f    // 未上报胶囊位时的默认锚点 Y（靠底，胶囊大致位置）

/** 锚点解析（聊天页 / 主页两层共用）：胶囊上报值优先，未上报回退默认锚点 */
internal fun resolveHomeFocal(anchor: HomeZoomAnchor?, layerSize: Size): Offset {
    val pill = anchor?.pillCenter ?: Offset.Unspecified
    return if (pill.isSpecified && pill.isFinite) {
        pill
    } else {
        Offset(layerSize.width * FallbackFocalX, layerSize.height * FallbackFocalY)
    }
}

/**
 * 本页「在场度」（1 = 完全在场 / 0 = 完全离场）：取 nav3 为每个场景内容提供的子转场
 * （[LocalNavAnimatedContentScope]，NavDisplay.kt 逐内容注入），入场 `PreEnter→Visible` ⇒ 0→1、
 * 出场 `Visible→PostExit` ⇒ 1→0，**每页各持一根**（取代旧版跨页共享的单一 Animatable）。
 * 预测返回的 seek 会递归子转场（Transition.kt `seekAnimations`）⇒ 手势进度直接驱动 graphicsLayer。
 *
 * [millisFor] 按**导航方向**给时长（不是按本页进出角色），调用方各自映射；该值必须与 AppNavHost
 * 所用载体 [NavTransitions.HomePush]/[HomePop] 的时长同值，转场时钟才与进度落在同一条时间轴上。
 *
 * 注意：本函数读的 CompositionLocal **无默认值、越界访问抛异常**，故只允许在 NavEntry 内容内调用；
 * 对外暴露的容器（[ChatZoomPane] / [HomeZoomPane]）一律「进度由参数注入」⇒ @Preview 安全。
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
 * 主页在场度（**只在 chat ↔ home 这一对里演缩放**，由 app 壳的 `zoomNav` 闸门判定）：
 * - 是缩放对 ⇒ 进场（双击胶囊）= [HomeEnterMillis]，出场（点 + / 系统返回）= [HomeExitMillis]；
 * - 不是（home 推/收设置子页）⇒ 恒 [fullVisibility]，home 作一张**完全在场**的普通页参与
 *   [NavTransitions.Push] / [Pop] 的左右滑动。
 *
 * 为何闸门是外部参数而非本处推导（2026-09-23 尝试后回退，两条死路已核实）：
 * - `LocalNavAnimatedContentScope` 的实际类型是 `AnimatedContentScope`（javap 核实），只有
 *   `transition`，**没有** `initialState` / `targetState` —— 那两个在 `AnimatedContentTransitionScope` 上；
 * - nav3 的 `TransitionKey` / `PopTransitionKey` 是 `$navigation3_ui` 内部可见性，外部取不到。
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
 * 在「回 Chat」时是入场页；按角色取时长会让两层差 60ms（缩放不同步）。
 */
@Composable
internal fun chatVisibility(): State<Float> = pageVisibility { state ->
    if (state == EnterExitState.PostExit) HomeEnterMillis else HomeExitMillis
}

/**
 * 「非缩放转场」用的常驻在场度：恒 1 ⇒ 两个缩放容器里的 graphicsLayer 全部短路成恒等变换，
 * [TransitionInputBlocker] 也恒不挂（值不在 (0,1) 区间）。
 *
 * 用途（2026-09-23 用户拍板 setting 归 home）：home 推/收设置子页走**普通左右滑动**，
 * 此时 home 必须是一张「完全在场」的普通页——否则它自己的离场会把整页朝胶囊锚点缩到
 * [HomeGrowScale] 并快速淡出，与 Push/Pop 载体自身的 `scaleOut(0.7)` / `slideOut` 相乘叠加
 * （≈0.5 收缩），视觉是「往胶囊缩没」而非滑动。
 */
@Composable
internal fun fullVisibility(): State<Float> = remember { mutableFloatStateOf(1f) }

/**
 * 动画期输入拦截层（在场度 0 < p < 1 时挂在页内容之上的最顶层兄弟，Initial pass 先于一切子节点）：
 * 转场播放期间触点一律拒收。真换页后转场期内**两页同时在场**，两页的容器本身都不吃事件 ⇒
 * 不吃的话触点会穿透命中山下正在缩小的另一页（点中气泡弹菜单 / 点中输入栏弹键盘，随即随动画消失）。
 * 旧版覆盖层幕布常时吞触点，本层是其转场期等价物（计划里列为可删，实为行为等价所必需）。
 * derivedStateOf 只在越界瞬间各触发一次重组，逐帧零重组开销。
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
 * 聊天页缩放容器（挂在 entry<ChatRoute>）：不在场时整页朝胶囊锚点收拢缩小（在场度 1→0 = 1→0.86）。
 * graphicsLayer 纯 RenderThread 变换（不重组不重布局——聊天重树 markdown/haze 全程零参与）；
 * 完全在场时 lambda 内短路，日常聊天零开销。
 */
@Composable
internal fun ChatZoomPane(
    visible: State<Float>,
    content: @Composable () -> Unit,
) {
    val anchor = LocalHomeZoomAnchor.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                val p = visible.value
                if (p < 1f) {
                    val focal = resolveHomeFocal(anchor, size)
                    transformOrigin = TransformOrigin(focal.x / size.width, focal.y / size.height)
                    val s = lerp(ChatShrinkScale, 1f, p)
                    scaleX = s
                    scaleY = s
                }
            },
    ) {
        content()
        TransitionInputBlocker(visible)
    }
}

/**
 * 主页缩放容器（挂在 entry<HomeRoute>）：自胶囊锚点 0.72 → 1 长出 + 快速淡入（同一锚点、同一进度，
 * 与聊天页同步收拢/展开）；离场镜像回放。底色铺 `surfaceContainerLow`：转场期间露出的即它，而非白色 window 底。
 *
 * 底色 2026-09-22 由 `surfaceContainer` 改 `surfaceContainerLow`（用户拍板「页面底改浅一档」）：
 * 此前整页底与主页底部导航栏（feature/home 的 `HomeBottomBar`）的 `surfaceContainer` **同色** ⇒
 * 底部导航栏视觉上「隐身」（栏在渲染、结构完整，只是融进底色）。改成页面底比栏浅一档（M3 规范槽位：
 * 页面底 = `surfaceContainerLow`、其上的栏 = `surfaceContainer`）后二者自然分层。
 * 连带变化：转场期露出的底色 `#ECEEF4` → `#F3F4F9`（缩放期间「四周一圈」更浅），方向与回程「立刻有画面」一致。
 */
@Composable
internal fun HomeZoomPane(
    visible: State<Float>,
    content: @Composable () -> Unit,
) {
    val anchor = LocalHomeZoomAnchor.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                val p = visible.value
                val focal = resolveHomeFocal(anchor, size)
                transformOrigin = TransformOrigin(focal.x / size.width, focal.y / size.height)
                val s = lerp(HomeGrowScale, 1f, p)
                scaleX = s
                scaleY = s
                alpha = (p * HomeAlphaSpeed).coerceIn(0f, 1f)
            }
            .background(MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        content()
        TransitionInputBlocker(visible)
    }
}