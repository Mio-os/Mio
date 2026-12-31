package com.mine.mio.core.designsystem.theme.style.packs.debug.eink

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.core.snap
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
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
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
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.R
import com.mine.mio.core.designsystem.component.AppSnackbarEntry
import com.mine.mio.core.designsystem.component.AppSnackbarPlacement
import com.mine.mio.core.designsystem.component.AppSnackbarState
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.runSnackbarCountdown
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.extendColors
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.packs.debug.DevEinkControlRenderer
import com.mine.mio.core.designsystem.theme.style.surface
import kotlinx.coroutines.launch
import kotlin.math.abs

private val EinkSnackbarOuterH = 16.dp
private val EinkSnackbarOuterV = 12.dp
private val EinkSnackbarMaxWidth = 360.dp
private val EinkSnackbarPadH = 14.dp
private val EinkSnackbarPadV = 10.dp
private val EinkSnackbarGap = 10.dp
private val EinkSnackbarBadgeSize = 24.dp
private val EinkSnackbarBadgeIconSize = 14.dp
private val EinkSnackbarActionPadH = 10.dp
private val EinkSnackbarActionPadV = 4.dp
private val EinkSnackbarDismissH = 88.dp
private val EinkSnackbarDismissV = 40.dp
private val EinkSnackbarDetailMaxHeight = 360.dp
private const val EinkSnackbarMaxLines = 2
private const val EinkSnackbarDragResistance = 0.22f

@Composable
internal fun DevEinkSnackbarHostImpl(
    state: AppSnackbarState,
    modifier: Modifier,
    placement: AppSnackbarPlacement,
) {
    val current = state.current
    val transition = updateTransition(current, label = "DevEinkSnackbar")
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

    Box(
        modifier = modifier
            .fillMaxWidth()
            .then(safeArea)
            .padding(horizontal = EinkSnackbarOuterH, vertical = EinkSnackbarOuterV),
        contentAlignment = if (top) Alignment.TopCenter else Alignment.BottomCenter,
    ) {
        transition.AnimatedContent(
            contentAlignment = if (top) Alignment.TopCenter else Alignment.BottomCenter,
            transitionSpec = {
                (EnterTransition.None togetherWith ExitTransition.None).using(
                    SizeTransform(clip = false, sizeAnimationSpec = { _, _ -> snap() }),
                )
            },
        ) { entry ->
            if (entry != null) {
                DevEinkSnackbarBox(state, entry, active = entry === current, top = top)
            }
        }
    }

    if (current != null && current.detailOpen) {
        DevEinkSnackbarDetailDialog(
            message = current.notice.message,
            type = current.notice.type,
            onDismiss = { state.closeDetail(current, dismissEntry = true) },
        )
    }
}

@Composable
private fun DevEinkSnackbarBox(
    state: AppSnackbarState,
    entry: AppSnackbarEntry,
    active: Boolean,
    top: Boolean,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val dismissHorizontalPx = with(density) { EinkSnackbarDismissH.toPx() }
    val dismissVerticalPx = with(density) { EinkSnackbarDismissV.toPx() }
    val offsetX = remember(entry) { Animatable(0f) }
    val offsetY = remember(entry) { Animatable(0f) }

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
                    scope.launch { offsetX.snapTo(0f); offsetY.snapTo(0f) }
                },
                onDragEnd = {
                    state.setDragging(entry, false)
                    val vertDismiss = if (top) offsetY.value < -dismissVerticalPx else offsetY.value > dismissVerticalPx
                    if (vertDismiss || abs(offsetX.value) > dismissHorizontalPx) {
                        state.dismiss(entry)
                    } else {
                        scope.launch { offsetX.snapTo(0f); offsetY.snapTo(0f) }
                    }
                },
                onDrag = { change, dragAmount ->
                    change.consume()
                    val opposingY = if (top) dragAmount.y > 0f else dragAmount.y < 0f
                    val stepY = if (opposingY) dragAmount.y * EinkSnackbarDragResistance else dragAmount.y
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
    val accentColor = devEinkSnackbarAccent(type)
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
            }
            .widthIn(max = EinkSnackbarMaxWidth)
            .surface(surfaceStyle, RectangleShape, hazeState = null)
            .then(tapMod),
    ) {
        CompositionLocalProvider(LocalContentColor provides accentColor) {
            Row(
                modifier = Modifier.padding(horizontal = EinkSnackbarPadH, vertical = EinkSnackbarPadV),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(EinkSnackbarGap),
            ) {
                DevEinkSnackbarStatusBadge(type = type, accentColor = accentColor)
                Text(
                    text = entry.notice.message,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = EinkSnackbarMaxLines,
                    overflow = TextOverflow.Ellipsis,
                    onTextLayout = { overflowed = it.hasVisualOverflow },
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (overflowed) {
                    val chipSurface = LocalSurfaceEngine.current.surface(SurfaceSlot.DialogInset, null)
                    Text(
                        text = stringResource(R.string.snackbar_view),
                        style = MaterialTheme.typography.labelMedium,
                        color = accentColor,
                        modifier = Modifier
                            .surface(chipSurface, RectangleShape, hazeState = null)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                role = Role.Button,
                                onClick = { state.openDetail(entry) },
                            )
                            .padding(horizontal = EinkSnackbarActionPadH, vertical = EinkSnackbarActionPadV),
                    )
                }
            }
        }
    }
}

@Composable
private fun DevEinkSnackbarStatusBadge(type: AppSnackbarType, accentColor: Color) {
    val badgeSurface = LocalSurfaceEngine.current.surface(SurfaceSlot.DialogInset, null)
    Box(
        modifier = Modifier
            .size(EinkSnackbarBadgeSize)
            .surface(badgeSurface, RectangleShape, hazeState = null),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = LocalMioIconPack.current.resolve(
                if (type == AppSnackbarType.Success) MioIconKey.Check else MioIconKey.Close,
            ),
            contentDescription = null,
            tint = accentColor,
            modifier = Modifier.size(EinkSnackbarBadgeIconSize),
        )
    }
}

@Composable
private fun DevEinkSnackbarDetailDialog(message: String, type: AppSnackbarType, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val accentColor = devEinkSnackbarAccent(type)
    val titleRes = if (type == AppSnackbarType.Success) R.string.snackbar_detail_title_success else R.string.snackbar_detail_title_error
    DevEinkControlRenderer.AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(EinkSnackbarGap)) {
                DevEinkSnackbarStatusBadge(type = type, accentColor = accentColor)
                Text(text = stringResource(titleRes))
            }
        },
        text = {
            Box(modifier = Modifier.heightIn(max = EinkSnackbarDetailMaxHeight).verticalScroll(rememberScrollState())) {
                SelectionContainer { Text(text = message, style = MaterialTheme.typography.bodyMedium) }
            }
        },
        dismissButton = {
            DevEinkControlRenderer.TextButton(
                onClick = {
                    val clipboard = context.getSystemService(ClipboardManager::class.java)
                    clipboard?.setPrimaryClip(ClipData.newPlainText("mio-notice", message))
                    onDismiss()
                },
            ) { Text(stringResource(R.string.snackbar_copy)) }
        },
        confirmButton = {
            DevEinkControlRenderer.TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) }
        },
    )
}

@Composable
private fun devEinkSnackbarAccent(type: AppSnackbarType): Color =
    if (type == AppSnackbarType.Success) MaterialTheme.extendColors.green9 else MaterialTheme.extendColors.red8
