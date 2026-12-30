package com.mine.mio.feature.settings.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.feature.settings.R
import com.mine.mio.feature.settings.ServerNodeEditorState
import com.mine.mio.core.designsystem.component.MioAlertDialog
import com.mine.mio.core.designsystem.component.MioLoadingIndicator
import com.mine.mio.core.designsystem.component.MioTextButton

private val ProbeSpinnerSize = 14.dp
private val ProbeSpinnerStroke = 2.dp

@Composable
internal fun ServerNodeEditorDialog(
    state: ServerNodeEditorState,
    onNameChange: (String) -> Unit,
    onUrlChange: (String) -> Unit,
    onTokenChange: (String) -> Unit,
    onTestConnection: () -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val busy = state.testing || state.saving
    MioAlertDialog(
        onDismissRequest = { if (!state.saving) onDismiss() },
        title = {
            Text(
                stringResource(
                    if (state.editingId == null) R.string.settings_server_node_add else R.string.settings_server_node_edit,
                ),
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
            ) {
                EditorTextField(
                    label = stringResource(R.string.settings_server_node_name),
                    value = state.name,
                    onValueChange = onNameChange,
                    enabled = !busy,
                )
                EditorTextField(
                    label = stringResource(R.string.settings_server_node_url),
                    value = state.baseUrl,
                    onValueChange = onUrlChange,
                    enabled = !busy,
                )
                EditorTextField(
                    label = stringResource(R.string.settings_server_node_token),
                    value = state.token,
                    onValueChange = onTokenChange,
                    placeholder = if (state.hasExistingToken) stringResource(R.string.settings_server_node_token_saved) else null,
                    enabled = !busy,
                    visualTransformation = PasswordVisualTransformation(),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
                ) {
                    MioTextButton(
                        onClick = onTestConnection,
                        enabled = !busy && state.baseUrl.isNotBlank(),
                    ) {
                        if (state.testing) {
                            MioLoadingIndicator(
                                size = ProbeSpinnerSize,
                                strokeWidth = ProbeSpinnerStroke,
                            )
                            Spacer(Modifier.width(Dimens.spacingXs))
                        }
                        Text(stringResource(R.string.settings_server_node_test))
                    }
                    state.probeMessage?.let { msg ->
                        Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.styleColors.colorScheme.primary)
                    }
                }
                state.errorMessage?.let { err ->
                    Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.styleColors.colorScheme.error)
                }
            }
        },
        confirmButton = {
            MioTextButton(
                onClick = onConfirm,
                enabled = !busy && state.baseUrl.isNotBlank(),
            ) {
                Text(stringResource(R.string.settings_theme_save))
            }
        },
        dismissButton = {
            MioTextButton(onClick = onDismiss, enabled = !state.saving) {
                Text(stringResource(R.string.settings_server_node_cancel))
            }
        },
    )
}

@Preview(showBackground = true)
@Composable
private fun ServerNodeEditorDialogPreview() {
    MioTheme {
        ServerNodeEditorDialog(
            state = ServerNodeEditorState(name = "家用电脑", baseUrl = "http://192.168.1.5:8765"),
            onNameChange = {},
            onUrlChange = {},
            onTokenChange = {},
            onTestConnection = {},
            onConfirm = {},
            onDismiss = {},
        )
    }
}
