package com.mine.mio.core.designsystem.theme.style.packs.neumorphism.composite

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.window.DialogProperties
import com.mine.mio.core.designsystem.R
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.component.OptionPickerItem
import com.mine.mio.core.designsystem.component.SheetAction
import com.mine.mio.core.designsystem.component.entityAvatarStyle
import com.mine.mio.core.designsystem.theme.mioBaselines
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.packs.neumorphism.NeumorphismControlRenderer
import com.mine.mio.core.designsystem.theme.style.packs.neumorphism.neumorphismOuterShadowPadding
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import kotlin.math.abs
import kotlin.math.ceil

private val NeuOptionPickerMaxHeight = 420.dp
private val NeuActionSheetAvatarSize = 40.dp
private val NeuWheelItemHeight = 44.dp
private const val NeuWheelVisibleCount = 5
private val NeuWheelFadeHeight = 32.dp
private val NeuWheelHighlightRadius = 15.dp
private val NeuWheelHighlightPadH = 40.dp
private val NeuDatePickerMaxWidth = 360.dp
private val NeuDatePickerMaxHeight = 568.dp
private val NeuPickerButtonsPadH = 12.dp
private val NeuPickerButtonsPadBottom = 8.dp

@Composable
internal fun NeumorphismConfirmDialogImpl(
    title: String,
    message: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    confirmColor: Color,
) {
    val resolvedColor = if (confirmColor == Color.Unspecified) {
        MaterialTheme.styleColors.colorScheme.primary
    } else {
        confirmColor
    }
    NeumorphismControlRenderer.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            NeumorphismControlRenderer.TextButton(onClick = onConfirm) {
                Text(text = confirmLabel, color = resolvedColor)
            }
        },
        dismissButton = {
            NeumorphismControlRenderer.TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}

@Composable
internal fun NeumorphismTextInputDialogImpl(
    title: String,
    value: String,
    onValueChange: (String) -> Unit,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    label: String?,
    placeholder: String?,
    confirmEnabled: Boolean,
    keyboardType: KeyboardType,
    isError: Boolean,
    supportingText: String?,
) {
    val fieldState = rememberTextFieldState(initialText = value)
    val latestOnValueChange by rememberUpdatedState(onValueChange)
    var lastSynced by remember { mutableStateOf(fieldState.text.toString()) }
    LaunchedEffect(value) {
        if (value != fieldState.text.toString()) {
            lastSynced = value
            fieldState.edit {
                replace(0, length, value)
                selection = TextRange(value.length)
            }
        }
    }
    LaunchedEffect(Unit) {
        snapshotFlow { fieldState.text.toString() }.collect { next ->
            if (next != lastSynced) {
                lastSynced = next
                latestOnValueChange(next)
            }
        }
    }
    NeumorphismControlRenderer.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            NeumorphismControlRenderer.TextFieldFrame(
                modifier = Modifier.fillMaxWidth(),
                label = label,
                supportingText = supportingText,
                isError = isError,
            ) { fieldModifier, inlineLabel, inlineSupporting ->
                NeumorphismControlRenderer.OutlinedTextField(
                    state = fieldState,
                    modifier = fieldModifier.fillMaxWidth(),
                    label = inlineLabel,
                    placeholder = placeholder?.let { p -> { Text(p) } },
                    supportingText = inlineSupporting,
                    isError = isError,
                    keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
                    lineLimits = TextFieldLineLimits.SingleLine,
                )
            }
        },
        confirmButton = {
            NeumorphismControlRenderer.TextButton(onClick = onConfirm, enabled = confirmEnabled) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            NeumorphismControlRenderer.TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}

