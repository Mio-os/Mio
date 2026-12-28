package com.mine.mio.core.designsystem.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.mioMotion
import com.mine.mio.core.designsystem.theme.style.mioSpring
import com.mine.mio.core.designsystem.theme.style.springSpec
import com.mine.mio.core.designsystem.theme.style.tweenSpec
import kotlinx.coroutines.launch
import kotlin.math.abs

private const val enterFadeMillis = 140
private const val exitMillis = 120
private const val springDamping = 0.80f
private const val springStiffness = 520f
private const val resistanceFactor = 0.22f

enum class AppSnackbarPlacement { Top, Bottom }

@Composable
fun AppSnackbarHost(
    state: AppSnackbarState,
    modifier: Modifier = Modifier,
    placement: AppSnackbarPlacement = AppSnackbarPlacement.Top,
) {
    val current = state.current
    val transition = updateTransition(current, label = "Snackbar pill")
    val readable = current?.takeIf { transition.currentState === it && !transition.isRunning }
    SnackbarTimer(state, readable)

    val top = placement == AppSnackbarPlacement.Top
    val safeArea = if (top) {
        Modifier.windowInsetsPadding(
            WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
        )
    } else {
        Modifier
    }
    val motion = MaterialTheme.mioMotion
    val reducedMotion = LocalReducedMotion.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .then(safeArea)
            .padding(
                horizontal = Dimens.snackbarOuterHPadding,
                vertical = Dimens.snackbarOuterVPadding,
            ),
        contentAlignment = if (top) Alignment.TopCenter else Alignment.BottomCenter,
    ) {
        transition.AnimatedContent(
            contentAlignment = if (top) Alignment.TopCenter else Alignment.BottomCenter,
            transitionSpec = {
                val enterFade = motion.tweenSpec<Float>(enterFadeMillis, reducedMotion = reducedMotion)
                val enterSlide = motion.springSpec<IntOffset>(
                    dampingRatio = springDamping,
                    stiffness = springStiffness,
                    reducedMotion = reducedMotion,
                )
                val enterScale = motion.springSpec<Float>(
                    dampingRatio = springDamping,
                    stiffness = springStiffness,
                    reducedMotion = reducedMotion,
                )
                val exitFloat = motion.tweenSpec<Float>(exitMillis, reducedMotion = reducedMotion)
                val exitOffset = motion.tweenSpec<IntOffset>(exitMillis, reducedMotion = reducedMotion)
                val enter = fadeIn(enterFade) +
                    slideInVertically(enterSlide) { if (top) -it else it } +
                    scaleIn(enterScale, initialScale = 0.92f)
                val exit = fadeOut(exitFloat) +
                    slideOutVertically(exitOffset) { if (top) -it / 2 else it / 2 } +
                    scaleOut(exitFloat, targetScale = 0.94f)
                (enter togetherWith exit).using(SizeTransform(clip = false))
            },
        ) { entry ->
            if (entry != null) {
                SnackbarPill(
                    state = state,
                    entry = entry,
                    active = entry === current,
                    top = top,
                )
            }
        }
    }

    if (current != null && current.detailOpen) {
        SnackbarDetailDialog(
            message = current.notice.message,
            type = current.notice.type,
            onDismiss = { state.closeDetail(current, dismissEntry = true) },
        )
    }
}

@Composable
private fun SnackbarPill(
    state: AppSnackbarState,
    entry: AppSnackbarEntry,
    active: Boolean,
    top: Boolean,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val dismissHorizontalPx = with(density) { Dimens.snackbarDismissHorizontal.toPx() }
    val dismissVerticalPx = with(density) { Dimens.snackbarDismissVertical.toPx() }
    val offsetX = remember(entry) { Animatable(0f) }
    val offsetY = remember(entry) { Animatable(0f) }
    val snapBackSpec by rememberUpdatedState(
        mioSpring<Float>(dampingRatio = springDamping, stiffness = springStiffness),
    )

    val semanticModifier = if (active) {
        Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    } else {
        Modifier.clearAndSetSemantics {}
    }

    val gestureModifier = if (active) {
        Modifier.pointerInput(entry, top) {
            detectDragGestures(
                onDragStart = { state.setDragging(entry, true) },
                onDragCancel = {
                    state.setDragging(entry, false)
                    scope.launch { offsetX.animateTo(0f, snapBackSpec) }
                    scope.launch { offsetY.animateTo(0f, snapBackSpec) }
                },
                onDragEnd = {
                    state.setDragging(entry, false)
                    val dismissedByVertical = if (top) {
                        offsetY.value < -dismissVerticalPx
                    } else {
                        offsetY.value > dismissVerticalPx
                    }
                    if (dismissedByVertical || abs(offsetX.value) > dismissHorizontalPx) {
                        state.dismiss(entry)
                    } else {
                        scope.launch { offsetX.animateTo(0f, snapBackSpec) }
                        scope.launch { offsetY.animateTo(0f, snapBackSpec) }
                    }
                },
                onDrag = { change, dragAmount ->
                    change.consume()
                    val nextX = offsetX.value + dragAmount.x
                    val opposingVertical = if (top) dragAmount.y > 0f else dragAmount.y < 0f
                    val stepY = if (opposingVertical) dragAmount.y * resistanceFactor else dragAmount.y
                    val nextY = offsetY.value + stepY
                    scope.launch { offsetX.snapTo(nextX) }
                    scope.launch { offsetY.snapTo(nextY) }
                },
            )
        }
    } else {
        Modifier
    }

    AppSnackbarContent(
        message = entry.notice.message,
        type = entry.notice.type,
        onOpenDetail = { state.openDetail(entry) },
        modifier = semanticModifier
            .then(gestureModifier)
            .graphicsLayer {
                translationX = offsetX.value
                translationY = offsetY.value
                val hx = (abs(offsetX.value) / dismissHorizontalPx).coerceIn(0f, 1f)
                val vy = if (top) {
                    ((-offsetY.value) / dismissVerticalPx).coerceIn(0f, 1f)
                } else {
                    (offsetY.value / dismissVerticalPx).coerceIn(0f, 1f)
                }
                val dragProgress = maxOf(hx, vy)
                alpha = (1f - dragProgress * 0.55f).coerceIn(0.35f, 1f)
            },
    )
}

@Composable
private fun SnackbarTimer(state: AppSnackbarState, entry: AppSnackbarEntry?) {
    val accessibility = LocalAccessibilityManager.current
    LaunchedEffect(state, entry, entry?.revision, accessibility) {
        if (entry == null) return@LaunchedEffect
        val base = entry.notice.type.durationMillis
        val duration = accessibility?.calculateRecommendedTimeoutMillis(
            base,
            containsIcons = true,
            containsText = true,
            containsControls = true,
        ) ?: base
        runSnackbarCountdown(duration, snapshotFlow { entry.detailOpen || entry.dragging }) {
            if (!entry.detailOpen && !entry.dragging) state.dismiss(entry)
        }
    }
}
