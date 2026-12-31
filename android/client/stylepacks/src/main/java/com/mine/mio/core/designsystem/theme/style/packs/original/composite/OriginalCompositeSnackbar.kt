package com.mine.mio.core.designsystem.theme.style.packs.original.composite

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.R
import com.mine.mio.core.designsystem.component.AppSnackbarEntry
import com.mine.mio.core.designsystem.component.AppSnackbarPlacement
import com.mine.mio.core.designsystem.component.AppSnackbarState
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.runSnackbarCountdown
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.extendColors
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioMotion
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.packs.original.OriginalControlRenderer
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.style.tweenSpec
import kotlinx.coroutines.launch
import kotlin.math.abs

private val OriginalSnackbarOuterH = 16.dp
private val OriginalSnackbarOuterV = 12.dp
private val OriginalSnackbarMaxWidth = 360.dp
private val OriginalSnackbarCorner = 20.dp
private val OriginalSnackbarPadH = 14.dp
private val OriginalSnackbarPadV = 10.dp
private val OriginalSnackbarGap = 10.dp
private val OriginalSnackbarBadgeSize = 24.dp
private val OriginalSnackbarBadgeIconSize = 14.dp
private val OriginalSnackbarActionPadH = 10.dp
private val OriginalSnackbarActionPadV = 4.dp
private val OriginalSnackbarDismissH = 72.dp
private val OriginalSnackbarDismissV = 36.dp
private val OriginalSnackbarDetailMaxHeight = 320.dp
private const val OriginalSnackbarMaxLines = 2
private const val OriginalSnackbarEnterMs = 200
private const val OriginalSnackbarExitMs = 140
private const val OriginalSnackbarSnapBackMs = 180
private const val OriginalSnackbarDragResistance = 0.22f
private const val OriginalSnackbarFadeMinAlpha = 0.35f
private const val OriginalSnackbarFadeDragFactor = 0.55f

@Composable
internal fun OriginalSnackbarHostImpl(
    state: AppSnackbarState,
    modifier: Modifier,
    placement: AppSnackbarPlacement,
) {
    val current = state.current
    val transition = updateTransition(current, label = "OriginalSnackbar")
    val readable = current?.takeIf { transition.currentState === it && !transition.isRunning }
    val accessibility = LocalAccessibilityManager.current
    LaunchedEffect(state, readable, readable?.revision, accessibility) {
        if (readable == null) return@LaunchedEffect
        val base = readable.notice.type.durationMillis
        val duration = accessibility?.calculateRecommendedTimeoutMillis(
            base,
            containsIcons = true,
            containsText = true,
            containsControls = true,
        ) ?: base
        runSnackbarCountdown(duration, snapshotFlow { readable.detailOpen || readable.dragging }) {
            if (!readable.detailOpen && !readable.dragging) state.dismiss(readable)
        }
    }

    val top = placement == AppSnackbarPlacement.Top
    val safeArea = if (top) {
        Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
    } else {
        Modifier
    }
    val motion = MaterialTheme.mioMotion
    val reducedMotion = LocalReducedMotion.current
    val instant = reducedMotion || motion.paradigm == MotionParadigm.Instant

    Box(
        modifier = modifier
            .fillMaxWidth()
            .then(safeArea)
            .padding(horizontal = OriginalSnackbarOuterH, vertical = OriginalSnackbarOuterV),
        contentAlignment = if (top) Alignment.TopCenter else Alignment.BottomCenter,
    ) {
        transition.AnimatedContent(
            contentAlignment = if (top) Alignment.TopCenter else Alignment.BottomCenter,
            transitionSpec = {
                val enterFloat = motion.tweenSpec<Float>(
                    OriginalSnackbarEnterMs,
                    easing = FastOutSlowInEasing,
                    reducedMotion = reducedMotion,
                )
                val enterOffset = motion.tweenSpec<IntOffset>(
                    OriginalSnackbarEnterMs,
                    easing = FastOutSlowInEasing,
                    reducedMotion = reducedMotion,
                )
                val exitFloat = motion.tweenSpec<Float>(OriginalSnackbarExitMs, reducedMotion = reducedMotion)
                val exitOffset = motion.tweenSpec<IntOffset>(OriginalSnackbarExitMs, reducedMotion = reducedMotion)
                val enter = fadeIn(enterFloat) +
                    slideInVertically(enterOffset) { if (top) -it else it } +
                    scaleIn(enterFloat, initialScale = 0.94f)
                val exit = fadeOut(exitFloat) +
                    slideOutVertically(exitOffset) { if (top) -it / 2 else it / 2 } +
                    scaleOut(exitFloat, targetScale = 0.95f)
                (enter togetherWith exit).using(SizeTransform(clip = false))
            },
        ) { entry ->
            if (entry != null) {
                OriginalSnackbarPill(state = state, entry = entry, active = entry === current, top = top, instant = instant)
            }
        }
    }

    if (current != null && current.detailOpen) {
        OriginalSnackbarDetailDialog(
            message = current.notice.message,
            type = current.notice.type,
            onDismiss = { state.closeDetail(current, dismissEntry = true) },
        )
    }
}

