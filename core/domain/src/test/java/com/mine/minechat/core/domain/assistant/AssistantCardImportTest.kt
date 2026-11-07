package com.mine.minechat.core.domain.assistant

import com.mine.minechat.core.domain.prompt.card.CharacterCardFields
import com.mine.minechat.core.domain.prompt.card.ImportedBook
import com.mine.minechat.core.domain.prompt.card.ParsedCharacterCard
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.RegexRepository
import com.mine.minechat.core.domain.repository.WorldBookRepository
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.RegexScope
import com.mine.minechat.core.model.RegexScript
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.WorldBook
import com.mine.minechat.core.model.WorldBookEntry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

// AssistantCardImport 导卡级联契约测试：16 字段落助手 + 内嵌书/正则非空才私有化 + id 本机重生成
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

    private class FakeWorldBookRepo : WorldBookRepository {
        val rows = mutableMapOf<String, WorldBook>()
        override val globalWorldBooks: Flow<List<WorldBook>> = MutableStateFlow(emptyList())
        override suspend fun ensurePrivateBook(assistantId: String): String = ""
        override suspend fun getById(id: String): WorldBook? = rows[id]
        override suspend fun getByIds(ids: List<String>): List<WorldBook> = ids.mapNotNull { rows[it] }
        override suspend fun getPrivateForAssistant(assistantId: String): List<WorldBook> =
            rows.values.filter { it.ownerAssistantId == assistantId }
        override suspend fun upsert(worldBook: WorldBook) { rows[worldBook.id] = worldBook }
        override suspend fun delete(id: String) { rows.remove(id) }
    }

    private class FakeRegexRepo : RegexRepository {
        val rows = mutableMapOf<String, RegexScript>()
        override val globalScripts: Flow<List<RegexScript>> = MutableStateFlow(emptyList())
        override fun observeByOwner(assistantId: String): Flow<List<RegexScript>> = MutableStateFlow(emptyList())
        override fun observeByPreset(presetId: String): Flow<List<RegexScript>> = MutableStateFlow(emptyList())
        override fun observeByGroup(groupId: String): Flow<List<RegexScript>> = MutableStateFlow(emptyList())
        override suspend fun getByPreset(presetId: String): List<RegexScript> = emptyList()
        override suspend fun getById(id: String): RegexScript? = rows[id]
        override suspend fun getByIds(ids: List<String>): List<RegexScript> = ids.mapNotNull { rows[it] }
        override suspend fun getPrivateForAssistant(assistantId: String): List<RegexScript> =
            rows.values.filter { it.ownerAssistantId == assistantId }
        override suspend fun upsert(script: RegexScript) { rows[script.id] = script }
        override suspend fun delete(id: String) { rows.remove(id) }
    }

    @Test
    fun `import cascades assistant book and regex with local id regen`() = runBlocking {
        val assistants = FakeAssistantRepo()
        val books = FakeWorldBookRepo()
        val regexes = FakeRegexRepo()
        val entries = listOf(WorldBookEntry(entryId = "e1", keys = listOf("王国"), content = "正文"))
        val card = ParsedCharacterCard(
            fields = CharacterCardFields(name = "爱丽丝", systemPrompt = "卡系统提示", tags = listOf("奇幻")),
            book = ImportedBook(name = "私有书", entries = entries),
            regexScripts = listOf(
                RegexScript(id = "st-local-uuid-1", name = "去思维链", scope = RegexScope.SCOPED, findRegex = "x"),
                RegexScript(id = "st-local-uuid-2", name = "换行清理", scope = RegexScope.SCOPED, findRegex = "y"),
            ),
        )

        val newId = AssistantCardImport(assistants, books, regexes).import(card, modelId = "m1")

        // 助手：16 字段经 mapper（name/mainPromptOverride/tags 落位）+ 本机壳
        val a = assistants.getById(newId)!!
        assertEquals("爱丽丝", a.name)
        assertEquals("卡系统提示", a.mainPromptOverride)
        assertEquals(listOf("奇幻"), a.cardTags)
        assertEquals("m1", a.modelId)
        assertEquals("", a.avatar)
        // 书：私有化 + enabled + 条目保真
        val book = books.getPrivateForAssistant(newId).single()
        assertEquals("私有书", book.name)
        assertEquals(newId, book.ownerAssistantId)
        assertEquals(true, book.enabled)
        assertEquals(entries, book.entries)
        // 正则：id 本机重生成（不用卡内 ST 本地 uuid）+ owner 归属，其余字段保真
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
    fun `book is skipped when null or empty`() = runBlocking {
        val assistants = FakeAssistantRepo()
        val books = FakeWorldBookRepo()
        val regexes = FakeRegexRepo()
        val useCase = AssistantCardImport(assistants, books, regexes)

        useCase.import(
            ParsedCharacterCard(
                fields = CharacterCardFields(name = "无书助手"),
                book = ImportedBook(name = "空书", entries = emptyList()),
                regexScripts = emptyList(),
            ),
            modelId = "m1",
        )
        useCase.import(
            ParsedCharacterCard(fields = CharacterCardFields(name = "无书助手2"), book = null, regexScripts = emptyList()),
            modelId = "m1",
        )

        assertTrue(books.rows.isEmpty(), "空条目书与 null 书都不建")
        assertEquals(2, assistants.rows.size)
    }

    @Test
    fun `import without assets creates only assistant`() = runBlocking {
        val assistants = FakeAssistantRepo()
        val books = FakeWorldBookRepo()
        val regexes = FakeRegexRepo()
        val newId = AssistantCardImport(assistants, books, regexes).import(
            ParsedCharacterCard(fields = CharacterCardFields(name = "裸字段"), book = null, regexScripts = emptyList()),
            modelId = "",
        )
        assertEquals("裸字段", assistants.getById(newId)!!.name)
        assertNull(books.getPrivateForAssistant(newId).firstOrNull())
        assertTrue(regexes.getPrivateForAssistant(newId).isEmpty())
    }
}
