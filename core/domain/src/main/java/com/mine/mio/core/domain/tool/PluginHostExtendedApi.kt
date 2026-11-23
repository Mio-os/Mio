package com.mine.mio.core.domain.tool

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

// ---- 工具直调（tools.invoke）----

@Serializable
data class PluginToolSummary(
    val name: String,
    val description: String,
    val source: String,
    val group: String = "",
)

@Serializable
data class PluginToolCallResult(
    val text: String,
    val isError: Boolean = false,
    val images: List<String> = emptyList(),
)

// ---- 记忆（memory.read / memory.write）----

@Serializable
data class PluginMemoryFileSummary(
    val scopeType: String,
    val scopeId: String = "",
    val category: String,
    val name: String,
    val description: String = "",
    val aliases: List<String> = emptyList(),
    val content: String = "",
    val body: String = "",
    val version: String = "",
    val pinned: Boolean = false,
    val updatedAt: Long = 0L,
)

@Serializable
data class PluginMemoryWriteInput(
    val scopeType: String = "global",
    val scopeId: String = "",
    val category: String = "comprehensive",
    val name: String,
    val content: String,
    val ifVersion: String? = null,
)

@Serializable
data class PluginMemoryWriteOutcome(
    val ok: Boolean,
    val status: String,
    val file: PluginMemoryFileSummary? = null,
    val reason: String? = null,
)

// ---- 知识库（knowledge.read）----

@Serializable
data class PluginKnowledgeBaseSummary(
    val id: String,
    val name: String,
    val embeddingModelId: String = "",
    val rerankModelId: String = "",
    val topK: Int = 5,
    val threshold: Float = 0.5f,
)

@Serializable
data class PluginKnowledgeHitSummary(
    val chunkId: String,
    val docName: String,
    val text: String,
    val score: Float,
)

@Serializable
data class PluginKnowledgeSearchSummary(
    val hits: List<PluginKnowledgeHitSummary> = emptyList(),
    val embeddedCount: Int = 0,
    val candidateCount: Int = 0,
    val bestScore: Float? = null,
)

// ---- 提示词资产：预设 / 世界书 / 正则（presets.read / presets.write）----

@Serializable
data class PluginPresetEntryDto(
    val identifier: String = "",
    val name: String = "",
    val enabled: Boolean = true,
    val role: String = "system",
    val content: String = "",
    val marker: Boolean = false,
    val mounted: Boolean = true,
)

@Serializable
data class PluginPresetDto(
    val id: String = "",
    val name: String,
    val squashSystemMessages: Boolean = false,
    val entries: List<PluginPresetEntryDto> = emptyList(),
)

@Serializable
data class PluginWorldBookEntryDto(
    val entryId: String = "",
    val title: String = "",
    val keys: List<String> = emptyList(),
    val content: String = "",
    val enabled: Boolean = true,
    val constant: Boolean = false,
    val position: Int = 1,
    val depth: Int = 4,
    val sortOrder: Int = 100,
)

@Serializable
data class PluginWorldBookDto(
    val id: String = "",
    val name: String,
    val ownerAssistantId: String? = null,
    val enabled: Boolean = true,
    val entries: List<PluginWorldBookEntryDto> = emptyList(),
)

@Serializable
data class PluginRegexDto(
    val id: String = "",
    val name: String,
    val scope: String = "global",
    val ownerAssistantId: String? = null,
    val presetId: String? = null,
    val groupId: String? = null,
    val findRegex: String,
    val replaceString: String = "",
    val disabled: Boolean = false,
)

// 二期扩展宿主 API 端口（tools / memory / knowledge / presets / worldbooks / regex）。
interface PluginHostExtendedApi {
    suspend fun listTools(): List<PluginToolSummary>
    suspend fun callTool(name: String, arguments: JsonObject, sessionId: String? = null): PluginToolCallResult

    suspend fun listMemory(scopeType: String = "global", scopeId: String = ""): List<PluginMemoryFileSummary>
    suspend fun readMemory(scopeType: String = "global", scopeId: String = "", category: String = "comprehensive", name: String): PluginMemoryFileSummary?
    suspend fun writeMemory(input: PluginMemoryWriteInput): PluginMemoryWriteOutcome
    suspend fun deleteMemory(scopeType: String = "global", scopeId: String = "", category: String = "comprehensive", name: String, ifVersion: String? = null): PluginMemoryWriteOutcome

    suspend fun listKnowledgeBases(): List<PluginKnowledgeBaseSummary>
    suspend fun searchKnowledge(kbId: String, query: String, topK: Int? = null): PluginKnowledgeSearchSummary

    suspend fun listPresets(): List<PluginPresetDto>
    suspend fun getPreset(id: String): PluginPresetDto?
    suspend fun upsertPreset(preset: PluginPresetDto): PluginPresetDto
    suspend fun deletePreset(id: String): Boolean

    suspend fun listWorldBooks(assistantId: String? = null): List<PluginWorldBookDto>
    suspend fun getWorldBook(id: String): PluginWorldBookDto?
    suspend fun upsertWorldBook(worldBook: PluginWorldBookDto): PluginWorldBookDto
    suspend fun deleteWorldBook(id: String): Boolean

    suspend fun listRegex(assistantId: String? = null, presetId: String? = null): List<PluginRegexDto>
    suspend fun getRegex(id: String): PluginRegexDto?
    suspend fun upsertRegex(script: PluginRegexDto): PluginRegexDto
    suspend fun deleteRegex(id: String): Boolean
}
