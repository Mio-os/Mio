package com.mine.mio.feature.settings

import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.SettingsTabsPage
import com.mine.mio.core.designsystem.theme.ColorCatalogFacade
import com.mine.mio.core.designsystem.theme.ColorPolicy
import com.mine.mio.core.designsystem.theme.ColorSchemeArgbSize
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.ThemeColorSlot
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.CustomTheme
import com.mine.mio.feature.settings.component.ColorPolicyNoticeBanner
import com.mine.mio.feature.settings.component.ThemeEditorPreview
import com.mine.mio.feature.settings.component.ThemePaletteGrid
import com.mine.mio.feature.settings.component.ThemeSlotColorSheet
import com.mine.mio.feature.settings.component.rememberSettingsColorCatalog
import com.mine.mio.feature.settings.component.themePaletteGroups
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
fun SettingsThemeEditScreen(
    themeId: String,
    onBack: () -> Unit,
    viewModel: SettingsThemeEditViewModel = koinViewModel(parameters = { parametersOf(themeId) }),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    BackHandler(enabled = state.isSaving && com.mine.mio.core.designsystem.component.LocalNavForeground.current) {}
    LaunchedEffect(state.isSaved) { if (state.isSaved) onBack() }
    SettingsThemeEditScreenContent(
        state = state,
        colorCatalog = viewModel.colorCatalog,
        onBack = { if (!state.isSaving) onBack() },
        onNameChange = viewModel::onNameChange,
        onPageSelect = viewModel::onPageSelect,
        onColorOpen = viewModel::onColorOpen,
        onColorDismiss = viewModel::onColorDismiss,
        onColorApply = viewModel::onColorApply,
        onSave = viewModel::onSave,
    )
}

@Composable
internal fun SettingsThemeEditScreenContent(
    state: SettingsThemeEditUiState,
    colorCatalog: ColorCatalogFacade? = null,
    onBack: () -> Unit = {},
    onNameChange: (String) -> Unit = {},
    onPageSelect: (ThemePalettePage) -> Unit = {},
    onColorOpen: (ThemePalettePage, ThemeColorSlot) -> Unit = { _, _ -> },
    onColorDismiss: () -> Unit = {},
    onColorApply: (Int) -> Unit = {},
    onSave: () -> Unit = {},
) {
    val title = stringResource(R.string.settings_theme_edit)
    val draft = state.draft
    if (draft == null) {
        SettingsPage(title = title, onBack = onBack, contentScrollable = false) {
            state.error?.let { EmptyStateHint(stringResource(it.message), Modifier.fillMaxSize()) }
        }
        return
    }
    val resolvedCatalog = rememberSettingsColorCatalog(colorCatalog)
    SettingsTabsPage(
        title = title,
        onBack = onBack,
        tabs = listOf(stringResource(R.string.settings_theme_light), stringResource(R.string.settings_theme_dark)),
        selectedTab = state.page.ordinal,
        onTabSelect = { onPageSelect(ThemePalettePage.entries[it]) },
        topBarActions = {
            MioTextButton(onClick = onSave, enabled = state.canSave) {
                Text(stringResource(R.string.settings_theme_save))
            }
        },
    ) { page ->
        val palettePage = ThemePalettePage.entries[page]
        ThemePalettePageContent(state, draft, palettePage, resolvedCatalog, onNameChange) { onColorOpen(palettePage, it) }
    }
    state.colorTarget?.let { target ->
        ThemeSlotColorSheet(target, target.page.colors(draft)[target.slot.argbIndex], onColorDismiss, onColorApply)
    }
}

@Composable
private fun ColumnScope.ThemePalettePageContent(
    state: SettingsThemeEditUiState,
    draft: CustomTheme,
    page: ThemePalettePage,
    colorCatalog: ColorCatalogFacade?,
    onNameChange: (String) -> Unit,
    onColorOpen: (ThemeColorSlot) -> Unit,
) {
    val colors = page.colors(draft)
    val previewFallback = MaterialTheme.styleColors.colorScheme
    val scheme = remember(colors, colorCatalog, previewFallback) {
        colorCatalog?.decodeSchemeArgb(colors) ?: previewFallback
    }
    val policy = LocalMioStyleKit.current.colorPolicy
    LazyColumn(
        modifier = Modifier.weight(1f).fillMaxWidth(),
        contentPadding = PaddingValues(
            start = Dimens.pageSideInset, end = Dimens.pageSideInset,
            top = LocalSettingsTabsTopInset.current + Dimens.spacingS, bottom = Dimens.segmentTabClearance,
        ),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
    ) {
        if (policy != ColorPolicy.Full) {
            item(key = "color_policy_banner", contentType = "color-policy-banner") {
                ColorPolicyNoticeBanner(policy = policy)
            }
        }
        item(key = "name", contentType = "name-field") {
            EditorTextField(
                label = stringResource(R.string.settings_theme_name),
                value = draft.name,
                onValueChange = onNameChange,
                enabled = !state.isSaving,
                maxLines = 1,
            )
        }
        state.error?.let {
            item(key = "error", contentType = "error-text") { Text(stringResource(it.message), color = MaterialTheme.textColors.danger) }
        }
        item(key = "preview", contentType = "preview") { ThemeEditorPreview(scheme) }
        items(themePaletteGroups, key = { it.title }, contentType = { "palette-group" }) { group ->
            ThemePaletteGrid(group, colors = colors, onColorOpen = onColorOpen)
        }
    }
}

private val ThemeEditError.message: Int
    get() = when (this) {
        ThemeEditError.ReadFailed -> R.string.settings_theme_read_failed
        ThemeEditError.Missing -> R.string.settings_theme_missing
        ThemeEditError.InvalidPalette -> R.string.settings_theme_invalid_palette
        ThemeEditError.SaveFailed -> R.string.settings_theme_save_failed
    }

@Preview(showBackground = true)
@Composable
private fun SettingsThemeEditScreenPreview() {
    val sampleLight = List(ColorSchemeArgbSize) { 0xFF3A6EA5L }
    val sampleDark = List(ColorSchemeArgbSize) { 0xFF1F3B5CL }
    MioTheme {
        SettingsThemeEditScreenContent(
            state = SettingsThemeEditUiState(
                draft = CustomTheme(name = "雾港蓝", lightSchemeArgb = sampleLight, darkSchemeArgb = sampleDark),
            ),
        )
    }
}
