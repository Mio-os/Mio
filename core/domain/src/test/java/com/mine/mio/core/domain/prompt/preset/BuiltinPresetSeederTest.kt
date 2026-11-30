package com.mine.mio.core.domain.prompt.preset

import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.model.BUILTIN_PRESET_ID
import com.mine.mio.core.model.MEMORY_PRESET_ID
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.model.ZCODE_PRESET_ID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BuiltinPresetSeederTest {
    @Test
    fun `missing builtins are seeded once with their stable IDs`() = runTest {
        val repo = FakeRepository()
        BuiltinPresetSeeder.seed(repo)
        assertEquals(templates().associateBy { it.id }, repo.rows)
        assertEquals(3, repo.writes.size)
        BuiltinPresetSeeder.seed(repo)
        assertEquals(3, repo.writes.size)
    }

    @Test
    fun `existing customized templates and non-builtin presets are not overwritten`() = runTest {
        val customized = templates().map { preset ->
            preset.copy(
                name = "自定义 ${preset.name}",
                squashSystemMessages = true,
                entries = preset.entries.reversed().mapIndexed { index, entry ->
                    entry.copy(entryIndex = index, enabled = false)
                },
            )
        }
        val extra = DefaultPresetFactory.createMinimal().copy(id = "user-copy")
        val repo = FakeRepository(customized + extra)
        BuiltinPresetSeeder.seed(repo)
        assertEquals((customized + extra).associateBy { it.id }, repo.rows)
        assertTrue(repo.writes.isEmpty())
    }

    private fun templates() = listOf(
        DefaultPresetFactory.createMinimal().copy(id = BUILTIN_PRESET_ID),
        DevPresets.createZcode().copy(id = ZCODE_PRESET_ID),
        MemoryPresets.createConversation().copy(id = MEMORY_PRESET_ID),
    )

    private class FakeRepository(initial: List<TavernPreset> = emptyList()) : PresetRepository {
        val rows = initial.associateBy { it.id }.toMutableMap()
        val writes = mutableListOf<TavernPreset>()
        override val presets = MutableStateFlow(initial.map { it.copy(entries = emptyList()) })
        override suspend fun getById(id: String) = rows[id]
        override suspend fun upsert(preset: TavernPreset) {
            writes += preset
            rows[preset.id] = preset
            presets.value = rows.values.map { it.copy(entries = emptyList()) }
        }
        override suspend fun delete(id: String) { error("播种不应删除预设") }
    }
}
