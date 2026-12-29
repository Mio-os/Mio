package com.mine.mio.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.designsystem.theme.ColorCatalogFacade
import com.mine.mio.core.designsystem.theme.ColorSchemeArgbSize
import com.mine.mio.core.designsystem.theme.ThemeColorSlot
import com.mine.mio.core.designsystem.theme.style.StyleSystemBootstrap
import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class SettingsThemeEditViewModel(
    private val repository: SettingsRepository,
    themeId: String,
    val colorCatalog: ColorCatalogFacade = StyleSystemBootstrap.colorCatalog,
) : ViewModel() {
    private val _uiState = MutableStateFlow(SettingsThemeEditUiState())
    internal val uiState = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            try {
                val theme = repository.themeSettings.first().customThemes.firstOrNull { it.id == themeId }
                _uiState.update {
                    when {
                        theme == null -> it.copy(error = ThemeEditError.Missing)
                        theme.lightSchemeArgb.size != ColorSchemeArgbSize ||
                            theme.darkSchemeArgb.size != ColorSchemeArgbSize ->
                            it.copy(error = ThemeEditError.InvalidPalette)
                        else -> it.copy(draft = theme)
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                MineLog.e("ThemeEdit", "Could not load theme", error)
                _uiState.update { it.copy(error = ThemeEditError.ReadFailed) }
            }
        }
    }

    internal fun onNameChange(name: String) {
        _uiState.update { if (it.isSaving) it else it.copy(draft = it.draft?.copy(name = name)) }
    }

    internal fun onPageSelect(page: ThemePalettePage) {
        _uiState.update { it.copy(page = page) }
    }

    internal fun onColorOpen(page: ThemePalettePage, slot: ThemeColorSlot) {
        _uiState.update { if (it.isSaving) it else it.copy(colorTarget = ThemeSlotTarget(page, slot)) }
    }

    internal fun onColorDismiss() {
        _uiState.update { it.copy(colorTarget = null) }
    }

    internal fun onColorApply(rgb: Int) {
        _uiState.update { state ->
            val draft = state.draft ?: return@update state
            val target = state.colorTarget ?: return@update state
            val index = target.slot.argbIndex
            val colors = target.page.colors(draft).toMutableList()
            colors[index] = (colors[index] and 0xFF000000L) or (rgb.toLong() and 0xFFFFFFL)
            val updated = if (target.page == ThemePalettePage.Light) {
                draft.copy(lightSchemeArgb = colors)
            } else {
                draft.copy(darkSchemeArgb = colors)
            }
            state.copy(draft = updated, colorTarget = null)
        }
    }

    internal fun onSave() {
        val state = _uiState.value
        val draft = state.draft ?: return
        if (!state.canSave) return
        _uiState.value = state.copy(isSaving = true, error = null)
        viewModelScope.launch {
            try {
                val saved = repository.updateCustomTheme(draft)
                _uiState.update {
                    it.copy(isSaving = false, isSaved = saved, error = if (saved) null else ThemeEditError.Missing)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                MineLog.e("ThemeEdit", "Could not save theme", error)
                _uiState.update { it.copy(isSaving = false, error = ThemeEditError.SaveFailed) }
            }
        }
    }
}
