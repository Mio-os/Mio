package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.mine.mio.core.designsystem.R
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.mioShapes

private val DatePickerDialogMaxWidth = 360.dp
private val DatePickerDialogMaxHeight = 568.dp
private val PickerButtonsHorizontalPadding = 12.dp
private val PickerButtonsBottomPadding = 8.dp
private const val DefaultPickerConfirmText = "确定"

/**
 * 全站标准日期选择弹窗薄封装（状态驱动版）：
 * 最外层内置 `LocalNavForeground` 后台守卫，消费 `MaterialTheme.mioShapes.overlay`、
 * `SurfaceSlot.DialogSurface` 与 `MioTextButton`。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MioDatePickerDialog(
    state: DatePickerState,
    onDismissRequest: () -> Unit,
    onConfirm: (Long) -> Unit,
    modifier: Modifier = Modifier,
    confirmText: String = DefaultPickerConfirmText,
    dismissText: String = stringResource(R.string.common_cancel),
    shape: Shape? = null,
    properties: DialogProperties = DialogProperties(usePlatformDefaultWidth = false),
) {
    if (!LocalNavForeground.current) return
    val selection = state.selectedDateMillis
    MioDatePickerDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = {
            MioTextButton(
                enabled = selection != null,
                onClick = {
                    selection?.let(onConfirm)
                    onDismissRequest()
                },
            ) {
                Text(confirmText)
            }
        },
        modifier = modifier,
        dismissButton = {
            MioTextButton(onClick = onDismissRequest) {
                Text(dismissText)
            }
        },
        shape = shape,
        properties = properties,
    ) {
        DatePicker(
            state = state,
            colors = DatePickerDefaults.colors(containerColor = Color.Transparent),
        )
    }
}

/**
 * 全站标准日期选择弹窗薄封装（插槽扩展版）：
 * 最外层内置 `LocalNavForeground` 后台守卫，复用 `MioSurfaceDialog` 消费 `SurfaceSlot.DialogSurface`
 * 与 `MaterialTheme.mioShapes.overlay`。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MioDatePickerDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    shape: Shape? = null,
    properties: DialogProperties = DialogProperties(usePlatformDefaultWidth = false),
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!LocalNavForeground.current) return
    MioSurfaceDialog(
        onDismissRequest = onDismissRequest,
        modifier = modifier
            .padding(horizontal = Dimens.pageSideInset)
            .widthIn(min = Dimens.dialogMinWidth, max = DatePickerDialogMaxWidth)
            .heightIn(max = DatePickerDialogMaxHeight),
        shape = shape ?: MaterialTheme.mioShapes.overlay,
        properties = properties,
    ) {
        Column(verticalArrangement = Arrangement.SpaceBetween) {
            Box(modifier = Modifier.weight(1f, fill = false)) {
                Column(content = content)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = PickerButtonsHorizontalPadding,
                        end = PickerButtonsHorizontalPadding,
                        bottom = PickerButtonsBottomPadding,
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

/**
 * 全站标准时间选择弹窗薄封装：
 * 最外层内置 `LocalNavForeground` 后台守卫，复用 `MioAlertDialog`（消费 `SurfaceSlot.DialogSurface`
 * 与 `MaterialTheme.mioShapes.overlay`）及 `MioTextButton`。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MioTimePickerDialog(
    state: TimePickerState,
    onDismissRequest: () -> Unit,
    onConfirm: (hour: Int, minute: Int) -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    confirmText: String = DefaultPickerConfirmText,
    dismissText: String = stringResource(R.string.common_cancel),
    shape: Shape? = null,
    properties: DialogProperties = DialogProperties(),
) {
    if (!LocalNavForeground.current) return
    MioAlertDialog(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        shape = shape ?: MaterialTheme.mioShapes.overlay,
        properties = properties,
        title = title?.let { label -> { Text(label) } },
        text = {
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                TimePicker(state = state)
            }
        },
        confirmButton = {
            MioTextButton(
                onClick = {
                    onConfirm(state.hour, state.minute)
                    onDismissRequest()
                },
            ) {
                Text(confirmText)
            }
        },
        dismissButton = {
            MioTextButton(onClick = onDismissRequest) {
                Text(dismissText)
            }
        },
    )
}
