package com.mine.mio.core.runtime

import com.mine.mio.core.domain.repository.KnowledgeBaseRepository
import com.mine.mio.core.domain.repository.KnowledgeDocumentSource
import com.mine.mio.core.domain.repository.KnowledgeIndexRepository
import com.mine.mio.core.domain.repository.MemoryRepository
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.domain.repository.RegexRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.WorldBookRepository
import com.mine.mio.core.domain.tool.PluginMemoryWriteInput
import com.mine.mio.core.domain.tool.PluginPresetDto
import com.mine.mio.core.domain.tool.PluginPresetEntryDto
import com.mine.mio.core.domain.tool.PluginRegexDto
import com.mine.mio.core.domain.tool.PluginWorldBookDto
import com.mine.mio.core.domain.tool.PluginWorldBookEntryDto
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.domain.tool.ToolCatalog
import com.mine.mio.core.domain.tool.ToolDispatcher
import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.KnowledgeBase
import com.mine.mio.core.model.KnowledgeDocument
import com.mine.mio.core.model.KnowledgeSearchHit
import com.mine.mio.core.model.KnowledgeSearchResult
import com.mine.mio.core.model.MemoryCategory
import com.mine.mio.core.model.MemoryFile
import com.mine.mio.core.model.MemoryScope
import com.mine.mio.core.model.MemoryWriteResult
import com.mine.mio.core.model.RegexScript
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import com.mine.mio.core.model.WorldBook
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// Phase 3 PluginHostExtendedApiImpl 单测：
// 1) listTools 隐藏 PLUGIN 源、callTool 禁止插件递归调用插件工具且放行 LOCAL 工具；
// 2) memory / knowledge / presets / worldbooks / regex 读写闭环。
class PluginHostExtendedApiTest {

    @Test
    fun `callTool 放行本地工具并拦截插件工具递归调用`() = runBlocking {
        val localTool = dummyTool("web_search", ToolSource.LOCAL)
        val pluginTool = dummyTool("other_plugin_fn", ToolSource.PLUGIN)
        val api = buildApi(tools = listOf(localTool, pluginTool))

        val listed = api.listTools()
        assertEquals(listOf("web_search"), listed.map { it.name })

        val ok = api.callTool("web_search", JsonObject(emptyMap()), null)
        assertFalse(ok.isError)
        assertEquals("ran:web_search", ok.text)

        val blocked = api.callTool("other_plugin_fn", JsonObject(emptyMap()), null)
        assertTrue(blocked.isError)
        assertTrue(blocked.text.contains("禁止插件直接调用插件工具"))
    }

    @Test
    fun `memory knowledge presets worldbooks regex 全链路读写正确`() = runBlocking {
        val api = buildApi()

        val writeRes = api.writeMemory(
            PluginMemoryWriteInput(scopeType = "global", category = "profile", name = "user_note", content = "偏好 Kotlin"),
        )
        assertTrue(writeRes.ok)
        assertEquals("偏好 Kotlin", api.readMemory("global", "", "profile", "user_note")?.content)

        assertEquals(1, api.listKnowledgeBases().size)
        val search = api.searchKnowledge("kb-1", "架构", topK = 1)
        assertEquals(1, search.hits.size)
        assertEquals("doc1.md", search.hits[0].docName)

        val preset = api.upsertPreset(
            PluginPresetDto(name = "测试预设", entries = listOf(PluginPresetEntryDto(name = "主提示", content = "hello"))),
        )
        assertEquals("测试预设", api.getPreset(preset.id)?.name)
        assertTrue(api.deletePreset(preset.id))

        val wb = api.upsertWorldBook(
            PluginWorldBookDto(name = "设定书", entries = listOf(PluginWorldBookEntryDto(title = "城市", keys = listOf("东京"), content = "描述"))),
        )
        assertEquals(1, api.getWorldBook(wb.id)?.entries?.size)

        val rx = api.upsertRegex(PluginRegexDto(name = "清洗", findRegex = "foo", replaceString = "bar"))
        assertEquals("bar", api.getRegex(rx.id)?.replaceString)
    }

