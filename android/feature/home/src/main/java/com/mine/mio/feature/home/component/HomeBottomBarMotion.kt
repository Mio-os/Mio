package com.mine.mio.feature.home.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.pager.PagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import com.mine.mio.core.designsystem.component.GlassDragFollower
import com.mine.mio.core.designsystem.component.TabPagerScrollSpec
import com.mine.mio.core.designsystem.component.rememberGlassDragFollower
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.MioMotionMode
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.tweenSpec
import com.mine.mio.feature.home.HomeTab
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

internal const val homeTotalSlots = 5
internal const val homeCenterSlotIndex = 2

internal fun HomeTab.slotIndex(): Int = when (this) {
    HomeTab.Home -> 0
    HomeTab.Pets -> 1
    HomeTab.Creation -> 3
    HomeTab.Settings -> 4
}

// 4 个页签的连续位置 (0..3) 映射到底栏 5 个槽位 (0, 1, 跳过中央 2, 3, 4)
internal fun pagePositionToSlot(pos: Float): Float {
    val clamped = pos.coerceIn(0f, 3f)
    return when {
        clamped <= 1f -> clamped
        clamped <= 2f -> 1f + (clamped - 1f) * 2f
        else -> 3f + (clamped - 2f)
    }
}

internal fun slotEmphasis(displaySlot: Float, slotIndex: Int): Float =
    (1f - abs(displaySlot - slotIndex)).coerceIn(0f, 1f)

// 默认底栏滑块位置状态机：拖动期由不中断的 GlassDragFollower 连续帧驱动，Instant/减动效下零延迟直落。
@Stable
internal class HomeBarSlotMotion(
    val follower: GlassDragFollower,
) {
    fun startDrag(currentSlot: Float, fingerSlot: Float) {
        follower.startDrag(currentSlot, fingerSlot)
    }

    fun moveDrag(fingerSlot: Float) {
        follower.moveTo(fingerSlot)
    }

    fun settleDrag(targetSlot: Int, instant: Boolean = false) {
        val spec: AnimationSpec<Float> = if (instant) snap<Float>() else TabPagerScrollSpec
        follower.settleTo(targetSlot.toFloat(), spec)
    }

    fun cancelDrag() {
        follower.cancelDrag()
    }
}

@Composable
internal fun rememberHomeBarSlotMotion(
    selectedTab: HomeTab,
    pagerPosition: (() -> Float)?,
): Pair<HomeBarSlotMotion, Float> {
    val instantCut = LocalReducedMotion.current ||
        LocalMioStyleKit.current.tokens.motion.paradigm == MotionParadigm.Instant
    val targetSlot = selectedTab.slotIndex().toFloat()
    val follower = rememberGlassDragFollower(targetSlot)
    val motion = remember(follower) { HomeBarSlotMotion(follower) }
    val fallbackSlot by animateFloatAsState(
        targetValue = targetSlot,
        animationSpec = if (instantCut) snap<Float>() else TabPagerScrollSpec,
        label = "homeBottomBarSlot",
    )
    val liveSlot = pagerPosition?.let { pagePositionToSlot(it()) }
    val displaySlot = when {
        follower.active -> follower.value
        liveSlot != null -> liveSlot
        instantCut -> targetSlot
        else -> fallbackSlot
    }
    return motion to displaySlot
}

// 默认底栏横拖触控手势（单击交子槽 clickable）：按下不瞬移、过 touchSlop 才进拖拽、松手后按当前动效范式落定目标槽位。
@Composable
internal fun Modifier.homeBarSlotGesture(
    motion: HomeBarSlotMotion,
    displaySlot: Float,
    selectedTab: HomeTab,
    onSelectSlot: (Int) -> Unit,
    pass: PointerEventPass = PointerEventPass.Main,
): Modifier {
    val instantCut = LocalReducedMotion.current ||
        LocalMioStyleKit.current.tokens.motion.paradigm == MotionParadigm.Instant
    val latestSlot by rememberUpdatedState(displaySlot)
    val latestTab by rememberUpdatedState(selectedTab)
    val latestSelect by rememberUpdatedState(onSelectSlot)
    val latestInstantCut by rememberUpdatedState(instantCut)
    return pointerInput(motion, pass) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = pass)
            val slotW = size.width / homeTotalSlots.toFloat()
            val startIdx = (down.position.x / slotW).toInt().coerceIn(0, homeTotalSlots - 1)
            if (startIdx == homeCenterSlotIndex) return@awaitEachGesture
            val startX = down.position.x
            var movedPastSlop = false
            var released = false
            var lastSlot = latestSlot
            try {
                while (true) {
                    val event = awaitPointerEvent(pass)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) {
                        released = true
                        if (movedPastSlop) {
                            val raw = lastSlot.roundToInt().coerceIn(0, homeTotalSlots - 1)
                            val target = if (raw == homeCenterSlotIndex) latestTab.slotIndex() else raw
                            latestSelect(target)
                            motion.settleDrag(target, instant = latestInstantCut)
                            change.consume()
                        }
                        break
                    }
                    if (!movedPastSlop && abs(change.position.x - startX) >= viewConfiguration.touchSlop) {
                        movedPastSlop = true
                        val fingerSlot = (change.position.x / slotW - 0.5f).coerceIn(0f, (homeTotalSlots - 1).toFloat())
                        lastSlot = fingerSlot
                        motion.startDrag(latestSlot, fingerSlot)
                        change.consume()
                    } else if (movedPastSlop) {
                        val fingerSlot = (change.position.x / slotW - 0.5f).coerceIn(0f, (homeTotalSlots - 1).toFloat())
                        lastSlot = fingerSlot
                        motion.moveDrag(fingerSlot)
                        change.consume()
                    }
                }
            } finally {
                if (!released) {
                    motion.cancelDrag()
                }
            }
        }
    }
}

