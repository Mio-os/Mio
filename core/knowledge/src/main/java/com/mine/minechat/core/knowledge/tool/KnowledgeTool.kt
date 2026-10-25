package com.mine.minechat.core.knowledge.tool

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.KnowledgeBaseRepository
import com.mine.minechat.core.domain.repository.KnowledgeIndexRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.session.resolveSessionRuntime
import com.mine.minechat.core.domain.tool.KNOWLEDGE_TOOL_ID
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.model.KnowledgeSearchResult
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * 知识库检索工具 `search_knowledge`（RAG 形态 A 的唯一暴露面，方案 §8 契约）：
 * 运行时库解析零管线改动——经 [resolveSessionRuntime] 读**本次生成所属会话**的快照 → knowledgeBaseId
 * （无会话才回退当前助手）；R1 红线：结果只走 Tool.invoke 文本通道回炉，不碰 prompt 管线。
 * 未绑定/库已删/未配嵌入模型/检索失败一律返回**可读错误文本**而非异常，模型可转述引导用户。
 */
class KnowledgeTool(
    private val selection: ChatSelection,
    private val assistantRepo: AssistantRepository,
    private val sessionRepo: SessionRepository,
    private val knowledgeBaseRepo: KnowledgeBaseRepository,
    private val indexRepo: KnowledgeIndexRepository,
) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        description = "检索知识库：查询当前助手绑定知识库中的文档资料（设定集/背景资料/参考文档）。" +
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
    )

    override suspend fun invoke(arguments: JsonObject): ToolResultContent = withContext(Dispatchers.IO) {
        val query = arguments["query"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (query.isBlank()) return@withContext ToolResultContent("❌ 缺少查询参数 query。", isError = true)

        val runtime = resolveSessionRuntime(selection, sessionRepo, assistantRepo)
            ?: return@withContext ToolResultContent("❌ 当前未选中助手，无法检索知识库。", isError = true)
        val knowledgeBaseId = runtime.config.knowledgeBaseId
        if (knowledgeBaseId.isBlank()) {
            return@withContext ToolResultContent("❌ 当前会话未绑定知识库，请在会话工具设置中选择。", isError = true)
        }
        val kb = knowledgeBaseRepo.getById(knowledgeBaseId)
            ?: return@withContext ToolResultContent("❌ 绑定的知识库已删除，请在会话工具设置中重新绑定。", isError = true)
        if (kb.embeddingModelId.isBlank()) {
            return@withContext ToolResultContent("❌ 知识库「${kb.name}」未配置嵌入模型，请在知识库详情页配置。", isError = true)
        }

        val result = runCatching { indexRepo.search(kb.id, query) }
            .getOrElse { return@withContext ToolResultContent("❌ 知识库检索失败：${it.message ?: "未知错误"}", isError = true) }
        if (result.hits.isEmpty()) return@withContext emptyResultContent(result, kb.threshold)
        ToolResultContent(
            result.hits.mapIndexed { i, hit -> "${i + 1}. [${hit.docName}] ${hit.text}" }.joinToString("\n\n")
        )
    }

    /** 空结果诊断（方案 §8：可读文本而非异常，模型可转述引导用户），三分支不再混为一句「未检索到」。 */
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
        /** 拍板点 1：工具名固定 search_knowledge。 */
        const val TOOL_NAME = "search_knowledge"
    }
}

/** knowledge 组工具清单（app DI 装配：moegirlTools() + knowledgeTools(…) 汇合成 ToolCatalog localTools）。 */
fun knowledgeTools(
    selection: ChatSelection,
    assistantRepo: AssistantRepository,
    sessionRepo: SessionRepository,
    knowledgeBaseRepo: KnowledgeBaseRepository,
    indexRepo: KnowledgeIndexRepository,
): List<Tool> = listOf(KnowledgeTool(selection, assistantRepo, sessionRepo, knowledgeBaseRepo, indexRepo))
