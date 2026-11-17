package com.mine.minechat.feature.settings

import com.mine.minechat.core.model.CustomTheme

internal data class SettingsThemeCreateUiState(
    val theme: CustomTheme,
    val selectedSeed: Int = 0,
    val isSaving: Boolean = false,
    val isSaved: Boolean = false,
    val saveFailed: Boolean = false,
) {
    val canCreate: Boolean get() = theme.name.isNotBlank() && !isSaving && !isSaved
}