    private fun dummyTool(name: String, source: ToolSource) = object : Tool {
        override val definition = ToolDefinition(name = name, description = name, inputSchema = JsonObject(emptyMap()), source = source)
        override suspend fun invoke(arguments: JsonObject, call: ToolCallContext) = ToolResultContent("ran:$name")
    }

    private fun buildApi(tools: List<Tool> = emptyList()): PluginHostExtendedApiImpl {
        val catalog = object : ToolCatalog {
            override fun all() = tools
            override fun findByName(name: String) = tools.firstOrNull { it.definition.name == name }
            override suspend fun refreshMCP(serverIds: List<String>) = Unit
        }
        val dispatcher = object : ToolDispatcher {
            override suspend fun dispatch(name: String, arguments: JsonObject, identity: TurnIdentity, callId: String?) =
                ToolResultContent("ran:$name")
        }
        return PluginHostExtendedApiImpl(
            sessions = NoopSessions(),
            memory = InMemoryRepo(),
            knowledgeBases = InMemoryKbRepo(),
            knowledgeIndex = InMemoryKbIndex(),
            presets = InMemoryPresets(),
            worldBooks = InMemoryWorldBooks(),
            regexes = InMemoryRegex(),
            toolCatalog = lazy { catalog },
            toolDispatcher = lazy { dispatcher },
        )
    }

    private class InMemoryRepo : MemoryRepository {
        private val files = linkedMapOf<Triple<MemoryScope, MemoryCategory, String>, MemoryFile>()
        override fun filesFlow(scope: MemoryScope) = flowOf(files.filterKeys { it.first == scope }.values.toList())
        override suspend fun getFiles(scope: MemoryScope) = files.filterKeys { it.first == scope }.values.toList()
        override suspend fun getFile(scope: MemoryScope, category: MemoryCategory, name: String) = files[Triple(scope, category, name)]
        override suspend fun writeFile(scope: MemoryScope, category: MemoryCategory, name: String, content: String, ifVersion: String?): MemoryWriteResult {
            val f = MemoryFile(category = category, name = name, content = content, updatedAt = 1L)
            files[Triple(scope, category, name)] = f
            return MemoryWriteResult.Success(f)
        }
        override suspend fun replaceInFile(scope: MemoryScope, category: MemoryCategory, name: String, oldStr: String, newStr: String, ifVersion: String?) = MemoryWriteResult.Rejected("unused")
        override suspend fun appendToFile(scope: MemoryScope, category: MemoryCategory, name: String, line: String, ifVersion: String?) = MemoryWriteResult.Rejected("unused")
        override suspend fun deleteFile(scope: MemoryScope, category: MemoryCategory, name: String, ifVersion: String?): MemoryWriteResult {
            files.remove(Triple(scope, category, name))
            return MemoryWriteResult.Success(null)
        }
        override suspend fun updateFileFields(scope: MemoryScope, category: MemoryCategory, name: String, newName: String, description: String, aliases: List<String>, body: String) = MemoryWriteResult.Rejected("unused")
        override suspend fun deleteScopeFiles(scope: MemoryScope) = Unit
        override suspend fun setPinned(scope: MemoryScope, category: MemoryCategory, name: String, pinned: Boolean) = Unit
        override suspend fun reorder(scope: MemoryScope, category: MemoryCategory, orderedNames: List<String>) = Unit
        override suspend fun deleteSessionMemory(sessionId: String) = Unit
    }

    private class InMemoryKbRepo : KnowledgeBaseRepository {
        private val kb = KnowledgeBase("kb-1", "技术文档")
        override val knowledgeBases = flowOf(listOf(kb))
        override suspend fun getById(id: String) = kb.takeIf { it.id == id }
        override suspend fun upsert(knowledgeBase: KnowledgeBase) = Unit
        override suspend fun delete(id: String) = Unit
    }

