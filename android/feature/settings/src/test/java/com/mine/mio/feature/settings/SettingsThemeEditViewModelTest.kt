package com.mine.mio.feature.settings

import com.mine.mio.core.color.AndroidColorCatalogFacade
import com.mine.mio.core.color.AndroidColorSource
import com.mine.mio.core.designsystem.theme.ThemeColorSlot
import com.mine.mio.core.designsystem.theme.style.StyleSystemBootstrap
import com.mine.mio.core.designsystem.theme.style.packs.MioBuiltInStylePacks
import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.model.CustomTheme
import com.mine.mio.core.model.ThemeSettings
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsThemeEditViewModelTest {
    @BeforeEach fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        StyleSystemBootstrap.resetForTest()
        StyleSystemBootstrap.initialize(
            colorSource = AndroidColorSource,
            colorCatalog = AndroidColorCatalogFacade,
            devController = MioBuiltInStylePacks.devController(),
            primaryPackId = MioBuiltInStylePacks.PRIMARY_PACK_ID,
            builtInPacks = MioBuiltInStylePacks.builtIn,
        )
    }

    @AfterEach fun tearDown() {
        StyleSystemBootstrap.resetForTest()
        Dispatchers.resetMain()
    }

    private val theme = CustomTheme(
        id = "saved",
        name = "Before",
        lightSchemeArgb = List(48) { 0xC1DDAA00L + it },
        darkSchemeArgb = List(48) { 0xFF102000L + it },
    )

    @Test
    fun `editor loads raw stored values and changes only the target mode and slot`() = runTest {
        val repo = RecordingRepository(theme)
        val vm = SettingsThemeEditViewModel(repo, theme.id)
        assertEquals(theme, vm.uiState.value.draft)
        assertEquals(ThemePalettePage.Light, vm.uiState.value.page)

        vm.onColorOpen(ThemePalettePage.Light, ThemeColorSlot.OnTertiaryFixedVariant)
        vm.onColorDismiss()
        assertEquals(theme, vm.uiState.value.draft)
        vm.onColorOpen(ThemePalettePage.Light, ThemeColorSlot.Primary)
        vm.onPageSelect(ThemePalettePage.Dark)
        vm.onColorApply(0x224466)
        vm.onColorOpen(ThemePalettePage.Dark, ThemeColorSlot.OnTertiaryFixedVariant)
        vm.onColorApply(0x123456)
        vm.onNameChange("After")
        assertTrue(repo.attempts.isEmpty())
        vm.onSave()
        assertTrue(vm.uiState.value.isSaved)
        val expected = theme.copy(
            name = "After",
            lightSchemeArgb = theme.lightSchemeArgb.toMutableList().apply { set(0, 0xC1224466L) },
            darkSchemeArgb = theme.darkSchemeArgb.toMutableList().apply { set(47, 0xFF123456L) },
        )
        assertEquals(listOf(expected), repo.attempts)
    }

    @Test
    fun `blocked commit cannot be duplicated and a failure retains the draft`() = runTest {
        val repo = RecordingRepository(theme)
        val vm = SettingsThemeEditViewModel(repo, theme.id)
        val pending = CompletableDeferred<Unit>()
        repo.pending = pending
        repo.fail = true
        vm.onNameChange("After")
        vm.onSave()
        vm.onSave()
        assertFalse(vm.uiState.value.isSaved)
        assertTrue(vm.uiState.value.isSaving)
        assertEquals(1, repo.attempts.size)
        pending.complete(Unit)
        assertEquals(ThemeEditError.SaveFailed, vm.uiState.first { it.error != null }.error)
        assertEquals("After", vm.uiState.value.draft?.name)
        repo.fail = false
        vm.onSave()
        assertTrue(vm.uiState.value.isSaved)
        assertEquals(2, repo.attempts.size)
    }

    @Test
    fun `missing or incomplete themes have no editable draft`() {
        val missing = SettingsThemeEditViewModel(RecordingRepository(theme), "removed").uiState.value
        assertEquals(ThemeEditError.Missing, missing.error)
        assertNull(missing.draft)
        val incomplete = SettingsThemeEditViewModel(
            RecordingRepository(theme.copy(darkSchemeArgb = emptyList())), theme.id,
        ).uiState.value
        assertEquals(ThemeEditError.InvalidPalette, incomplete.error)
        assertNull(incomplete.draft)
    }

    @Test
    fun `deleted theme cannot be recreated by an editor`() {
        val repo = RecordingRepository(theme).apply { exists = false }
        val vm = SettingsThemeEditViewModel(repo, theme.id)
        vm.onSave()
        assertEquals(ThemeEditError.Missing, vm.uiState.value.error)
        assertFalse(vm.uiState.value.canSave)
        assertFalse(vm.uiState.value.isSaved)
    }

    private class RecordingRepository(theme: CustomTheme) :
        SettingsRepository by SettingsLayoutRepo(ThemeSettings(customThemes = listOf(theme))) {
        val attempts = mutableListOf<CustomTheme>()
        var exists = true
        var fail = false
        var pending: CompletableDeferred<Unit>? = null

        override suspend fun updateCustomTheme(theme: CustomTheme): Boolean {
            attempts += theme
            pending?.await()
            if (fail) throw IOException("Injected write failure")
            return exists
        }
    }
}
