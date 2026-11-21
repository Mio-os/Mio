package com.mine.minechat.feature.settings

import com.mine.minechat.core.designsystem.theme.ThemeColorSlot
import com.mine.minechat.core.model.CustomTheme

internal enum class ThemePalettePage {
    Light, Dark;

    fun colors(theme: CustomTheme): List<Long> =
        if (this == Light) theme.lightSchemeArgb else theme.darkSchemeArgb
}

internal data class ThemeSlotTarget(val page: ThemePalettePage, val slot: ThemeColorSlot)

internal enum class ThemeEditError { ReadFailed, Missing, InvalidPalette, SaveFailed }

internal data class SettingsThemeEditUiState(
    val draft: CustomTheme? = null,
    val page: ThemePalettePage = ThemePalettePage.Light,
    val colorTarget: ThemeSlotTarget? = null,
    val isSaving: Boolean = false,
    val isSaved: Boolean = false,
    val error: ThemeEditError? = null,
) {
    val canSave: Boolean
        get() = draft?.name?.isNotBlank() == true && !isSaving && !isSaved && error != ThemeEditError.Missing
}