@Composable
private fun OriginalSnackbarPill(
    state: AppSnackbarState,
    entry: AppSnackbarEntry,
    active: Boolean,
    top: Boolean,
    instant: Boolean,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val dismissHorizontalPx = with(density) { OriginalSnackbarDismissH.toPx() }
    val dismissVerticalPx = with(density) { OriginalSnackbarDismissV.toPx() }
    val offsetX = remember(entry) { Animatable(0f) }
    val offsetY = remember(entry) { Animatable(0f) }
    val motion = MaterialTheme.mioMotion
    val reducedMotion = LocalReducedMotion.current
    val snapBackSpec by rememberUpdatedState(
        if (instant) {
            snap<Float>()
        } else {
            motion.tweenSpec(
                OriginalSnackbarSnapBackMs,
                easing = FastOutSlowInEasing,
                reducedMotion = reducedMotion,
            )
        },
    )

    val semanticMod = if (active) {
        Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    } else {
        Modifier.clearAndSetSemantics {}
    }
    val gestureMod = if (active) {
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
                    val vertDismiss = if (top) offsetY.value < -dismissVerticalPx else offsetY.value > dismissVerticalPx
                    if (vertDismiss || abs(offsetX.value) > dismissHorizontalPx) {
                        state.dismiss(entry)
                    } else {
                        scope.launch { offsetX.animateTo(0f, snapBackSpec) }
                        scope.launch { offsetY.animateTo(0f, snapBackSpec) }
                    }
                },
                onDrag = { change, dragAmount ->
                    change.consume()
                    val opposingY = if (top) dragAmount.y > 0f else dragAmount.y < 0f
                    val stepY = if (opposingY) dragAmount.y * OriginalSnackbarDragResistance else dragAmount.y
                    scope.launch { offsetX.snapTo(offsetX.value + dragAmount.x) }
                    scope.launch { offsetY.snapTo(offsetY.value + stepY) }
                },
            )
        }
    } else {
        Modifier
    }

    val type = entry.notice.type
    val slot = if (type == AppSnackbarType.Success) SurfaceSlot.SnackbarSuccess else SurfaceSlot.SnackbarError
    val surfaceStyle = LocalSurfaceEngine.current.surface(slot, null)
    val accentColor = originalSnackbarAccent(type)
    val shape = MaterialTheme.mioShapes.shapeFor(OriginalSnackbarCorner)
    var overflowed by remember(entry.notice.message) { mutableStateOf(false) }
    val tapMod = if (overflowed) {
        Modifier.clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            role = Role.Button,
            onClick = { state.openDetail(entry) },
        )
    } else {
        Modifier
    }

    Box(
        modifier = semanticMod
            .then(gestureMod)
            .graphicsLayer {
                translationX = offsetX.value
                translationY = offsetY.value
                val hx = (abs(offsetX.value) / dismissHorizontalPx).coerceIn(0f, 1f)
                val vy = (if (top) -offsetY.value else offsetY.value).let { (it / dismissVerticalPx).coerceIn(0f, 1f) }
                alpha = (1f - maxOf(hx, vy) * OriginalSnackbarFadeDragFactor).coerceIn(OriginalSnackbarFadeMinAlpha, 1f)
            }
            .widthIn(max = OriginalSnackbarMaxWidth)
            .surface(surfaceStyle, shape)
            .clip(shape)
            .then(tapMod),
    ) {
        CompositionLocalProvider(LocalContentColor provides accentColor) {
            Row(
                modifier = Modifier.padding(horizontal = OriginalSnackbarPadH, vertical = OriginalSnackbarPadV),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(OriginalSnackbarGap),
            ) {
                OriginalSnackbarStatusBadge(type = type, accentColor = accentColor)
                Text(
                    text = entry.notice.message,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = OriginalSnackbarMaxLines,
                    overflow = TextOverflow.Ellipsis,
                    onTextLayout = { overflowed = it.hasVisualOverflow },
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (overflowed) {
                    val pillShape = LocalMioStyleKit.current.tokens.shapes.pill
                    val chipSurface = LocalSurfaceEngine.current.surface(SurfaceSlot.DialogInset, null)
                    Text(
                        text = stringResource(R.string.snackbar_view),
                        style = MaterialTheme.typography.labelMedium,
                        color = accentColor,
                        modifier = Modifier
                            .surface(chipSurface, pillShape)
                            .clip(pillShape)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                role = Role.Button,
                                onClick = { state.openDetail(entry) },
                            )
                            .padding(horizontal = OriginalSnackbarActionPadH, vertical = OriginalSnackbarActionPadV),
                    )
                }
            }
        }
    }
}

