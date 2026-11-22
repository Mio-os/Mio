package com.mine.minechat.core.designsystem.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.style.surface

internal const val SnackbarCollapsedMaxLines = 3
private const val enterMillis = 150
private const val exitMillis = 100
private const val stackWidthStep = 0.04f

enum class AppSnackbarPlacement { Top, Bottom }

@Composable
fun AppSnackbarHost(
    state: AppSnackbarState,
    modifier: Modifier = Modifier,
    placement: AppSnackbarPlacement = AppSnackbarPlacement.Bottom,
) {
    val current = state.current
    val transition = updateTransition(current, label = "Snackbar front")
    val readable = current?.takeIf { transition.currentState === it && !transition.isRunning }
    SnackbarTimer(state, readable)

    val top = placement == AppSnackbarPlacement.Top
    val safeArea = if (top) Modifier.windowInsetsPadding(
        WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
    ) else Modifier
    Box(modifier.fillMaxWidth().then(safeArea), contentAlignment = Alignment.TopCenter) {
        Box(
            Modifier.padding(Dimens.snackbarOuterMargin)
                .widthIn(max = Dimens.snackbarMaxWidth)
                .fillMaxWidth(),
        ) {
            for (depth in snackbarStackLimit - 1 downTo 1) {
                SnackbarLayer(state.layerAt(depth)?.notice?.type, depth, top)
            }
            transition.AnimatedContent(
                transitionSpec = {
                    val incomingDelay = if (initialState == null) 0 else exitMillis
                    val enter = fadeIn(tween(enterMillis, delayMillis = incomingDelay)) +
                        slideInVertically(tween(enterMillis, delayMillis = incomingDelay)) {
                            if (top) it / 6 else -it / 6
                        }
                    enter.togetherWith(fadeOut(tween(exitMillis))).using(SizeTransform(clip = false))
                },
            ) { entry ->
                if (entry != null) SnackbarFront(state, entry, entry === current)
            }
        }
    }
}

@Composable
private fun SnackbarFront(state: AppSnackbarState, entry: AppSnackbarEntry, active: Boolean) {
    val modifier = if (active) Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    else Modifier.clearAndSetSemantics {}
    AppSnackbarContent(
        message = entry.notice.message,
        type = entry.notice.type,
        expanded = entry.expanded,
        onToggleExpanded = { state.toggleExpanded(entry) },
        onDismiss = { state.dismiss(entry) },
        modifier = modifier.fillMaxWidth(),
    )
}

@Composable
private fun SnackbarTimer(state: AppSnackbarState, entry: AppSnackbarEntry?) {
    val accessibility = LocalAccessibilityManager.current
    LaunchedEffect(state, entry, accessibility) {
        if (entry == null) return@LaunchedEffect
        val base = entry.notice.type.durationMillis
        val duration = accessibility?.calculateRecommendedTimeoutMillis(
            base, containsIcons = true, containsText = true, containsControls = true,
        ) ?: base
        runSnackbarCountdown(duration, snapshotFlow { entry.expanded }) {
            if (!entry.expanded) state.dismiss(entry)
        }
    }
}

@Composable
private fun BoxScope.SnackbarLayer(type: AppSnackbarType?, depth: Int, top: Boolean) {
    var retained by remember { mutableStateOf(type) }
    if (type != null) retained = type
    val step = Dimens.snackbarStackStep
    val direction = if (top) 1 else -1
    AnimatedVisibility(
        visible = type != null,
        modifier = Modifier.matchParentSize().graphicsLayer {
            scaleX = 1f - stackWidthStep * depth
            translationY = (step * (direction * depth)).toPx()
        }.drawWithContent {
            val reveal = step.toPx().coerceAtMost(size.height)
            val start = if (top) size.height - reveal else 0f
            clipRect(top = start, bottom = start + reveal) { this@drawWithContent.drawContent() }
        },
        enter = fadeIn(tween(enterMillis)),
        exit = fadeOut(tween(exitMillis)),
    ) {
        retained?.let {
            val shape = RoundedCornerShape(Dimens.snackbarCornerRadius)
            Box(Modifier.fillMaxSize().surface(snackbarSurface(it), shape))
        }
    }
}
