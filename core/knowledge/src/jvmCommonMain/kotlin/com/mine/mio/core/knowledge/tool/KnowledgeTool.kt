package com.mine.mio.core.knowledge.tool

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.KnowledgeBaseRepository
import com.mine.mio.core.domain.repository.KnowledgeIndexRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.session.resolveSessionRuntime
import com.mine.mio.core.domain.tool.KNOWLEDGE_TOOL_ID
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.model.KnowledgeSearchResult
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

// 知识库检索工具 search_knowledge（RAG 唯一暴露面）：按会话/助手绑定解析知识库后检索，
// 结果只走 Tool.invoke 文本通道；所有失败态返回可读错误文本而非异常。
class KnowledgeTool(
    private val selection: ChatSelection,
    private val assistantRepo: AssistantRepository,
    private val sessionRepo: SessionRepository,
    private val knowledgeBaseRepo: KnowledgeBaseRepository,
    private val indexRepo: KnowledgeIndexRepository,
) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        description = "检索本次运行绑定知识库中的文档资料。" +
            "需要引用文档中的知识时调用；query 用自然语言描述要查什么。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put(
                        "query",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "要检索的问题，用自然语言描述")
                        },
                    )
                },
            )
            put("required", buildJsonArray { add("query") })
        },
        source = ToolSource.LOCAL,
        group = KNOWLEDGE_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.READ,
    )

    override suspend fun invoke(arguments: JsonObject, call: com.mine.mio.core.domain.tool.ToolCallContext): ToolResultContent = withContext(Dispatchers.IO) {
        val query = arguments["query"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (query.isBlank()) return@withContext ToolResultContent("❌ 缺少查询参数 query。", isError = true)

        val runtime = resolveSessionRuntime(call.sessionId.takeIf { it.isNotBlank() } ?: selection.selectedSessionId.value, selection, sessionRepo, assistantRepo, call.runtimeConfig)
            ?: return@withContext ToolResultContent("❌ 当前运行配置不可用，无法确定知识库。", isError = true)
        val knowledgeBaseId = runtime.config.knowledgeBaseId
        if (knowledgeBaseId.isBlank()) {
            return@withContext ToolResultContent("❌ 当前运行未绑定知识库。", isError = true)
        }
        val kb = knowledgeBaseRepo.getById(knowledgeBaseId)
            ?: return@withContext ToolResultContent("❌ 当前运行绑定的知识库已删除。", isError = true)
        if (kb.embeddingModelId.isBlank()) {
            return@withContext ToolResultContent("❌ 知识库「${kb.name}」未配置嵌入模型，请在知识库详情页配置。", isError = true)
        }

        val result = runSuspendCatching { indexRepo.search(kb.id, query) }
            .getOrElse { return@withContext ToolResultContent("❌ 知识库检索失败：${it.message ?: "未知错误"}", isError = true) }
        if (result.hits.isEmpty()) return@withContext emptyResultContent(result, kb.threshold)
        ToolResultContent(
            result.hits.mapIndexed { i, hit -> "${i + 1}. [${hit.docName}] ${hit.text}" }.joinToString("\n\n")
        )
    }

    // 空结果诊断：区分无向量块 / 全陈旧 / 低于阈值三种情况，返回可读文本。
    private fun emptyResultContent(result: KnowledgeSearchResult, threshold: Float): ToolResultContent = when {
        result.embeddedCount == 0 -> ToolResultContent(
            "❌ 知识库中没有已向量化的块：请先在知识库详情页导入文件并等待嵌入完成（状态 READY）后再检索。",
            isError = true,
        )
        result.candidateCount == 0 -> ToolResultContent(
            "❌ 知识库 ${result.embeddedCount} 个已向量块全部陈旧（嵌入模型或维度与当前配置不一致）：请在知识库详情页重建索引后再检索。",
            isError = true,
        )
        else -> ToolResultContent(
            "知识库中未检索到超过相似度阈值的内容（最高匹配 ${fmtScore(result.bestScore)}，阈值 ${fmtScore(threshold)}，" +
                "候选 ${result.candidateCount} 块）。可引导用户在知识库配置中调低阈值，或换更具体的查询词重试。",
        )
    }

    private fun fmtScore(score: Float?): String = if (score == null) "—" else String.format("%.2f", score)

    companion object {
        const val TOOL_NAME = "search_knowledge"
    }
}

// knowledge 组工具清单（供 app DI 装配进 ToolCatalog localTools）。
fun knowledgeTools(
    selection: ChatSelection,
    assistantRepo: AssistantRepository,
    sessionRepo: SessionRepository,
    knowledgeBaseRepo: KnowledgeBaseRepository,
    indexRepo: KnowledgeIndexRepository,
): List<Tool> = listOf(KnowledgeTool(selection, assistantRepo, sessionRepo, knowledgeBaseRepo, indexRepo))
