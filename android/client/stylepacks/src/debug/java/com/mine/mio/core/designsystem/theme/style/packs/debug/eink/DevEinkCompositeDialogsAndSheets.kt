package com.mine.mio.core.designsystem.theme.style.packs.debug.eink

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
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
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.packs.debug.DevEinkControlRenderer
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import kotlin.math.abs
import kotlin.math.ceil

private val EinkOptionPickerMaxHeight = 420.dp
private val EinkActionSheetAvatarSize = 40.dp
private val EinkWheelItemHeight = 44.dp
private const val EinkWheelVisibleCount = 5
private val EinkWheelHighlightPadH = 32.dp
private val EinkDatePickerMaxWidth = 360.dp
private val EinkDatePickerMaxHeight = 568.dp
private val EinkPickerButtonsPadH = 12.dp
private val EinkPickerButtonsPadBottom = 8.dp

@Composable
internal fun DevEinkConfirmDialogImpl(
    title: String,
    message: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    confirmColor: Color,
) {
    val resolvedColor = if (confirmColor == Color.Unspecified) {
        MaterialTheme.styleColors.colorScheme.onSurface
    } else {
        confirmColor
    }
    DevEinkControlRenderer.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            DevEinkControlRenderer.TextButton(onClick = onConfirm) {
                Text(text = confirmLabel, color = resolvedColor)
            }
        },
        dismissButton = {
            DevEinkControlRenderer.TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}