@Composable
internal fun NeumorphismSingleOptionPickerDialogImpl(
    title: String,
    options: List<OptionPickerItem>,
    selectedId: String?,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
    selectedIds: Set<String>?,
) {
    NeumorphismControlRenderer.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = NeuOptionPickerMaxHeight)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs),
            ) {
                if (options.isEmpty()) {
                    EmptyStateHint(
                        text = stringResource(R.string.common_empty),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = MaterialTheme.mioSpacing.m),
                        scrollable = false,
                    )
                } else {
                    options.forEach { option ->
                        NeumorphismEntityOptionRowImpl(
                            name = option.label,
                            selected = selectedIds?.contains(option.id) ?: (option.id == selectedId),
                            onClick = {
                                onSelect(option.id)
                                if (selectedIds == null) onDismiss()
                            },
                            modifier = Modifier,
                            subtitle = null,
                            icon = null,
                            subtitleMaxLines = 1,
                        )
                    }
                }
            }
        },
        confirmButton = {
            NeumorphismControlRenderer.TextButton(onClick = onDismiss) {
                Text(stringResource(if (selectedIds == null) R.string.common_cancel else R.string.common_close))
            }
        },
    )
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun NeumorphismWheelSheetImpl(
    title: String,
    entries: List<String>,
    initialIndex: Int,
    onConfirm: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    if (entries.isEmpty()) {
        val currentDismiss by rememberUpdatedState(onDismiss)
        LaunchedEffect(Unit) { currentDismiss() }
        return
    }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialIndex.coerceIn(0, entries.lastIndex))
    val snapBehavior = rememberSnapFlingBehavior(lazyListState = listState, snapPosition = SnapPosition.Center)
    val selectedIndex by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val center = (info.viewportStartOffset + info.viewportEndOffset) / 2f
            info.visibleItemsInfo.minByOrNull { abs(it.offset + it.size / 2f - center) }?.index ?: 0
        }
    }

    NeumorphismControlRenderer.ModalBottomSheet(
        onDismissRequest = onDismiss,
        dragHandle = { NeumorphismControlRenderer.SheetDragHandle() },
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.textColors.primary,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            NeumorphismWheelBody(
                entries = entries,
                listState = listState,
                flingBehavior = snapBehavior,
                selectedIndex = selectedIndex,
            )
            NeumorphismControlRenderer.Button(
                onClick = { onConfirm(selectedIndex) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = MaterialTheme.mioSpacing.l)
                    .padding(bottom = MaterialTheme.mioSpacing.xxl),
            ) {
                Text(stringResource(android.R.string.ok))
            }
        }
    }
}

@Composable
private fun NeumorphismWheelBody(
    entries: List<String>,
    listState: LazyListState,
    flingBehavior: FlingBehavior,
    selectedIndex: Int,
) {
    val density = LocalDensity.current
    val titleLineHeight = MaterialTheme.typography.titleLarge.lineHeight
    val bodyLineHeight = MaterialTheme.typography.bodyLarge.lineHeight
    val scaledLineDp = maxOf(
        if (titleLineHeight.isSpecified) with(density) { ceil(titleLineHeight.toPx()).toDp() } else 0.dp,
        if (bodyLineHeight.isSpecified) with(density) { ceil(bodyLineHeight.toPx()).toDp() } else 0.dp,
    )
    val itemHeight = maxOf(NeuWheelItemHeight, scaledLineDp + MaterialTheme.mioSpacing.s)
    val viewportHeight = itemHeight * NeuWheelVisibleCount

    Box(
        modifier = Modifier.fillMaxWidth().height(viewportHeight),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = NeuWheelHighlightPadH)
                .height(itemHeight)
                .surface(
                    LocalSurfaceEngine.current.surface(SurfaceSlot.ControlInset, null),
                    LocalMioStyleKit.current.shapes.shapeFor(NeuWheelHighlightRadius),
                ),
        )
        LazyColumn(
            state = listState,
            flingBehavior = flingBehavior,
            contentPadding = PaddingValues(vertical = (viewportHeight - itemHeight) / 2),
            modifier = Modifier.fillMaxWidth(),
        ) {
            itemsIndexed(entries, key = { idx, label -> "$idx:$label" }) { index, label ->
                Box(
                    modifier = Modifier.fillMaxWidth().height(itemHeight),
                    contentAlignment = Alignment.Center,
                ) {
                    val selected = index == selectedIndex
                    Text(
                        text = label,
                        style = if (selected) MaterialTheme.typography.titleLarge else MaterialTheme.typography.bodyLarge,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) MaterialTheme.textColors.primary else MaterialTheme.textColors.secondary,
                        maxLines = 1,
                    )
                }
            }
        }
        NeumorphismWheelFadeMask(atTop = true)
        NeumorphismWheelFadeMask(atTop = false)
    }
}

