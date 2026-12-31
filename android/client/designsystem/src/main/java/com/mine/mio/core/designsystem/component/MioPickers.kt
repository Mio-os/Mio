package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.DatePickerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.DialogProperties
import com.mine.mio.core.designsystem.R
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit

/**
 * 全站标准日期选择弹窗薄封装（状态驱动版）：
 * 委托槽位版 `MioDatePickerDialog` -> `LocalMioStyleKit.current.compositeRenderer.DatePickerDialog`。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MioDatePickerDialog(
    state: DatePickerState,
    onDismissRequest: () -> Unit,
    onConfirm: (Long) -> Unit,
    modifier: Modifier = Modifier,
    confirmText: String = stringResource(R.string.dir_browser_confirm),
    dismissText: String = stringResource(R.string.common_cancel),
    shape: Shape? = null,
    properties: DialogProperties = DialogProperties(usePlatformDefaultWidth = false),
) {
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
        LocalMioStyleKit.current.controlRenderer.DatePicker(state = state)
    }
}

/**
 * 全站标准日期选择弹窗唯一 A 类门面（派发至 `StylePack.compositeRenderer.DatePickerDialog`）。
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
    LocalMioStyleKit.current.compositeRenderer.DatePickerDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = confirmButton,
        modifier = modifier,
        dismissButton = dismissButton,
        shape = shape,
        properties = properties,
        content = content,
    )
}

/**
 * 全站标准时间选择弹窗唯一 A 类门面（派发至 `StylePack.compositeRenderer.TimePickerDialog`）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MioTimePickerDialog(
    state: TimePickerState,
    onDismissRequest: () -> Unit,
    onConfirm: (hour: Int, minute: Int) -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    confirmText: String = stringResource(R.string.dir_browser_confirm),
    dismissText: String = stringResource(R.string.common_cancel),
    shape: Shape? = null,
    properties: DialogProperties = DialogProperties(),
) {
    if (!LocalNavForeground.current) return
    LocalMioStyleKit.current.compositeRenderer.TimePickerDialog(
        state = state,
        onDismissRequest = onDismissRequest,
        onConfirm = onConfirm,
        modifier = modifier,
        title = title,
        confirmText = confirmText,
        dismissText = dismissText,
        shape = shape,
        properties = properties,
    )
}