@Composable
private fun OriginalSnackbarStatusBadge(type: AppSnackbarType, accentColor: Color) {
    val pillShape = LocalMioStyleKit.current.tokens.shapes.pill
    val badgeSurface = LocalSurfaceEngine.current.surface(SurfaceSlot.DialogInset, null)
    Box(
        modifier = Modifier.size(OriginalSnackbarBadgeSize).surface(badgeSurface, pillShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = LocalMioIconPack.current.resolve(
                if (type == AppSnackbarType.Success) MioIconKey.Check else MioIconKey.Close,
            ),
            contentDescription = null,
            tint = accentColor,
            modifier = Modifier.size(OriginalSnackbarBadgeIconSize),
        )
    }
}

@Composable
private fun OriginalSnackbarDetailDialog(message: String, type: AppSnackbarType, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val accentColor = originalSnackbarAccent(type)
    val titleRes = if (type == AppSnackbarType.Success) R.string.snackbar_detail_title_success else R.string.snackbar_detail_title_error
    OriginalControlRenderer.AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(OriginalSnackbarGap)) {
                OriginalSnackbarStatusBadge(type = type, accentColor = accentColor)
                Text(text = stringResource(titleRes))
            }
        },
        text = {
            Box(modifier = Modifier.heightIn(max = OriginalSnackbarDetailMaxHeight).verticalScroll(rememberScrollState())) {
                SelectionContainer { Text(text = message, style = MaterialTheme.typography.bodyMedium) }
            }
        },
        dismissButton = {
            OriginalControlRenderer.TextButton(
                onClick = {
                    val clipboard = context.getSystemService(ClipboardManager::class.java)
                    clipboard?.setPrimaryClip(ClipData.newPlainText("mio-notice", message))
                    onDismiss()
                },
            ) { Text(stringResource(R.string.snackbar_copy)) }
        },
        confirmButton = {
            OriginalControlRenderer.TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) }
        },
    )
}

@Composable
private fun originalSnackbarAccent(type: AppSnackbarType): Color =
    if (type == AppSnackbarType.Success) MaterialTheme.extendColors.green9 else MaterialTheme.extendColors.red8
