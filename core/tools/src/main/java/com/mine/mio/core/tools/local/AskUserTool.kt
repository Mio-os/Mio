package com.mine.mio.core.tools.local

import com.mine.mio.core.domain.tool.INTERACTION_TOOL_ID
import com.mine.mio.core.domain.tool.PendingQuestion
import com.mine.mio.core.domain.tool.QuestionBus
import com.mine.mio.core.domain.tool.QuestionOption
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import java.util.UUID
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

// 模型提问工具 ask_user_question（#72 M4）：挂起等用户拍板——弹选项卡（可自填），答案作为工具结果回模型。
// 用户点停止 = 取消传播 = 问题作废（总线 finally 撤卡）。
// 支持 1..4 题连发（逐卡作答，答案按题回填）；选项可带说明（label + description）。
class AskUserTool(private val bus: QuestionBus) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        description = "向用户收集必要确认、选择或缺失信息，等待回答后继续；一次支持 1..4 题。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put(
                        "questions",
                        buildJsonObject {
                            put("type", "array")
                            put("description", "问题列表（1..4 题），逐题作答")
                            put(
                                "items",
                                buildJsonObject {
                                    put("type", "object")
                                    put(
                                        "properties",
                                        buildJsonObject {
                                            put(
                                                "question",
                                                buildJsonObject {
                                                    put("type", "string")
                                                    put("description", "要问的问题（一句话，自包含）")
                                                },
                                            )
                                            put(
                                                "header",
                                                buildJsonObject {
                                                    put("type", "string")
                                                    put("description", "短标题（≤12 字，区分多题；可省略）")
                                                },
                                            )
                                            put(
                                                "options",
                                                buildJsonObject {
                                                    put("type", "array")
                                                    put("description", "选项列表（1..8 项；用户也可自填选项外的答案）")
                                                    put(
                                                        "items",
                                                        buildJsonObject {
                                                            put("anyOf", buildJsonArray {
                                                                add(buildJsonObject { put("type", "string") })
                                                                add(buildJsonObject {
                                                                    put("type", "object")
                                                                    put("properties", buildJsonObject {
                                                                        put("label", buildJsonObject { put("type", "string") })
                                                                        put("description", buildJsonObject { put("type", "string") })
                                                                    })
                                                                    put("required", buildJsonArray { add("label") })
                                                                })
                                                            })
                                                            put("description", "选项文案；也可用 label 和可选 description 提供说明")
                                                        },
                                                    )
                                                },
                                            )
                                            put(
                                                "multi_select",
                                                buildJsonObject {
                                                    put("type", "boolean")
                                                    put("description", "允许多选（缺省 false = 单选，点选即回）")
                                                },
                                            )
                                        },
                                    )
                                    put("required", buildJsonArray { add("question"); add("options") })
                                },
                            )
                        },
                    )
                },
            )
            put("required", buildJsonArray { add("questions") })
        },
        source = ToolSource.LOCAL,
        group = INTERACTION_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.READ,
        executionMode = com.mine.mio.core.model.ToolExecutionMode.EXCLUSIVE,
        timeoutMs = 0L,
        requiresInteractionHost = true,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        // 新形：questions 数组；旧扁平形（question/options/multi_select）= 单题兼容
        val questions = parseQuestions(arguments)
            ?: return ToolResultContent("❌ 缺少参数 questions（1..4 题，每题 {question, options}）。", isError = true)
        if (questions.isEmpty()) return ToolResultContent("❌ questions 至少给一个问题。", isError = true)
        if (questions.size > MAX_QUESTIONS) {
            return ToolResultContent("❌ questions 最多 $MAX_QUESTIONS 题（当前 ${questions.size} 题）。", isError = true)
        }
        // 先全量校验全部问题（题内校验失败即整单拒，绝不弹出前面问题的卡片）
        for (q in questions) {
            q.validate()?.let { return it }
        }
        // 全部合法后逐题挂卡作答
        val answers = questions.mapIndexed { index, q ->
            val answer = try { bus.ask(
                PendingQuestion(
                    id = UUID.randomUUID().toString(),
                    sessionId = call.sessionId,
                    rootSessionId = call.rootSessionId ?: call.sessionId,
                    question = q.question,
                    options = q.options,
                    multiSelect = q.multiSelect,
                    createdAt = System.currentTimeMillis(),
                    header = q.header,
                ),
            ) } catch (_: com.mine.mio.core.domain.tool.InteractionUnavailableException) {
                return ToolResultContent("INTERACTION_UNAVAILABLE: 当前没有可用的会话交互宿主", isError = true)
            }
            val label = q.header?.takeIf { it.isNotBlank() } ?: "第 ${index + 1} 题"
            label to answer
        }
        return if (answers.size == 1) {
            ToolResultContent("用户回答：${answers.single().second}")
        } else {
            ToolResultContent(answers.joinToString("\n") { "「${it.first}」用户回答：${it.second}" })
        }
    }

    // 旧扁平形兼容：无 questions 时把顶层 question/options/multi_select 收成单题
    private fun parseQuestions(arguments: JsonObject): List<ParsedQuestion>? {
        val array = arguments["questions"]?.let { runCatching { it.jsonArray }.getOrNull() }
        return if (array != null) {
            array.map { element ->
                val obj = runCatching { element.jsonObject }.getOrNull()
                    ?: return null
                ParsedQuestion(
                    question = obj["question"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty(),
                    header = obj["header"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifEmpty { null },
                    options = parseOptions(obj["options"]) ?: return null,
                    multiSelect = obj["multi_select"]?.jsonPrimitive?.booleanOrNull ?: false,
                )
            }
        } else if (arguments.containsKey("question")) {
            listOf(
                ParsedQuestion(
                    question = arguments["question"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty(),
                    header = null,
                    options = parseOptions(arguments["options"]) ?: return null,
                    multiSelect = arguments["multi_select"]?.jsonPrimitive?.booleanOrNull ?: false,
                ),
            )
        } else {
            null
        }
    }

    // 选项解析：纯字符串 或 {label, description} 对象；去空去重
    private fun parseOptions(element: kotlinx.serialization.json.JsonElement?): List<QuestionOption>? {
        val array = element?.let { runCatching { it.jsonArray }.getOrNull() } ?: return emptyList()
        val options = array.mapNotNull { item ->
            val primitive = runCatching { item.jsonPrimitive }.getOrNull()
            if (primitive != null) {
                primitive.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() }?.let { QuestionOption(it) }
            } else {
                val obj = runCatching { item.jsonObject }.getOrNull() ?: return@mapNotNull null
                val label = obj["label"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (label.isEmpty()) return@mapNotNull null
                QuestionOption(label, obj["description"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() })
            }
        }.distinctBy { it.label }
        return options
    }

    private data class ParsedQuestion(
        val question: String,
        val header: String?,
        val options: List<QuestionOption>,
        val multiSelect: Boolean,
    )

    private fun ParsedQuestion.validate(): ToolResultContent? = when {
        question.isEmpty() -> ToolResultContent("❌ 缺少参数 question。", isError = true)
        options.isEmpty() -> ToolResultContent("❌ options 至少给一个选项。", isError = true)
        options.size > MAX_OPTIONS -> ToolResultContent("❌ options 最多 $MAX_OPTIONS 项（当前 ${options.size} 项）。", isError = true)
        else -> null
    }

    companion object {
        const val TOOL_NAME = "ask_user_question"
        const val MAX_OPTIONS = 8
        const val MAX_QUESTIONS = 4
    }
}
