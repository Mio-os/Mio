package com.mine.mio.notify

import com.mine.mio.core.domain.session.AgentLiveView
import com.mine.mio.core.domain.session.AgentOutputKind
import com.mine.mio.core.domain.tool.PendingQuestion
import com.mine.mio.core.domain.tool.ToolApprovalRequest
import com.mine.mio.core.model.ChatMessagePart
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

// 流体云阶段枚举：驱动胶囊短文案、ProgressStyle 进度与 BigTextStyle 切换。
enum class LiveStage {
    PREPARING,
    RETRYING,
    THINKING,
    TOOL,
    WRITING,
    AWAITING_APPROVAL,
    AWAITING_QUESTION,
}

data class LiveSessionMeta(
    val title: String = "",
    val assistantName: String = "Mio",
    val avatarPath: String = "",
)

data class LiveSessionSnapshot(
    val sessionId: String,
    val startedAtMs: Long,
    val liveView: AgentLiveView? = null,
    val parts: List<ChatMessagePart> = emptyList(),
    val approvals: List<ToolApprovalRequest> = emptyList(),
    val questions: List<PendingQuestion> = emptyList(),
    val meta: LiveSessionMeta = LiveSessionMeta(),
)

data class LiveNotificationModel(
    val sessionId: String,
    val stage: LiveStage,
    val chipText: String,
    val title: String,
    val subText: String?,
    val bodyText: String,
    val progress: Int,
    val avatarPath: String,
    val approval: ToolApprovalRequest? = null,
    val question: PendingQuestion? = null,
    val extraRunningCount: Int = 0,
    val alertKey: String? = null,
    val canStop: Boolean = true,
)

internal object LiveUpdateDerivation {
    private val WHITESPACE = Regex("\\s+")
    private val MD_LINK = Regex("""\[([^\]]+)]\([^)]+\)""")
    private val MD_HEADING_OR_LIST = Regex("""(?m)^\s*(?:#{1,6}\s+|[-*+]\s+|>\s+)""")
    private val MD_INLINE_DECOR = Regex("""(\*\*|__|~~|`)""")
    private val ARG_HINT_KEYS = listOf(
        "query", "q", "command", "cmd", "path", "file_path",
        "url", "pattern", "title", "name", "action", "text", "prompt", "keyword",
    )
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private const val WRITING_PREVIEW_MAX = 84
    private const val TOOL_HINT_MAX = 42
    private const val APPROVAL_CMD_MAX = 240
    private const val QUESTION_MAX = 140
    private const val DONE_PREVIEW_MAX = 160

    const val PROGRESS_MAX = 100
    const val PROGRESS_PREPARING = 10
    const val PROGRESS_RETRYING = 14
    const val PROGRESS_THINKING = 28
    const val PROGRESS_TOOL = 55
    const val PROGRESS_WRITING = 84

    // 多会话并发选择优先级：待审批 > 待回答 > 最近启动的活跃会话。
    fun derive(sessions: Collection<LiveSessionSnapshot>): LiveNotificationModel? {
        if (sessions.isEmpty()) return null
        val selected = sessions.maxWithOrNull(
            compareBy<LiveSessionSnapshot>(
                { if (it.approvals.isNotEmpty()) 2 else if (it.questions.isNotEmpty()) 1 else 0 },
                { it.startedAtMs },
            ),
        ) ?: return null
        val extraCount = (sessions.size - 1).coerceAtLeast(0)
        return buildModel(selected, extraCount)
    }

    fun extractFinalPreview(parts: List<ChatMessagePart>): String {
        val text = parts.asReversed()
            .firstNotNullOfOrNull { (it as? ChatMessagePart.Text)?.content?.takeIf(String::isNotBlank) }
            ?: return "回复已完成，点按查看"
        return compactPreview(stripMarkdown(text), DONE_PREVIEW_MAX, tail = false)
    }

    fun compactPreview(raw: String, maxChars: Int, tail: Boolean): String {
        val clean = raw.replace(WHITESPACE, " ").trim()
        if (clean.length <= maxChars) return clean
        return if (tail) {
            "…" + clean.takeLast((maxChars - 1).coerceAtLeast(1))
        } else {
            clean.take((maxChars - 1).coerceAtLeast(1)) + "…"
        }
    }

