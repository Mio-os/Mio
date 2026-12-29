package com.mine.mio.feature.settings

import com.mine.mio.core.color.AndroidColorCatalogFacade
import com.mine.mio.core.color.AndroidColorSource
import com.mine.mio.core.designsystem.theme.ColorSchemeArgbSize
import com.mine.mio.core.designsystem.theme.style.StyleSystemBootstrap
import com.mine.mio.core.designsystem.theme.style.packs.MioBuiltInStylePacks
import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.model.CustomTheme
import com.mine.mio.core.model.ThemeColorMode
import com.mine.mio.core.model.ThemeSpec
import com.mine.mio.core.model.ThemeVariant
import com.mine.mio.core.model.availableSpecs
import java.io.IOException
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
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsThemeCreateViewModelTest {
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

    @Test
    fun `creation bakes every supported mode spec and variant`() = runTest {
        val contrasts = listOf(-1.0, -0.5, 0.0, 0.5, 1.0)
        for (mode in ThemeColorMode.entries) {
            val specs = mode.availableSpecs.ifEmpty { listOf(ThemeSpec.Fusion) }
            val variants = if (mode == ThemeColorMode.One) ThemeVariant.entries else listOf(ThemeVariant.TonalSpot)
            for (spec in specs) for (variant in variants) for (contrast in contrasts) {
                val repo = RecordingRepository()
                val vm = SettingsThemeCreateViewModel(repo, mode)
                vm.onSpecChange(spec)
                vm.onVariantChange(variant)
                vm.onContrastChange(contrast)
                vm.onNameChange("Theme")
                assertTrue(vm.uiState.value.theme.lightSchemeArgb.isEmpty())
                vm.onCreate()
                vm.onCreate()
                val result = vm.uiState.first { it.isSaved || it.saveFailed }
                val description = "$mode $spec $variant contrast=$contrast"
                assertTrue(result.isSaved, description)
                val theme = repo.attempts.single()
                assertEquals(ColorSchemeArgbSize, theme.lightSchemeArgb.size, description)
                assertEquals(ColorSchemeArgbSize, theme.darkSchemeArgb.size, description)
                assertNotEquals(theme.lightSchemeArgb, theme.darkSchemeArgb, description)
                assertEquals("Theme", theme.name)
            }
        }
    }

    @Test
    fun `failed save leaves the draft and retry can use the same palettes`() = runTest {
        val repo = RecordingRepository().apply { fail = true }
        val vm = SettingsThemeCreateViewModel(repo, ThemeColorMode.Two)
        vm.onCreate()
        assertTrue(repo.attempts.isEmpty())
        vm.onNameChange("First")
        vm.onCreate()
        vm.uiState.first { it.saveFailed }
        assertFalse(vm.uiState.value.isSaved)

        vm.onNameChange("Second")
        repo.fail = false
        vm.onCreate()
        vm.uiState.first { it.isSaved }
        assertEquals(repo.attempts.first().copy(name = "Second"), repo.attempts.last())
    }

    private class RecordingRepository : SettingsRepository by SettingsLayoutRepo() {
        val attempts = mutableListOf<CustomTheme>()
        var fail = false
        override suspend fun createCustomTheme(theme: CustomTheme) {
            attempts += theme
            if (fail) throw IOException("Injected write failure")
        }
    }
}
