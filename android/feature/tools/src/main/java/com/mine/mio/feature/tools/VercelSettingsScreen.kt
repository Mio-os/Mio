package com.mine.mio.feature.tools

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.theme.MioTheme
import org.koin.androidx.compose.koinViewModel

@Composable
fun VercelSettingsScreen(onBack: () -> Unit, viewModel: VercelSettingsViewModel = koinViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    VercelSettingsContent(state, onBack, viewModel::onEdit, viewModel::onSave, viewModel::onTest)
}

@Composable
private fun VercelSettingsContent(
    state: VercelSettingsUiState,
    onBack: () -> Unit,
    onEdit: (String) -> Unit,
    onSave: () -> Unit,
    onTest: () -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.tools_vercel_title),
        onBack = onBack,
        topBarActions = {
            MioTextButton(onClick = onSave, enabled = state.canSave) {
                Text(stringResource(R.string.tools_vercel_save))
            }
        },
    ) {
        EditorTextField(
            label = stringResource(R.string.tools_vercel_api_key),
            value = state.draft,
            onValueChange = onEdit,
            enabled = state.editable,
            visualTransformation = PasswordVisualTransformation(),
        )
        MioTextButton(onClick = onTest, enabled = state.canTest) {
            Text(stringResource(R.string.tools_vercel_test))
        }
        state.status?.let { Text(stringResource(it)) }
    }
}

@Preview(showBackground = true)
@Composable
private fun VercelSettingsPreview() {
    MioTheme {
        VercelSettingsContent(VercelSettingsUiState(loading = false), {}, {}, {}, {})
    }
}
