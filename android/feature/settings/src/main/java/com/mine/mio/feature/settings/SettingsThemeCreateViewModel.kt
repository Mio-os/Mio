package com.mine.mio.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.designsystem.theme.ColorCatalogFacade
import com.mine.mio.core.designsystem.theme.style.StyleSystemBootstrap
import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.model.CustomTheme
import com.mine.mio.core.model.ThemeColorMode
import com.mine.mio.core.model.ThemeSpec
import com.mine.mio.core.model.ThemeVariant
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.newCustomThemeTemplate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsThemeCreateViewModel(
    private val repository: SettingsRepository,
    colorMode: ThemeColorMode,
    private val colorCatalog: ColorCatalogFacade = StyleSystemBootstrap.colorCatalog,
) : ViewModel() {
    private val _uiState = MutableStateFlow(SettingsThemeCreateUiState(newCustomThemeTemplate(colorMode)))
    internal val uiState = _uiState.asStateFlow()
    private var prepared: CustomTheme? = null

    internal fun onNameChange(name: String) = changeTheme { copy(name = name) }
    internal fun onSpecChange(spec: ThemeSpec) = changeTheme { copy(spec = spec) }
    internal fun onVariantChange(variant: ThemeVariant) = changeTheme { copy(variant = variant) }
    internal fun onContrastChange(contrast: Double) = changeTheme { copy(contrastLevel = contrast) }

    internal fun onSeedSelect(index: Int) {
        _uiState.update { if (it.isSaving) it else it.copy(selectedSeed = index) }
    }

    internal fun onSeedChange(argb: Long) {
        val index = _uiState.value.selectedSeed
        changeTheme { copy(seedColorsArgb = seedColorsArgb.toMutableList().apply { set(index, argb) }) }
    }

    internal fun onCreate() {
        val state = _uiState.value
        if (!state.canCreate) return
        _uiState.value = state.copy(isSaving = true, saveFailed = false)
        viewModelScope.launch {
            try {
                val input = state.theme.copy(name = "")
                val baked = prepared?.takeIf { baked ->
                    baked.copy(lightSchemeArgb = emptyList(), darkSchemeArgb = emptyList()) == input
                } ?: withContext(Dispatchers.Default) { colorCatalog.bakeCustomTheme(input) }.also { prepared = it }
                repository.createCustomTheme(baked.copy(name = state.theme.name))
                _uiState.update { it.copy(isSaving = false, isSaved = true) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                MineLog.e("ThemeCreate", "Could not create theme", error)
                _uiState.update { it.copy(isSaving = false, saveFailed = true) }
            }
        }
    }

    private fun changeTheme(transform: CustomTheme.() -> CustomTheme) {
        _uiState.update { if (it.isSaving) it else it.copy(theme = it.theme.transform()) }
    }
}
