package com.mine.mio.core.runtime

import com.mine.mio.core.domain.repository.KnowledgeBaseRepository
import com.mine.mio.core.domain.repository.KnowledgeIndexRepository
import com.mine.mio.core.domain.repository.MemoryRepository
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.domain.repository.RegexRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.tool.PluginCreateKnowledgeBaseInput
import com.mine.mio.core.domain.tool.PluginHostExtendedApi
import com.mine.mio.core.domain.tool.PluginImportKnowledgeTextInput
import com.mine.mio.core.domain.tool.PluginKnowledgeBaseSummary
import com.mine.mio.core.domain.tool.PluginKnowledgeDocumentSummary
import com.mine.mio.core.domain.tool.PluginKnowledgeHitSummary
import com.mine.mio.core.domain.tool.PluginKnowledgeSearchSummary
import com.mine.mio.core.domain.tool.PluginMemoryFileSummary
import com.mine.mio.core.domain.tool.PluginMemoryWriteInput
import com.mine.mio.core.domain.tool.PluginMemoryWriteOutcome
import com.mine.mio.core.domain.tool.PluginPresetDto
import com.mine.mio.core.domain.tool.PluginPresetEntryDto
import com.mine.mio.core.domain.tool.PluginRegexDto
import com.mine.mio.core.domain.tool.PluginToolCallResult
import com.mine.mio.core.domain.tool.PluginToolSummary
import com.mine.mio.core.domain.tool.ToolCatalog
import com.mine.mio.core.domain.tool.ToolDispatcher
import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.domain.tool.userRunContext
import com.mine.mio.core.model.KnowledgeBase
import com.mine.mio.core.model.MemoryCategory
import com.mine.mio.core.model.MemoryFile
import com.mine.mio.core.model.MemoryScope
import com.mine.mio.core.model.MemoryWriteResult
import com.mine.mio.core.model.PresetEntry
import com.mine.mio.core.model.RegexScope
import com.mine.mio.core.model.RegexScript
import com.mine.mio.core.model.RunContext
import com.mine.mio.core.model.RunSource
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.model.ToolSource
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonObject
import java.util.UUID

