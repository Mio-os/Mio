package com.mine.mio.core.domain.assistant

import com.mine.mio.core.domain.prompt.card.CharacterCardFields
import com.mine.mio.core.domain.prompt.card.ParsedCharacterCard
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.RegexRepository
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.RegexScope
import com.mine.mio.core.model.RegexScript
import com.mine.mio.core.model.SessionConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

// AssistantCardImport 导卡级联契约测试：7 字段落助手 + 内嵌正则非空才私有化 + id 本机重生成
class AssistantCardImportTest {

    private class FakeAssistantRepo : AssistantRepository {
        val rows = mutableMapOf<String, Assistant>()
        private val flow = MutableStateFlow<List<Assistant>>(emptyList())
        override val assistants: Flow<List<Assistant>> = flow
        override fun assistantsSnapshot(): List<Assistant> = rows.values.toList()
        override suspend fun assistantsNow(): List<Assistant> = rows.values.toList()
        override suspend fun getById(id: String): Assistant? = rows[id]
        override suspend fun upsert(assistant: Assistant) {
            rows[assistant.id] = assistant
            flow.value = rows.values.toList()
        }
        override suspend fun delete(id: String) {
            rows.remove(id)
            flow.value = rows.values.toList()
        }
        override suspend fun copy(id: String): Assistant? = null
        override suspend fun assistantConfig(id: String): SessionConfig = SessionConfig()
        override suspend fun updateAssistantConfig(id: String, transform: (SessionConfig) -> SessionConfig) = Unit
    }

    private class FakeRegexRepo : RegexRepository {
        val rows = mutableMapOf<String, RegexScript>()
        override val globalScripts: Flow<List<RegexScript>> = MutableStateFlow(emptyList())
        override fun observeByOwner(assistantId: String): Flow<List<RegexScript>> = MutableStateFlow(emptyList())
        override fun observeByGroup(groupId: String): Flow<List<RegexScript>> = MutableStateFlow(emptyList())
        override suspend fun getById(id: String): RegexScript? = rows[id]
        override suspend fun getByIds(ids: List<String>): List<RegexScript> = ids.mapNotNull { rows[it] }
        override suspend fun getPrivateForAssistant(assistantId: String): List<RegexScript> =
            rows.values.filter { it.ownerAssistantId == assistantId }
        override suspend fun upsert(script: RegexScript) { rows[script.id] = script }
        override suspend fun delete(id: String) { rows.remove(id) }
    }

    @Test
    fun `import cascades assistant and regex with local id regen`() = runBlocking {
        val assistants = FakeAssistantRepo()
        val regexes = FakeRegexRepo()
        val card = ParsedCharacterCard(
            fields = CharacterCardFields(name = "爱丽丝", description = "卡描述"),
            regexScripts = listOf(
                RegexScript(id = "st-local-uuid-1", name = "去思维链", scope = RegexScope.SCOPED, findRegex = "x"),
                RegexScript(id = "st-local-uuid-2", name = "换行清理", scope = RegexScope.SCOPED, findRegex = "y"),
            ),
        )

        val newId = AssistantCardImport(assistants, regexes).import(card, modelId = "m1")

        val a = assistants.getById(newId)!!
        assertEquals("爱丽丝", a.name)
        assertEquals("卡描述", a.description)
        assertEquals("m1", a.modelId)
        assertEquals("", a.avatar)
        val scripts = regexes.getPrivateForAssistant(newId)
        assertEquals(2, scripts.size)
        assertEquals(newId, scripts[0].ownerAssistantId)
        assertEquals(newId, scripts[1].ownerAssistantId)
        assertNotEquals("st-local-uuid-1", scripts[0].id)
        assertNotEquals("st-local-uuid-2", scripts[1].id)
        assertNotEquals(scripts[0].id, scripts[1].id)
        assertEquals(setOf("去思维链", "换行清理"), scripts.map { it.name }.toSet())
    }

    @Test
    fun `import without assets creates only assistant`() = runBlocking {
        val assistants = FakeAssistantRepo()
        val regexes = FakeRegexRepo()
        val newId = AssistantCardImport(assistants, regexes).import(
            ParsedCharacterCard(fields = CharacterCardFields(name = "裸字段"), regexScripts = emptyList()),
            modelId = "",
        )
        assertEquals("裸字段", assistants.getById(newId)!!.name)
        assertTrue(regexes.getPrivateForAssistant(newId).isEmpty())
    }
}