@Composable
private fun BoxScope.NeumorphismWheelFadeMask(atTop: Boolean) {
    val sheetColor = LocalSurfaceEngine.current.dialogContainerColor()
    val brush = if (atTop) {
        Brush.verticalGradient(listOf(sheetColor, sheetColor.copy(alpha = 0f)))
    } else {
        Brush.verticalGradient(listOf(sheetColor.copy(alpha = 0f), sheetColor))
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(NeuWheelFadeHeight)
            .align(if (atTop) Alignment.TopCenter else Alignment.BottomCenter)
            .drawBehind { drawRect(brush) },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NeumorphismEntityActionSheetImpl(
    title: String,
    actions: List<SheetAction>,
    onDismiss: () -> Unit,
    avatarText: String?,
    avatarImage: String?,
    onAvatarClick: (() -> Unit)?,
) {
    val scheme = MaterialTheme.styleColors.colorScheme
    NeumorphismControlRenderer.ModalBottomSheet(
        onDismissRequest = onDismiss,
        dragHandle = { NeumorphismControlRenderer.SheetDragHandle() },
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(bottom = MaterialTheme.mioSpacing.xl)) {
            if (avatarText == null) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(horizontal = MaterialTheme.mioSpacing.l, vertical = MaterialTheme.mioSpacing.s),
                )
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = MaterialTheme.mioSpacing.l, vertical = MaterialTheme.mioSpacing.s),
                    horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.m),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val avatarMod = if (onAvatarClick != null) {
                        Modifier.clip(LocalMioStyleKit.current.tokens.shapes.avatar).clickable(onClick = onAvatarClick)
                    } else {
                        Modifier
                    }
                    NeumorphismEntityIconImpl(
                        name = avatarText,
                        modifier = avatarMod,
                        image = avatarImage,
                        type = null,
                        style = entityAvatarStyle(NeuActionSheetAvatarSize),
                        contentDescription = null,
                    )
                    Text(text = title, style = MaterialTheme.typography.titleMedium)
                }
            }
            NeumorphismControlRenderer.Divider(modifier = Modifier.padding(vertical = MaterialTheme.mioSpacing.s))
            actions.forEach { action ->
                NeumorphismControlRenderer.ListItem(
                    headlineContent = {
                        Text(
                            text = action.label,
                            color = if (action.destructive) MaterialTheme.textColors.danger else Color.Unspecified,
                        )
                    },
                    leadingContent = {
                        Icon(
                            imageVector = action.icon,
                            contentDescription = null,
                            tint = if (action.destructive) scheme.error else scheme.primary,
                        )
                    },
                    modifier = Modifier.clickable(onClick = action.onClick),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NeumorphismDatePickerDialogImpl(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier,
    dismissButton: (@Composable () -> Unit)?,
    shape: Shape?,
    properties: DialogProperties,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!LocalNavForeground.current) return
    val resolvedShape = shape ?: MaterialTheme.mioShapes.overlay
    val surfaceStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.DialogSurface, null)
    val shadowPad = neumorphismOuterShadowPadding(surfaceStyle.outerShadows)
    BasicAlertDialog(onDismissRequest = onDismissRequest, properties = properties) {
        Box(modifier = Modifier.padding(shadowPad)) {
            Box(
                modifier = modifier
                    .padding(horizontal = MaterialTheme.mioSpacing.pageSideInset)
                    .widthIn(min = MaterialTheme.mioBaselines.dialogMinWidth, max = NeuDatePickerMaxWidth)
                    .heightIn(max = NeuDatePickerMaxHeight)
                    .surface(surfaceStyle, resolvedShape, hazeState = null),
                propagateMinConstraints = true,
            ) {
                Column(
                    modifier = Modifier.clip(resolvedShape),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Box(modifier = Modifier.weight(1f, fill = false)) { Column(content = content) }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                start = NeuPickerButtonsPadH,
                                end = NeuPickerButtonsPadH,
                                bottom = NeuPickerButtonsPadBottom,
                            ),
                        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        dismissButton?.invoke()
                        confirmButton()
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NeumorphismTimePickerDialogImpl(
    state: TimePickerState,
    onDismissRequest: () -> Unit,
    onConfirm: (hour: Int, minute: Int) -> Unit,
    modifier: Modifier,
    title: String?,
    confirmText: String?,
    dismissText: String?,
    shape: Shape?,
    properties: DialogProperties,
) {
    if (!LocalNavForeground.current) return
    val resolvedConfirm = confirmText ?: stringResource(R.string.dir_browser_confirm)
    val resolvedDismiss = dismissText ?: stringResource(R.string.common_cancel)
    NeumorphismControlRenderer.AlertDialog(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        shape = shape ?: MaterialTheme.mioShapes.overlay,
        properties = properties,
        title = title?.let { label -> { Text(label) } },
        text = {
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                NeumorphismControlRenderer.TimePicker(state = state)
            }
        },
        confirmButton = {
            NeumorphismControlRenderer.TextButton(
                onClick = {
                    onConfirm(state.hour, state.minute)
                    onDismissRequest()
                },
            ) { Text(resolvedConfirm) }
        },
        dismissButton = {
            NeumorphismControlRenderer.TextButton(onClick = onDismissRequest) { Text(resolvedDismiss) }
        },
    )
}