private const val homeTabFadeOutMillis = 80
private const val homeTabFadeInMillis = 140

// Home 底栏点击与手势横滑分流态：点击走「内容错峰淡切跳过中间页 + 底栏滑块独立滑行」，手指横滑即时接管。
@Stable
internal class HomeTabSwitchState(
    val selectedTab: HomeTab,
    val contentAlpha: () -> Float,
    val barPosition: () -> Float,
    val selectTab: (HomeTab) -> Unit,
)

@Composable
internal fun rememberHomeTabSwitchState(pagerState: PagerState): HomeTabSwitchState {
    val scope = rememberCoroutineScope()
    val contentAlpha = remember { Animatable(1f) }
    val barPos = remember { Animatable(HomeTab.Home.ordinal.toFloat()) }
    var pendingTab by remember { mutableStateOf<HomeTab?>(null) }
    var barAnimating by remember { mutableStateOf(false) }
    var barGen by remember { mutableIntStateOf(0) }
    var pageGen by remember { mutableIntStateOf(0) }
    var barJob by remember { mutableStateOf<Job?>(null) }
    var pageJob by remember { mutableStateOf<Job?>(null) }
    val pagerPos = remember(pagerState) {
        derivedStateOf { pagerState.currentPage + pagerState.currentPageOffsetFraction }
    }
    val selectedTab = pendingTab ?: HomeTab.entries[pagerState.currentPage]
    val activeStyleKit = LocalMioStyleKit.current
    val reducedMotion = LocalReducedMotion.current
    val instantCut = reducedMotion || activeStyleKit.tokens.motion.paradigm == MotionParadigm.Instant
    val currentInstantCut by rememberUpdatedState(instantCut)
    val currentMotionTokens by rememberUpdatedState(activeStyleKit.tokens.motion)
    val currentReducedMotion by rememberUpdatedState(reducedMotion)
    val barAnimSpec: AnimationSpec<Float> =
        if (activeStyleKit.motionMode == MioMotionMode.Expressive) {
            MaterialTheme.motionScheme.fastSpatialSpec()
        } else {
            TabPagerScrollSpec
        }
    val currentBarAnimSpec by rememberUpdatedState(barAnimSpec)
    val dragged by pagerState.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(dragged) {
        if (dragged) {
            barGen++
            pageGen++
            barJob?.cancel()
            pageJob?.cancel()
            barAnimating = false
            pendingTab = null
            if (contentAlpha.value < 1f) contentAlpha.snapTo(1f)
        }
    }
    val selectTab: (HomeTab) -> Unit = { tab ->
        if (tab != selectedTab || pendingTab != null) {
            val startPos = if (barAnimating) barPos.value else pagerPos.value
            val bGen = ++barGen
            val pGen = ++pageGen
            pendingTab = tab
            barAnimating = true
            barJob?.cancel()
            barJob = scope.launch {
                try {
                    if (currentInstantCut) {
                        barPos.snapTo(tab.ordinal.toFloat())
                    } else {
                        barPos.snapTo(startPos)
                        barPos.animateTo(tab.ordinal.toFloat(), currentBarAnimSpec)
                    }
                } finally {
                    if (barGen == bGen) barAnimating = false
                }
            }
            pageJob?.cancel()
            pageJob = scope.launch {
                if (currentInstantCut) {
                    contentAlpha.snapTo(1f)
                    pagerState.scrollToPage(tab.ordinal)
                    if (pageGen == pGen) pendingTab = null
                } else {
                    val outMs = (homeTabFadeOutMillis * contentAlpha.value).roundToInt().coerceAtLeast(1)
                    val outSpec = currentMotionTokens.tweenSpec<Float>(
                        durationMillis = outMs,
                        easing = FastOutSlowInEasing,
                        reducedMotion = currentReducedMotion,
                    )
                    val inSpec = currentMotionTokens.tweenSpec<Float>(
                        durationMillis = homeTabFadeInMillis,
                        easing = FastOutSlowInEasing,
                        reducedMotion = currentReducedMotion,
                    )
                    contentAlpha.animateTo(0f, outSpec)
                    pagerState.scrollToPage(tab.ordinal)
                    if (pageGen == pGen) pendingTab = null
                    contentAlpha.animateTo(1f, inSpec)
                }
            }
        }
    }
    return HomeTabSwitchState(
        selectedTab = selectedTab,
        contentAlpha = { contentAlpha.value },
        barPosition = {
            when {
                barAnimating -> barPos.value
                else -> pendingTab?.ordinal?.toFloat() ?: pagerPos.value
            }
        },
        selectTab = selectTab,
    )
}
