package com.mine.mio.core.domain.prompt.preset

import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.model.BUILTIN_PRESET_ID
import com.mine.mio.core.model.MEMORY_PRESET_ID
import com.mine.mio.core.model.PresetEntry
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.model.ZCODE_PRESET_ID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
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
    fun `original legacy Code and Memory gain complete standard structures`() = runTest {
        val repo = repository(oldCode(), oldMemory())
        BuiltinPresetSeeder.seed(repo)
        for ((id, count, special) in listOf(
            Triple(ZCODE_PRESET_ID, 17, "codeMain"),
            Triple(MEMORY_PRESET_ID, 15, "memoryDiscipline"),
        )) {
            val actual = repo.rows.getValue(id)
            val expected = template(id)
            assertEquals(count, actual.entries.size)
            assertEquals(expected.entries.map { it.identifier }, actual.entries.map { it.identifier })
            assertEquals("", actual.entry("main").content)
            assertEquals(expected.entry(special).content, actual.entry(special).content)
            assertEquals(expected.entry(special).name, actual.entry(special).name)
            assertContinuousAndUnique(actual)
        }
        assertEquals(setOf(ZCODE_PRESET_ID, MEMORY_PRESET_ID), repo.writes.map { it.id }.toSet())
        repo.writes.clear()
        BuiltinPresetSeeder.seed(repo)
        assertTrue(repo.writes.isEmpty())
    }

    @Test
    fun `edited legacy main and preset header retain all user configuration`() = runTest {
        for ((base, special) in listOf(oldCode() to "codeMain", oldMemory() to "memoryDiscipline")) {
            val editedMain = base.entry("main").copy(
                name = "我的专用规则", content = "用户改写的正文", enabled = false, mounted = false,
                role = "assistant", injectionPosition = 1, injectionDepth = 3, injectionOrder = 17,
                systemPrompt = false, forbidOverrides = true,
            )
            val custom = PresetEntry(0, "user-custom", "我的附加块", false, content = "保留正文")
            val existing = base.copy(
                name = "我的预设名称", squashSystemMessages = true,
                entries = indexed(listOf(custom) + base.entries.filterNot { it.identifier == "main" } + editedMain),
            )
            val repo = repository(existing)
            BuiltinPresetSeeder.seed(repo)
            val actual = repo.rows.getValue(base.id)
            assertEquals(existing.name, actual.name)
            assertTrue(actual.squashSystemMessages)
            val moved = actual.entry(special)
            assertEquals(editedMain.copy(identifier = special, entryIndex = moved.entryIndex), moved)
            assertEquals(custom.copy(entryIndex = actual.entry(custom.identifier).entryIndex), actual.entry(custom.identifier))
            assertTrue(actual.entry(custom.identifier).entryIndex < moved.entryIndex)
            assertContinuousAndUnique(actual)
        }
    }

    @Test
    fun `unchanged combined macros split and inherit enabled and mounted switches`() = runTest {
        for (enabled in listOf(false, true)) for (mounted in listOf(false, true)) {
            val old = oldCode().change("personaAndChar") { it.copy(enabled = enabled, mounted = mounted) }
            val repo = repository(old)
            BuiltinPresetSeeder.seed(repo)
            val actual = repo.rows.getValue(ZCODE_PRESET_ID)
            assertEquals(17, actual.entries.size)
            assertFalse(actual.entries.any { it.identifier == "personaAndChar" })
            for (id in listOf("personaDescription", "charDescription")) {
                val entry = actual.entry(id)
                assertEquals(enabled, entry.enabled)
                assertEquals(mounted, entry.mounted)
                assertEquals(template(ZCODE_PRESET_ID).entry(id).content, entry.content)
            }
        }
    }

    @Test
    fun `edited combined content or metadata stays intact without duplicate macro injection`() = runTest {
        val original = oldCode().entry("personaAndChar")
        val variations = listOf(
            original.copy(content = "{{persona}}\n我的补充说明\n{{description}}"),
            original.copy(name = "我的角色块"),
            original.copy(role = "user"),
            original.copy(injectionPosition = 1, injectionDepth = 4, injectionOrder = 2),
            original.copy(systemPrompt = false),
            original.copy(forbidOverrides = true),
            original.copy(marker = true),
        )
        for (edited in variations) {
            val existing = oldCode().change("personaAndChar") { edited.copy(enabled = false, mounted = false) }
            val repo = repository(existing)
            BuiltinPresetSeeder.seed(repo)
            val actual = repo.rows.getValue(ZCODE_PRESET_ID)
            assertEquals(18, actual.entries.size)
            val retained = actual.entry("personaAndChar")
            assertEquals(existing.entry("personaAndChar").copy(entryIndex = retained.entryIndex), retained)
            assertFalse(actual.entry("personaDescription").enabled)
            assertFalse(actual.entry("charDescription").enabled)
            assertContinuousAndUnique(actual)
            repo.writes.clear()
            BuiltinPresetSeeder.seed(repo)
            assertTrue(repo.writes.isEmpty())
        }
    }

    @Test
    fun `existing relative order and custom entries survive reversed legacy ordering`() = runTest {
        val custom = PresetEntry(0, "my-rules", content = "按用户指定顺序注入", enabled = false)
        val configured = oldCode().change("worldInfoBefore") { it.copy(enabled = false, mounted = false) }
            .change("codeDiscipline") { it.copy(content = "用户自己的工具纪律") }
        val old = configured.copy(entries = indexed(listOf(custom) + configured.entries.reversed()))
        val repo = repository(old)
        BuiltinPresetSeeder.seed(repo)
        val actual = repo.rows.getValue(ZCODE_PRESET_ID)
        val expectedOrder = old.entries.flatMap {
            when (it.identifier) {
                "main" -> listOf("codeMain")
                "personaAndChar" -> listOf("personaDescription", "charDescription")
                else -> listOf(it.identifier)
            }
        }
        assertEquals(expectedOrder, actual.entries.map { it.identifier }.filter { it in expectedOrder })
        for (entry in old.entries.filterNot { it.identifier in setOf("main", "personaAndChar") }) {
            assertEquals(entry.copy(entryIndex = actual.entry(entry.identifier).entryIndex), actual.entry(entry.identifier))
        }
        assertContinuousAndUnique(actual)
    }

    @Test
    fun `legacy alignment does not restore deleted optional Code extensions`() = runTest {
        val old = oldCode().copy(entries = indexed(oldCode().entries.filterNot {
            it.identifier in setOf("codeDiscipline", "runtimeContext")
        }))
        val repo = repository(old)
        BuiltinPresetSeeder.seed(repo)
        val actual = repo.rows.getValue(ZCODE_PRESET_ID)
        assertEquals(15, actual.entries.size)
        assertFalse(actual.entries.any { it.identifier in setOf("codeDiscipline", "runtimeContext") })
        assertTrue(actual.entries.any { it.identifier == "codeMain" })
    }

    @Test
    fun `deleting standard or special entries after upgrade is not undone on startup`() = runTest {
        for ((old, special) in listOf(oldCode() to "codeMain", oldMemory() to "memoryDiscipline")) {
            val initial = repository(old)
            BuiltinPresetSeeder.seed(initial)
            val upgraded = initial.rows.getValue(old.id)
            for (deleted in listOf("scenario", "personaDescription", special)) {
                val userVersion = upgraded.copy(entries = indexed(upgraded.entries.filterNot { it.identifier == deleted }))
                val repo = repository(userVersion)
                BuiltinPresetSeeder.seed(repo)
                assertEquals(userVersion, repo.rows.getValue(old.id), deleted)
                assertTrue(repo.writes.isEmpty(), deleted)
            }
        }
    }

    @Test
    fun `new templates and non-builtin copies are not reset`() = runTest {
        val customized = templates().map { preset ->
            preset.copy(name = "自定义 ${preset.name}", squashSystemMessages = true,
                entries = indexed(preset.entries.reversed().map { it.copy(enabled = false) }))
        }
        val copiedOld = oldCode().copy(id = "user-copy")
        val repo = FakeRepository(customized + copiedOld)
        BuiltinPresetSeeder.seed(repo)
        assertEquals((customized + copiedOld).associateBy { it.id }, repo.rows)
        assertTrue(repo.writes.isEmpty())
        assertEquals(copiedOld, BuiltinPresetSeeder.alignLegacy(copiedOld, template(ZCODE_PRESET_ID)))
    }

    @Test
    fun `custom reconstructed layouts do not match the strict legacy signature`() = runTest {
        val noCombined = oldCode().copy(entries = indexed(oldCode().entries.filterNot { it.identifier == "personaAndChar" }))
        val extraCodeStandard = oldCode().copy(entries = indexed(oldCode().entries + template(ZCODE_PRESET_ID).entry("scenario")))
        val extraMemoryStandard = oldMemory().copy(entries = indexed(oldMemory().entries + template(MEMORY_PRESET_ID).entry("personaDescription")))
        for (existing in listOf(noCombined, extraCodeStandard, extraMemoryStandard)) {
            val repo = repository(existing)
            BuiltinPresetSeeder.seed(repo)
            assertEquals(existing, repo.rows.getValue(existing.id))
            assertTrue(repo.writes.isEmpty())
        }
    }

    @Test
    fun `Memory does not interpret a same-named custom combined block as Code migration data`() = runTest {
        val custom = oldCode().entry("personaAndChar").copy(enabled = false, mounted = false)
        val old = oldMemory().copy(entries = indexed(oldMemory().entries + custom))
        val repo = repository(old)
        BuiltinPresetSeeder.seed(repo)
        val actual = repo.rows.getValue(MEMORY_PRESET_ID)
        assertEquals(16, actual.entries.size)
        assertEquals(custom.copy(entryIndex = actual.entry(custom.identifier).entryIndex), actual.entry(custom.identifier))
        assertEquals(template(MEMORY_PRESET_ID).entry("personaDescription").enabled, actual.entry("personaDescription").enabled)
        assertContinuousAndUnique(actual)
    }

    private fun templates() = listOf(
        DefaultPresetFactory.createMinimal().copy(id = BUILTIN_PRESET_ID),
        DevPresets.createZcode().copy(id = ZCODE_PRESET_ID),
        MemoryPresets.createConversation().copy(id = MEMORY_PRESET_ID),
    )

    private fun template(id: String) = templates().single { it.id == id }

    private fun oldCode(): TavernPreset {
        val current = template(ZCODE_PRESET_ID)
        return current.copy(entries = indexed(listOf(
            current.entry("codeMain").copy(identifier = "main", name = "主提示词"),
            current.entry("worldInfoBefore").copy(name = "世界书（前）"),
            PresetEntry(2, "personaAndChar", "用户与角色", content = "{{persona}}\n\n{{description}}", systemPrompt = true),
            current.entry("codeDiscipline"),
            current.entry("runtimeContext"),
            current.entry("worldInfoAfter").copy(name = "世界书（后）"),
            current.entry("chatHistory").copy(name = "聊天历史"),
        )))
    }

    private fun oldMemory(): TavernPreset {
        val current = template(MEMORY_PRESET_ID)
        return current.copy(entries = indexed(listOf(
            current.entry("memoryDiscipline").copy(identifier = "main"),
            current.entry("worldInfoBefore").copy(name = "世界书（前）"),
            current.entry("worldInfoAfter").copy(name = "世界书（后）"),
            current.entry("chatHistory").copy(name = "聊天历史"),
        )))
    }

    private fun TavernPreset.entry(id: String) = entries.single { it.identifier == id }

    private fun TavernPreset.change(id: String, change: (PresetEntry) -> PresetEntry) =
        copy(entries = entries.map { if (it.identifier == id) change(it) else it })

    private fun indexed(entries: List<PresetEntry>) = entries.mapIndexed { index, entry -> entry.copy(entryIndex = index) }

    private fun repository(vararg replacements: TavernPreset): FakeRepository {
        val rows = templates().associateBy { it.id }.toMutableMap()
        replacements.forEach { rows[it.id] = it }
        return FakeRepository(rows.values.toList())
    }

    private fun assertContinuousAndUnique(preset: TavernPreset) {
        assertEquals(preset.entries.indices.toList(), preset.entries.map { it.entryIndex })
        assertEquals(preset.entries.size, preset.entries.map { it.identifier }.toSet().size)
    }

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