    private class InMemoryKbIndex : KnowledgeIndexRepository {
        override fun documents(kbId: String): Flow<List<KnowledgeDocument>> = flowOf(emptyList())
        override suspend fun readDocumentSource(docId: String): KnowledgeDocumentSource? = null
        override suspend fun renameDocument(docId: String, name: String) = Unit
        override suspend fun importFile(kbId: String, fileName: String, mime: String, bytes: ByteArray) = Unit
        override suspend fun retryDocument(docId: String) = Unit
        override suspend fun deleteDocument(docId: String) = Unit
        override suspend fun search(kbId: String, query: String) = KnowledgeSearchResult(
            hits = listOf(KnowledgeSearchHit("c1", "doc1.md", "命中1", 0.9f), KnowledgeSearchHit("c2", "doc2.md", "命中2", 0.8f)),
            embeddedCount = 2, candidateCount = 2, bestScore = 0.9f,
        )
        override suspend fun rebuild(kbId: String) = Unit
        override suspend fun staleCount(kbId: String) = 0
    }

    private class InMemoryPresets : PresetRepository {
        private val map = linkedMapOf<String, TavernPreset>()
        override val presets = flowOf(emptyList<TavernPreset>())
        override suspend fun getById(id: String) = map[id]
        override suspend fun upsert(preset: TavernPreset) { map[preset.id] = preset }
        override suspend fun delete(id: String) { map.remove(id) }
    }

    private class InMemoryWorldBooks : WorldBookRepository {
        private val map = linkedMapOf<String, WorldBook>()
        override val globalWorldBooks = flowOf(emptyList<WorldBook>())
        override suspend fun ensurePrivateBook(assistantId: String) = "wb-p"
        override suspend fun getById(id: String) = map[id]
        override suspend fun getByIds(ids: List<String>) = ids.mapNotNull { map[it] }
        override suspend fun getPrivateForAssistant(assistantId: String) = map.values.filter { it.ownerAssistantId == assistantId }
        override suspend fun upsert(worldBook: WorldBook) { map[worldBook.id] = worldBook }
        override suspend fun delete(id: String) { map.remove(id) }
    }

    private class InMemoryRegex : RegexRepository {
        private val map = linkedMapOf<String, RegexScript>()
        override val globalScripts = flowOf(emptyList<RegexScript>())
        override fun observeByOwner(assistantId: String) = flowOf(emptyList<RegexScript>())
        override fun observeByPreset(presetId: String) = flowOf(emptyList<RegexScript>())
        override fun observeByGroup(groupId: String) = flowOf(emptyList<RegexScript>())
        override suspend fun getByPreset(presetId: String) = map.values.filter { it.presetId == presetId }
        override suspend fun getById(id: String) = map[id]
        override suspend fun getByIds(ids: List<String>) = ids.mapNotNull { map[it] }
        override suspend fun getPrivateForAssistant(assistantId: String) = map.values.filter { it.ownerAssistantId == assistantId }
        override suspend fun upsert(script: RegexScript) { map[script.id] = script }
        override suspend fun delete(id: String) { map.remove(id) }
    }

    private class NoopSessions : SessionRepository {
        override fun observeByAssistant(assistantId: String) = flowOf(emptyList<ChatSession>())
        override fun observeMainSessions() = flowOf(emptyList<ChatSession>())
        override fun observeChildren(parentSessionId: String) = flowOf(emptyList<ChatSession>())
        override suspend fun sessionIdsOfAssistant(assistantId: String) = emptyList<String>()
        override suspend fun mainSessionIds() = emptyList<String>()
        override suspend fun getById(id: String): ChatSession? = null
        override fun observeById(id: String) = flowOf<ChatSession?>(null)
        override suspend fun latestWithMessages(assistantId: String): ChatSession? = null
        override suspend fun upsert(session: ChatSession) = Unit
        override suspend fun updateConfig(sessionId: String, transform: (SessionConfig?) -> SessionConfig) = Unit
        override suspend fun delete(id: String) = Unit
        override suspend fun delete(ids: List<String>) = Unit
        override suspend fun setPinned(id: String, pinned: Boolean) = Unit
        override suspend fun setPinned(ids: List<String>, pinned: Boolean) = Unit
        override suspend fun rename(id: String, title: String) = Unit
        override suspend fun touch(id: String) = Unit
        override suspend fun sweepOrphanChildren() = Unit
        override suspend fun sweepDerivedSessions(cutoff: Long) = 0
        override suspend fun sweepEmptySessions(keep: Collection<String>, graceMs: Long) = Unit
    }
}