@Composable
internal fun DevEinkTextInputDialogImpl(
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
    DevEinkControlRenderer.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            DevEinkControlRenderer.TextFieldFrame(
                modifier = Modifier.fillMaxWidth(),
                label = label,
                supportingText = supportingText,
                isError = isError,
            ) { fieldModifier, inlineLabel, inlineSupporting ->
                DevEinkControlRenderer.OutlinedTextField(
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
            DevEinkControlRenderer.TextButton(onClick = onConfirm, enabled = confirmEnabled) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            DevEinkControlRenderer.TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}

@Composable
internal fun DevEinkSingleOptionPickerDialogImpl(
    title: String,
    options: List<OptionPickerItem>,
    selectedId: String?,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
    selectedIds: Set<String>?,
) {
    DevEinkControlRenderer.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = EinkOptionPickerMaxHeight)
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
                        DevEinkEntityOptionRowImpl(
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
            DevEinkControlRenderer.TextButton(onClick = onDismiss) {
                Text(stringResource(if (selectedIds == null) R.string.common_cancel else R.string.common_close))
            }
        },
    )
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun DevEinkWheelSheetImpl(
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

    DevEinkControlRenderer.ModalBottomSheet(
        onDismissRequest = onDismiss,
        dragHandle = { DevEinkControlRenderer.SheetDragHandle() },
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.textColors.primary,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            DevEinkWheelBody(entries, listState, snapBehavior, selectedIndex)
            DevEinkControlRenderer.Button(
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
private fun DevEinkWheelBody(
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
    val itemHeight = maxOf(EinkWheelItemHeight, scaledLineDp + MaterialTheme.mioSpacing.s)
    val viewportHeight = itemHeight * EinkWheelVisibleCount

    Box(modifier = Modifier.fillMaxWidth().height(viewportHeight), contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = EinkWheelHighlightPadH)
                .height(itemHeight)
                .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.ControlInset, null), RectangleShape, hazeState = null),
        )
        LazyColumn(
            state = listState,
            flingBehavior = flingBehavior,
            contentPadding = PaddingValues(vertical = (viewportHeight - itemHeight) / 2),
            modifier = Modifier.fillMaxWidth(),
        ) {
            itemsIndexed(entries, key = { idx, label -> "$idx:$label" }) { index, label ->
                Box(modifier = Modifier.fillMaxWidth().height(itemHeight), contentAlignment = Alignment.Center) {
                    val selected = index == selectedIndex
                    Text(
                        text = label,
                        style = if (selected) MaterialTheme.typography.titleLarge else MaterialTheme.typography.bodyLarge,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        color = if (selected) MaterialTheme.textColors.primary else MaterialTheme.textColors.secondary,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DevEinkEntityActionSheetImpl(
    title: String,
    actions: List<SheetAction>,
    onDismiss: () -> Unit,
    avatarText: String?,
    avatarImage: String?,
    onAvatarClick: (() -> Unit)?,
) {
    val scheme = MaterialTheme.styleColors.colorScheme
    DevEinkControlRenderer.ModalBottomSheet(
        onDismissRequest = onDismiss,
        dragHandle = { DevEinkControlRenderer.SheetDragHandle() },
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
                    val avatarMod = if (onAvatarClick != null) Modifier.clickable(onClick = onAvatarClick) else Modifier
                    DevEinkEntityIconImpl(
                        name = avatarText,
                        modifier = avatarMod,
                        image = avatarImage,
                        type = null,
                        style = entityAvatarStyle(EinkActionSheetAvatarSize),
                        contentDescription = null,
                    )
                    Text(text = title, style = MaterialTheme.typography.titleMedium)
                }
            }
            DevEinkControlRenderer.Divider(modifier = Modifier.padding(vertical = MaterialTheme.mioSpacing.s))
            actions.forEach { action ->
                DevEinkControlRenderer.ListItem(
                    headlineContent = {
                        Text(
                            text = action.label,
                            fontWeight = if (action.destructive) FontWeight.Bold else FontWeight.Normal,
                            color = scheme.onSurface,
                        )
                    },
                    leadingContent = {
                        Icon(
                            imageVector = action.icon,
                            contentDescription = null,
                            tint = scheme.onSurface,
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
internal fun DevEinkDatePickerDialogImpl(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier,
    dismissButton: (@Composable () -> Unit)?,
    properties: DialogProperties,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!LocalNavForeground.current) return
    val surfaceStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.DialogSurface, null)
    BasicAlertDialog(onDismissRequest = onDismissRequest, properties = properties) {
        Box(
            modifier = modifier
                .padding(horizontal = MaterialTheme.mioSpacing.pageSideInset)
                .widthIn(min = MaterialTheme.mioBaselines.dialogMinWidth, max = EinkDatePickerMaxWidth)
                .heightIn(max = EinkDatePickerMaxHeight)
                .surface(surfaceStyle, RectangleShape, hazeState = null),
            propagateMinConstraints = true,
        ) {
            Column(verticalArrangement = Arrangement.SpaceBetween) {
                Box(modifier = Modifier.weight(1f, fill = false)) { Column(content = content) }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            start = EinkPickerButtonsPadH,
                            end = EinkPickerButtonsPadH,
                            bottom = EinkPickerButtonsPadBottom,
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DevEinkTimePickerDialogImpl(
    state: TimePickerState,
    onDismissRequest: () -> Unit,
    onConfirm: (hour: Int, minute: Int) -> Unit,
    modifier: Modifier,
    title: String?,
    confirmText: String?,
    dismissText: String?,
    properties: DialogProperties,
) {
    if (!LocalNavForeground.current) return
    val resolvedConfirm = confirmText ?: stringResource(R.string.dir_browser_confirm)
    val resolvedDismiss = dismissText ?: stringResource(R.string.common_cancel)
    DevEinkControlRenderer.AlertDialog(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        shape = RectangleShape,
        properties = properties,
        title = title?.let { label -> { Text(label) } },
        text = {
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                DevEinkControlRenderer.TimePicker(state = state)
            }
        },
        confirmButton = {
            DevEinkControlRenderer.TextButton(
                onClick = {
                    onConfirm(state.hour, state.minute)
                    onDismissRequest()
                },
            ) { Text(resolvedConfirm) }
        },
        dismissButton = {
            DevEinkControlRenderer.TextButton(onClick = onDismissRequest) { Text(resolvedDismiss) }
        },
    )
}