    fun stripMarkdown(raw: String): String = raw
        .replace(MD_LINK, "$1")
        .replace(MD_HEADING_OR_LIST, "")
        .replace(MD_INLINE_DECOR, "")

    fun friendlyToolName(rawName: String): String {
        val normalized = rawName.trim().lowercase()
        if (normalized.isEmpty()) return "工具"
        EXACT_TOOL_LABELS[normalized]?.let { return it }
        PREFIX_TOOL_LABELS.firstOrNull { (prefix, _) -> normalized.startsWith(prefix) }?.let { return it.second }
        val short = rawName.substringAfterLast("__").substringAfterLast('.').trim()
        return short.replace('_', ' ').ifBlank { rawName }
    }

    fun extractToolArgHint(arguments: String): String? {
        val trimmed = arguments.trim()
        if (trimmed.isEmpty() || !trimmed.startsWith("{")) return null
        val obj = runCatching { json.parseToJsonElement(trimmed) as? JsonObject }.getOrNull() ?: return null
        for (key in ARG_HINT_KEYS) {
            val value = (obj[key] as? JsonPrimitive)?.contentOrNull?.trim()
            if (!value.isNullOrBlank()) {
                return compactPreview(value, TOOL_HINT_MAX, tail = false)
            }
        }
        return null
    }

    private fun buildModel(session: LiveSessionSnapshot, extraCount: Int): LiveNotificationModel {
        val assistant = session.meta.assistantName.ifBlank { "Mio" }
        val extraSuffix = if (extraCount > 0) " · 另有 $extraCount 个后台任务" else ""
        session.approvals.firstOrNull()?.let { approval ->
            val command = compactPreview(approval.displayText, APPROVAL_CMD_MAX, tail = false)
            val toolLabel = friendlyToolName(approval.toolName)
            return LiveNotificationModel(
                sessionId = session.sessionId,
                stage = LiveStage.AWAITING_APPROVAL,
                chipText = "待审批",
                title = "$assistant · 请求审批",
                subText = "$toolLabel$extraSuffix",
                bodyText = command,
                progress = PROGRESS_TOOL,
                avatarPath = session.meta.avatarPath,
                approval = approval,
                extraRunningCount = extraCount,
                alertKey = "approval:${approval.id}",
                canStop = false,
            )
        }
        session.questions.firstOrNull()?.let { question ->
            val optionHint = question.options.take(3).joinToString(" / ") { it.label }
            val prompt = buildString {
                append(compactPreview(question.question, QUESTION_MAX, tail = false))
                if (optionHint.isNotBlank()) {
                    append('\n')
                    append(optionHint)
                }
            }
            return LiveNotificationModel(
                sessionId = session.sessionId,
                stage = LiveStage.AWAITING_QUESTION,
                chipText = "待回答",
                title = "$assistant · 等待回答",
                subText = (question.header?.takeIf(String::isNotBlank) ?: "需要你的确认") + extraSuffix,
                bodyText = prompt,
                progress = PROGRESS_TOOL,
                avatarPath = session.meta.avatarPath,
                question = question,
                extraRunningCount = extraCount,
                alertKey = "question:${question.id}",
                canStop = false,
            )
        }

        val live = session.liveView
        live?.retry?.let { retry ->
            return LiveNotificationModel(
                sessionId = session.sessionId,
                stage = LiveStage.RETRYING,
                chipText = "重试中",
                title = assistant,
                subText = "第 ${retry.attempt}/${retry.maxAttempts} 次重试$extraSuffix",
                bodyText = compactPreview(retry.reason.ifBlank { "正在重新连接模型…" }, WRITING_PREVIEW_MAX, tail = false),
                progress = PROGRESS_RETRYING,
                avatarPath = session.meta.avatarPath,
                extraRunningCount = extraCount,
            )
        }

        val runningTool = session.parts.lastOrNull { it is ChatMessagePart.Tool && it.running } as? ChatMessagePart.Tool
        if (runningTool != null || live?.phase == AgentLiveView.Phase.TOOL_EXECUTING || live?.output == AgentOutputKind.TOOL) {
            val label = runningTool?.name?.takeIf(String::isNotBlank)?.let(::friendlyToolName) ?: "工具"
            val hint = runningTool?.arguments?.let(::extractToolArgHint)
            val body = if (hint != null) "$label · $hint" else "正在$label"
            return LiveNotificationModel(
                sessionId = session.sessionId,
                stage = LiveStage.TOOL,
                chipText = "调工具",
                title = assistant,
                subText = "调用工具$extraSuffix",
                bodyText = body,
                progress = PROGRESS_TOOL,
                avatarPath = session.meta.avatarPath,
                extraRunningCount = extraCount,
            )
        }

        val lastPart = session.parts.lastOrNull { it !is ChatMessagePart.NativeState }
        val activeThinking = (lastPart as? ChatMessagePart.Thinking)?.takeIf { it.finishedAt == null }
        if (activeThinking != null || (live?.output == AgentOutputKind.THINKING && lastPart is ChatMessagePart.Thinking)) {
            return LiveNotificationModel(
                sessionId = session.sessionId,
                stage = LiveStage.THINKING,
                chipText = "思考中",
                title = assistant,
                subText = "思考中$extraSuffix",
                bodyText = "正在思考",
                progress = PROGRESS_THINKING,
                avatarPath = session.meta.avatarPath,
                extraRunningCount = extraCount,
            )
        }

        val latestText = session.parts.asReversed()
            .firstNotNullOfOrNull { (it as? ChatMessagePart.Text)?.content?.takeIf(String::isNotBlank) }
        if (latestText != null || live?.output == AgentOutputKind.REPLY) {
            val body = latestText?.let { compactPreview(stripMarkdown(it), WRITING_PREVIEW_MAX, tail = true) }
                ?: "正在输出回复"
            return LiveNotificationModel(
                sessionId = session.sessionId,
                stage = LiveStage.WRITING,
                chipText = "输出中",
                title = assistant,
                subText = "输出中$extraSuffix",
                bodyText = body,
                progress = PROGRESS_WRITING,
                avatarPath = session.meta.avatarPath,
                extraRunningCount = extraCount,
            )
        }

        if (live?.output == AgentOutputKind.THINKING || session.parts.any { it is ChatMessagePart.Thinking }) {
            return LiveNotificationModel(
                sessionId = session.sessionId,
                stage = LiveStage.THINKING,
                chipText = "思考中",
                title = assistant,
                subText = "思考中$extraSuffix",
                bodyText = "正在思考",
                progress = PROGRESS_THINKING,
                avatarPath = session.meta.avatarPath,
                extraRunningCount = extraCount,
            )
        }

        val activityLabel = live?.activity?.label?.takeIf(String::isNotBlank)
        return LiveNotificationModel(
            sessionId = session.sessionId,
            stage = LiveStage.PREPARING,
            chipText = "准备中",
            title = assistant,
            subText = (activityLabel ?: "处理中") + extraSuffix,
            bodyText = activityLabel ?: "正在连接模型",
            progress = PROGRESS_PREPARING,
            avatarPath = session.meta.avatarPath,
            extraRunningCount = extraCount,
        )
    }