// Mio 二期扩展宿主 API 实现（core:runtime）：
// 桥接 tools / memory / knowledge / presets / regex；ToolCatalog 与 ToolDispatcher 走 Lazy 破 DI 环。
class PluginHostExtendedApiImpl(
    private val sessions: SessionRepository,
    private val memory: MemoryRepository,
    private val knowledgeBases: KnowledgeBaseRepository,
    private val knowledgeIndex: KnowledgeIndexRepository,
    private val presets: PresetRepository,
    private val regexes: RegexRepository,
    private val toolCatalog: Lazy<ToolCatalog>,
    private val toolDispatcher: Lazy<ToolDispatcher>,
) : PluginHostExtendedApi {

    override suspend fun listTools(): List<PluginToolSummary> =
        toolCatalog.value.currentTools()
            .filter { it.isAvailable() && it.definition.source != ToolSource.PLUGIN }
            .distinctBy { it.definition.name }
            .map { t ->
                PluginToolSummary(
                    name = t.definition.name,
                    description = t.definition.description,
                    source = t.definition.source.name.lowercase(),
                    group = t.definition.group,
                )
            }

    override suspend fun callTool(name: String, arguments: JsonObject, sessionId: String?): PluginToolCallResult {
        val tool = toolCatalog.value.resolveTool(name)
            ?: return PluginToolCallResult(text = "未找到工具：$name", isError = true)
        if (tool.definition.source == ToolSource.PLUGIN) {
            return PluginToolCallResult(text = "为防止递归或跨插件越权，禁止插件直接调用插件工具：$name", isError = true)
        }
        val sid = sessionId?.trim().orEmpty()
        val ctx = if (sid.isNotBlank()) sessions.userRunContext(sid) else RunContext()
        val identity = TurnIdentity(sessionId = sid, runSource = RunSource.EXTERNAL, context = ctx)
        val res = toolDispatcher.value.dispatch(name = name, arguments = arguments, identity = identity)
        return PluginToolCallResult(text = res.text, isError = res.isError, images = res.images)
    }

    override suspend fun listMemory(scopeType: String, scopeId: String): List<PluginMemoryFileSummary> {
        val scope = parseMemoryScope(scopeType, scopeId)
        return memory.getFiles(scope).map { toMemorySummary(scope, it) }
    }

    override suspend fun readMemory(
        scopeType: String,
        scopeId: String,
        category: String,
        name: String,
    ): PluginMemoryFileSummary? {
        val scope = parseMemoryScope(scopeType, scopeId)
        val cat = parseMemoryCategory(category)
        return memory.getFile(scope, cat, name.trim())?.let { toMemorySummary(scope, it) }
    }

    override suspend fun writeMemory(input: PluginMemoryWriteInput): PluginMemoryWriteOutcome {
        val scope = parseMemoryScope(input.scopeType, input.scopeId)
        val cat = parseMemoryCategory(input.category)
        val fileName = input.name.trim()
        if (fileName.isBlank()) throw IllegalArgumentException("记忆文件名不能为空")
        return toWriteOutcome(scope, memory.writeFile(scope, cat, fileName, input.content, input.ifVersion))
    }

    override suspend fun deleteMemory(
        scopeType: String,
        scopeId: String,
        category: String,
        name: String,
        ifVersion: String?,
    ): PluginMemoryWriteOutcome {
        val scope = parseMemoryScope(scopeType, scopeId)
        val cat = parseMemoryCategory(category)
        return toWriteOutcome(scope, memory.deleteFile(scope, cat, name.trim(), ifVersion))
    }

    override suspend fun listKnowledgeBases(): List<PluginKnowledgeBaseSummary> =
        knowledgeBases.knowledgeBases.first().map { kb ->
            PluginKnowledgeBaseSummary(kb.id, kb.name, kb.embeddingModelId, kb.rerankModelId, kb.topK, kb.threshold)
        }

    override suspend fun searchKnowledge(kbId: String, query: String, topK: Int?): PluginKnowledgeSearchSummary {
        val res = knowledgeIndex.search(kbId.trim(), query.trim())
        val limited = if (topK != null && topK > 0) res.hits.take(topK) else res.hits
        return PluginKnowledgeSearchSummary(
            hits = limited.map { h -> PluginKnowledgeHitSummary(h.chunkId, h.docName, h.text, h.score) },
            embeddedCount = res.embeddedCount,
            candidateCount = res.candidateCount,
            bestScore = res.bestScore,
        )
    }

    override suspend fun listKnowledgeDocuments(kbId: String): List<PluginKnowledgeDocumentSummary> =
        knowledgeIndex.documents(kbId.trim()).first().map { doc ->
            PluginKnowledgeDocumentSummary(
                id = doc.id,
                kbId = doc.kbId,
                name = doc.name,
                status = doc.status.name.lowercase(),
                chunkCount = doc.chunkCount,
                createdAt = doc.createdAt,
            )
        }

    override suspend fun createKnowledgeBase(input: PluginCreateKnowledgeBaseInput): PluginKnowledgeBaseSummary {
        val name = input.name.trim()
        if (name.isBlank()) throw IllegalArgumentException("知识库名称不能为空")
        val kb = KnowledgeBase(
            id = UUID.randomUUID().toString(),
            name = name,
            embeddingModelId = input.embeddingModelId.trim(),
            rerankModelId = input.rerankModelId.trim(),
            topK = input.topK.coerceIn(1, 50),
            threshold = input.threshold.coerceIn(0f, 1f),
            createdAt = System.currentTimeMillis(),
        )
        knowledgeBases.upsert(kb)
        return PluginKnowledgeBaseSummary(kb.id, kb.name, kb.embeddingModelId, kb.rerankModelId, kb.topK, kb.threshold)
    }

    override suspend fun deleteKnowledgeBase(kbId: String): Boolean {
        val id = kbId.trim()
        if (id.isBlank() || knowledgeBases.getById(id) == null) return false
        knowledgeBases.delete(id)
        return true
    }

    override suspend fun importKnowledgeText(
        kbId: String,
        input: PluginImportKnowledgeTextInput,
    ): PluginKnowledgeDocumentSummary {
        val id = kbId.trim()
        if (knowledgeBases.getById(id) == null) throw IllegalArgumentException("知识库不存在：$id")
        val fileName = input.fileName.trim()
        if (fileName.isBlank()) throw IllegalArgumentException("文档文件名不能为空")
        if (input.text.isBlank()) throw IllegalArgumentException("文档正文不能为空")
        val beforeIds = knowledgeIndex.documents(id).first().mapTo(hashSetOf()) { it.id }
        val mime = input.mime.trim().ifBlank { "text/plain" }
        knowledgeIndex.importFile(id, fileName, mime, input.text.toByteArray(Charsets.UTF_8))
        val after = knowledgeIndex.documents(id).first()
        val created = after.lastOrNull { it.id !in beforeIds }
            ?: after.lastOrNull { it.name == fileName }
            ?: return PluginKnowledgeDocumentSummary(id = "", kbId = id, name = fileName, status = "ready")
        return PluginKnowledgeDocumentSummary(
            id = created.id,
            kbId = created.kbId,
            name = created.name,
            status = created.status.name.lowercase(),
            chunkCount = created.chunkCount,
            createdAt = created.createdAt,
        )
    }

    override suspend fun deleteKnowledgeDocument(docId: String): Boolean {
        val id = docId.trim()
        if (id.isBlank()) return false
        knowledgeIndex.deleteDocument(id)
        return true
    }

    override suspend fun listPresets(): List<PluginPresetDto> =
        presets.presets.first().map(::toPresetDto)

    override suspend fun getPreset(id: String): PluginPresetDto? =
        presets.getById(id)?.let(::toPresetDto)

    override suspend fun upsertPreset(preset: PluginPresetDto): PluginPresetDto {
        val id = preset.id.trim().ifBlank { UUID.randomUUID().toString() }
        val name = preset.name.trim().ifBlank { throw IllegalArgumentException("预设名称不能为空") }
        val model = TavernPreset(
            id = id,
            name = name,
            squashSystemMessages = preset.squashSystemMessages,
            entries = preset.entries.mapIndexed { idx, e ->
                PresetEntry(
                    entryIndex = idx,
                    identifier = e.identifier.trim().ifBlank { UUID.randomUUID().toString() },
                    name = e.name,
                    enabled = e.enabled,
                    role = e.role.ifBlank { "system" },
                    content = e.content,
                    marker = e.marker,
                    mounted = e.mounted,
                )
            },
        )
        presets.upsert(model)
        return toPresetDto(model)
    }

    override suspend fun deletePreset(id: String): Boolean {
        if (presets.getById(id) == null) return false
        presets.delete(id)
        return true
    }

    override suspend fun listRegex(assistantId: String?): List<PluginRegexDto> {
        val list = if (!assistantId.isNullOrBlank()) {
            regexes.getPrivateForAssistant(assistantId.trim())
        } else {
            regexes.globalScripts.first()
        }
        return list.map(::toRegexDto)
    }

    override suspend fun getRegex(id: String): PluginRegexDto? =
        regexes.getById(id)?.let(::toRegexDto)

    override suspend fun upsertRegex(script: PluginRegexDto): PluginRegexDto {
        val id = script.id.trim().ifBlank { UUID.randomUUID().toString() }
        val name = script.name.trim().ifBlank { throw IllegalArgumentException("正则名称不能为空") }
        if (script.findRegex.isBlank()) throw IllegalArgumentException("findRegex 不能为空")
        val scope = when (script.scope.trim().lowercase()) {
            "scoped" -> RegexScope.SCOPED
            else -> RegexScope.GLOBAL
        }
        val model = RegexScript(
            id = id,
            name = name,
            ownerAssistantId = script.ownerAssistantId?.trim()?.ifBlank { null },
            groupId = script.groupId?.trim()?.ifBlank { null },
            scope = scope,
            findRegex = script.findRegex,
            replaceString = script.replaceString,
            disabled = script.disabled,
        )
        regexes.upsert(model)
        return toRegexDto(model)
    }

    override suspend fun deleteRegex(id: String): Boolean {
        if (regexes.getById(id) == null) return false
        regexes.delete(id)
        return true
    }

    private fun parseMemoryScope(scopeType: String, scopeId: String): MemoryScope =
        when (scopeType.trim().lowercase()) {
            "session" -> MemoryScope.session(scopeId.trim().ifBlank { throw IllegalArgumentException("session 记忆缺少 scopeId") })
            "workspace" -> MemoryScope.workspace(scopeId.trim().ifBlank { throw IllegalArgumentException("workspace 记忆缺少 scopeId") })
            else -> MemoryScope.global()
        }

    private fun parseMemoryCategory(category: String): MemoryCategory =
        if (category.trim().lowercase() == "profile") MemoryCategory.PROFILE else MemoryCategory.COMPREHENSIVE

    private fun toMemorySummary(scope: MemoryScope, f: MemoryFile) = PluginMemoryFileSummary(
        scopeType = scope.type.name.lowercase(),
        scopeId = scope.id,
        category = f.category.name.lowercase(),
        name = f.name,
        description = f.description,
        aliases = f.aliases,
        content = f.content,
        body = f.body,
        version = f.version,
        pinned = f.pinned,
        updatedAt = f.updatedAt,
    )

    private fun toWriteOutcome(scope: MemoryScope, r: MemoryWriteResult) = when (r) {
        is MemoryWriteResult.Success -> PluginMemoryWriteOutcome(true, "ok", r.file?.let { toMemorySummary(scope, it) })
        is MemoryWriteResult.Conflict -> PluginMemoryWriteOutcome(false, "conflict", r.current?.let { toMemorySummary(scope, it) }, "版本冲突")
        is MemoryWriteResult.Rejected -> PluginMemoryWriteOutcome(false, "rejected", null, r.reason)
    }

    private fun toPresetDto(p: TavernPreset) = PluginPresetDto(
        id = p.id, name = p.name, squashSystemMessages = p.squashSystemMessages,
        entries = p.entries.map { PluginPresetEntryDto(it.identifier, it.name, it.enabled, it.role, it.content, it.marker, it.mounted) },
    )

    private fun toRegexDto(r: RegexScript) = PluginRegexDto(
        r.id, r.name, r.scope.name.lowercase(), r.ownerAssistantId, r.groupId, r.findRegex, r.replaceString, r.disabled,
    )
}
