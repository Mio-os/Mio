package com.mine.mio.feature.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.ThemeColorMode
import com.mine.mio.core.model.ThemeSpec
import com.mine.mio.core.model.ThemeVariant
import com.mine.mio.core.model.newCustomThemeTemplate
import com.mine.mio.feature.settings.component.ColorPolicyNoticeBanner
import com.mine.mio.feature.settings.component.SeedColorRow
import com.mine.mio.feature.settings.component.ThemeColorPickerPanel
import com.mine.mio.feature.settings.component.ThemeSchemeSettings
import com.mine.mio.feature.settings.component.ThemeVariantSelector
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf
import com.mine.mio.core.designsystem.component.MioButton

@Composable
fun SettingsThemeCreateScreen(
    colorMode: ThemeColorMode,
    onBack: () -> Unit,
    viewModel: SettingsThemeCreateViewModel = koinViewModel(parameters = { parametersOf(colorMode) }),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    BackHandler(enabled = state.isSaving && com.mine.mio.core.designsystem.component.LocalNavForeground.current) {}
    LaunchedEffect(state.isSaved) { if (state.isSaved) onBack() }
    SettingsThemeCreateScreenContent(
        state = state,
        onBack = { if (!state.isSaving) onBack() },
        onNameChange = viewModel::onNameChange,
        onSeedSelect = viewModel::onSeedSelect,
        onSeedChange = viewModel::onSeedChange,
        onSpecChange = viewModel::onSpecChange,
        onVariantChange = viewModel::onVariantChange,
        onContrastChange = viewModel::onContrastChange,
        onCreate = viewModel::onCreate,
    )
}

@Composable
internal fun SettingsThemeCreateScreenContent(
    state: SettingsThemeCreateUiState,
    onBack: () -> Unit = {},
    onNameChange: (String) -> Unit = {},
    onSeedSelect: (Int) -> Unit = {},
    onSeedChange: (Long) -> Unit = {},
    onSpecChange: (ThemeSpec) -> Unit = {},
    onVariantChange: (ThemeVariant) -> Unit = {},
    onContrastChange: (Double) -> Unit = {},
    onCreate: () -> Unit = {},
) {
    val theme = state.theme
    SettingsPage(
        title = stringResource(R.string.settings_theme_create),
        onBack = onBack,
        topBarActions = {
            if (!state.isSaving) {
                if (theme.colorMode == ThemeColorMode.One) {
                    ThemeVariantSelector(variant = theme.variant, onVariantChange = onVariantChange)
                }
                ThemeSchemeSettings(
                    colorMode = theme.colorMode,
                    spec = theme.spec,
                    contrastLevel = theme.contrastLevel,
                    onSpecChange = onSpecChange,
                    onContrastChange = onContrastChange,
                )
            }
        },
    ) {
        ColorPolicyNoticeBanner(policy = LocalMioStyleKit.current.colorPolicy)
        EditorTextField(
            label = stringResource(R.string.settings_theme_name),
            value = theme.name,
            onValueChange = onNameChange,
            enabled = !state.isSaving,
        )
        SeedColorRow(theme.seedColorsArgb, state.selectedSeed, onSeedSelect)
        ThemeColorPickerPanel(
            key = state.selectedSeed,
            color = Color(theme.seedColorsArgb[state.selectedSeed]),
            onColorChange = { onSeedChange(it.toArgb().toLong() and 0xFFFFFFFFL) },
        )
        if (state.saveFailed) {
            Text(stringResource(R.string.settings_theme_save_failed), color = MaterialTheme.textColors.danger)
        }
        MioButton(onClick = onCreate, enabled = state.canCreate, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.settings_theme_create_action))
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun SettingsThemeCreateScreenPreview() {
    MioTheme {
        SettingsThemeCreateScreenContent(SettingsThemeCreateUiState(newCustomThemeTemplate(ThemeColorMode.Three)))
    }
}