    private val EXACT_TOOL_LABELS = mapOf(
        "shell" to "执行命令",
        "read_file" to "读取文件",
        "write_file" to "写入文件",
        "edit_file" to "修改文件",
        "apply_patch" to "应用补丁",
        "delete_file" to "删除文件",
        "move_file" to "移动文件",
        "glob" to "检索文件",
        "grep" to "搜索代码",
        "list_files" to "浏览目录",
        "web_search" to "联网搜索",
        "google_search" to "联网搜索",
        "web_fetch" to "读取网页",
        "knowledge_search" to "检索知识库",
        "tool_search" to "检索工具",
        "session_search" to "检索会话",
        "session_read_output" to "读取输出",
        "present_file" to "交付文件",
        "ask_user" to "向你提问",
        "skill_read" to "加载技能",
        "skill_list" to "查看技能",
        "code_exec" to "代码编排",
    )

    private val PREFIX_TOOL_LABELS = listOf(
        "media_" to "媒体创作",
        "job_" to "后台作业",
        "memory_" to "记忆管理",
        "browser_" to "浏览网页",
        "device_" to "操控设备",
        "agent_" to "子代理",
        "skill_" to "技能管理",
        "session_" to "会话检索",
        "goal_" to "长期目标",
        "todo_" to "任务清单",
        "schedule_" to "日程计划",
        "context_" to "上下文管理",
        "config_" to "应用配置",
        "google_" to "搜索服务",
    )
}
