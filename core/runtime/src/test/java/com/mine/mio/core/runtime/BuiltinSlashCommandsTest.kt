package com.mine.mio.core.runtime

import com.mine.mio.core.domain.command.SlashCommandContext
import com.mine.mio.core.domain.command.SlashCommandRegistry
import com.mine.mio.core.domain.command.SlashCommandResult
import com.mine.mio.core.domain.command.SkillSlashCommandProvider
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.ListSkillResult
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.SkillRepository
import com.mine.mio.core.domain.session.BudgetOutcome
import com.mine.mio.core.domain.session.ContextBudget
import com.mine.mio.core.domain.task.Trigger
import com.mine.mio.core.domain.tool.SessionPermissions
import com.mine.mio.core.domain.tool.ToolApprovalRequest
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.ReceiptPlacement
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.SessionPermission
import com.mine.mio.core.model.SessionPermissionState
import com.mine.mio.core.model.SessionTimeline
import com.mine.mio.core.model.SkillFileEntry
import com.mine.mio.core.model.SkillSummary
import com.mine.mio.core.model.TimelineWindow
import com.mine.mio.core.model.TimelineWindowRequest
import com.mine.mio.core.model.TokenUsage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BuiltinSlashCommandsTest {

    @Test
    fun `builtin commands help status mode compact skills work end-to-end`() = runTest {
        val assistant = Assistant(id = "a1", name = "默认助手", avatar = "")
        val model = ModelInfo(id = "m1", wireId = "gpt-5", name = "GPT-5", providerId = "p1")
        val permFlow = MutableStateFlow(SessionPermissionState(SessionPermission.GUARDED))
        val permissions = object : SessionPermissions {
            override fun observe(sessionId: String): Flow<SessionPermissionState> = permFlow
            override suspend fun requestChange(sessionId: String, mode: SessionPermission) {
                permFlow.value = if (mode == SessionPermission.FULL) {
                    permFlow.value.copy(challengeId = "ch-1")
                } else {
                    SessionPermissionState(mode)
                }
            }
            override suspend fun confirmChange(sessionId: String, challengeId: String) {}
            override suspend fun cancelChange(sessionId: String, challengeId: String) {}
            override fun attachApprovalHost(sessionId: String) = AutoCloseable {}
            override fun pending(sessionId: String): Flow<List<ToolApprovalRequest>> = flowOf(emptyList())
            override fun resolve(sessionId: String, requestId: String, allow: Boolean, rememberPattern: String?) {}
        }

        val models = FakeModelRepo(model)
        val assistants = FakeAssistantRepo(assistant)
        val messages = FakeMessageRepo(
            listOf(
                ChatMessage(id = "u1", role = ChatRole.User, parts = listOf(ChatMessagePart.Text("hi")), createdAt = 1L),
                ChatMessage(id = "r1", role = ChatRole.Assistant, parts = listOf(ChatMessagePart.Text("hello")), createdAt = 2L),
            ),
        )
        var capturedTrigger: Trigger? = null
        var capturedHint: String? = null
        val budget = object : ContextBudget {
            override suspend fun fold(
                assistant: Assistant,
                sessionId: String,
                chain: List<ChatMessage>,
                trigger: Trigger,
                pendingInput: String,
                onStatus: ((String?) -> Unit)?,
            ): BudgetOutcome {
                capturedTrigger = trigger
                capturedHint = pendingInput
                return BudgetOutcome.Compressed(chain, foldedCount = 2)
            }
        }
        val skills = FakeSkillRepo(listOf(SkillSummary("code-review", "代码审查", 1, true, 0L)))

        val registry = SlashCommandRegistry()
        BuiltinSlashCommands.registerAll(
            registry = registry,
            models = models,
            messages = messages,
            assistants = assistants,
            permissions = permissions,
            contextBudget = budget,
            skills = skills,
            enabledPluginCount = { 2 },
        )
        registry.registerProvider(SkillSlashCommandProvider(skills))

        val baseCtx = SlashCommandContext(sessionId = "s1", assistantId = "a1", modelId = "m1")

        // /help
        val help = registry.resolve("help")!!.execute(baseCtx) as SlashCommandResult.Reply
        assertTrue("/help" in help.text && "/status" in help.text && "/mode" in help.text && "/compact" in help.text && "/skills" in help.text)
        assertTrue("/code-review" in help.text)

        // /status
        val status = registry.resolve("status")!!.execute(baseCtx) as SlashCommandResult.Reply
        assertTrue("GPT-5" in status.text && "GUARDED" in status.text && "2 条" in status.text && "已启用插件：2" in status.text)

        // /mode plan -> PLAN; /mode full -> 确认挑战（不绕过确认）
        val modePlan = registry.resolve("mode")!!.execute(baseCtx.copy(args = "plan")) as SlashCommandResult.Reply
        assertTrue("PLAN" in modePlan.text)
        assertEquals(SessionPermission.PLAN, permFlow.value.mode)

        val modeFull = registry.resolve("mode")!!.execute(baseCtx.copy(args = "full")) as SlashCommandResult.Reply
        assertTrue("确认" in modeFull.text)
        assertEquals(SessionPermission.PLAN, permFlow.value.mode)

        // /compact
        val compact = registry.resolve("compact")!!.execute(baseCtx.copy(args = "保留关键路径")) as SlashCommandResult.Reply
        assertEquals(Trigger.Manual, capturedTrigger)
        assertEquals("保留关键路径", capturedHint)
        assertTrue("2 条" in compact.text)

        // /skills
        val skillsOut = registry.resolve("skills")!!.execute(baseCtx) as SlashCommandResult.Reply
        assertTrue("/code-review" in skillsOut.text && "代码审查" in skillsOut.text)
    }

    private class FakeModelRepo(private val model: ModelInfo) : ModelRepository {
        override val models = flowOf(listOf(model))
        override fun modelsSnapshot() = listOf(model)
        override suspend fun getById(id: String) = if (id == model.id) model else null
        override suspend fun getByProvider(providerId: String) = listOf(model)
        override suspend fun upsert(model: ModelInfo) {}
        override suspend fun delete(id: String) {}
    }

    private class FakeAssistantRepo(private val assistant: Assistant) : AssistantRepository {
        override val assistants = flowOf(listOf(assistant))
        override fun assistantsSnapshot() = listOf(assistant)
        override suspend fun assistantsNow() = listOf(assistant)
        override suspend fun getById(id: String) = if (id == assistant.id) assistant else null
        override suspend fun upsert(assistant: Assistant) {}
        override suspend fun delete(id: String) {}
        override suspend fun copy(id: String): Assistant? = null
    }

    private class FakeMessageRepo(private val list: List<ChatMessage>) : MessageRepository {
        override suspend fun getTimeline(sessionId: String) = SessionTimeline(list, emptyMap())
        override suspend fun getWindow(sessionId: String, request: TimelineWindowRequest): TimelineWindow = error("unused")
        override suspend fun hasAnyMessage(sessionId: String) = list.isNotEmpty()
        override suspend fun appendUser(
            sessionId: String,
            id: String,
            parts: List<ChatMessagePart>,
            source: String,
        ): ChatMessage = error("unused")
        override suspend fun setReceiptPlacement(receiptIds: List<String>, placement: ReceiptPlacement?) {}
        override suspend fun seedGreeting(
            sessionId: String,
            groupId: String,
            texts: List<String>,
            selectedIndex: Int,
            createdAt: Long,
        ): ChatMessage = error("unused")
        override suspend fun appendAssistant(
            sessionId: String,
            id: String,
            parts: List<ChatMessagePart>,
            modelId: String?,
            usage: TokenUsage?,
            lastUsage: TokenUsage?,
            stats: GenerationStats?,
            createdAt: Long,
            finishedAt: Long?,
        ): ChatMessage = error("unused")
        override suspend fun regenerate(
            existingId: String,
            id: String,
            parts: List<ChatMessagePart>,
            modelId: String?,
            usage: TokenUsage?,
            lastUsage: TokenUsage?,
            stats: GenerationStats?,
            createdAt: Long,
            finishedAt: Long?,
        ): ChatMessage = error("unused")
        override suspend fun insertSummary(
            sessionId: String,
            id: String,
            content: String,
            foldedFromId: String,
            foldedToId: String,
            modelId: String?,
        ): ChatMessage = error("unused")
        override suspend fun unfoldSummary(summaryId: String) {}
        override suspend fun versionsOf(messageId: String) = emptyList<ChatMessage>()
        override suspend fun selectVersion(messageId: String) {}
        override suspend fun delete(messageId: String) {}
        override suspend fun editMessage(messageId: String, parts: List<ChatMessagePart>): ChatMessage = error("unused")
        override suspend fun resetAfter(messageId: String) {}
    }

    private class FakeSkillRepo(private val summaries: List<SkillSummary>) : SkillRepository {
        override suspend fun list() = ListSkillResult(summaries)
        override suspend fun create(name: String) = false
        override fun skillMdTemplate(skillName: String) = ""
        override suspend fun delete(name: String) = false
        override suspend fun tree(name: String, relPath: String): List<SkillFileEntry>? = null
        override suspend fun readText(name: String, relPath: String) = "# Skill $name"
        override suspend fun writeText(name: String, relPath: String, content: String) = false
        override suspend fun createFolder(name: String, relPath: String) = false
        override suspend fun deleteEntry(name: String, relPath: String) = false
        override val errorMessage: String? = null
    }
}
