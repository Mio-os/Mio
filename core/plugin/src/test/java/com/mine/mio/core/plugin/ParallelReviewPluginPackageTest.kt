package com.mine.mio.core.plugin

import com.mine.mio.core.domain.lifecycle.TurnActivity
import com.mine.mio.core.domain.lifecycle.TurnAfterResult
import com.mine.mio.core.domain.lifecycle.TurnLifecycleContext
import com.mine.mio.core.domain.lifecycle.TurnPipelineRegistry
import com.mine.mio.core.domain.tool.PluginAgentSendInput
import com.mine.mio.core.domain.tool.PluginAgentSendResult
import com.mine.mio.core.domain.tool.PluginAgentStatus
import com.mine.mio.core.domain.tool.PluginAgentTaskInput
import com.mine.mio.core.domain.tool.PluginAgentTaskResult
import com.mine.mio.core.domain.tool.PluginAppendMessageInput
import com.mine.mio.core.domain.tool.PluginAssistantConfigSummary
import com.mine.mio.core.domain.tool.PluginAssistantSummary
import com.mine.mio.core.domain.tool.PluginCreateAssistantInput
import com.mine.mio.core.domain.tool.PluginCreateSessionInput
import com.mine.mio.core.domain.tool.PluginHostApi
import com.mine.mio.core.domain.tool.PluginLlmCompleteInput
import com.mine.mio.core.domain.tool.PluginLlmCompleteResult
import com.mine.mio.core.domain.tool.PluginMessageSummary
import com.mine.mio.core.domain.tool.PluginModelSummary
import com.mine.mio.core.domain.tool.PluginSessionSummary
import com.mine.mio.core.domain.tool.PluginUpdateAssistantInput
import com.mine.mio.core.domain.tool.PluginUpdateSessionInput
import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.SessionConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

// 验证官方多路并行编排样例包 examples/plugins/parallel_review.zip：
// 1. 导入校验通过，两个钩子均为 opt_in，未勾选时不触发；
// 2. 启用 enabledHooks 后：turn.before 并行调用两路分析 + 上报实时活动；
// 3. 启用 use_run_task 后第二路切走 mio.agent.runTask；
// 4. turn.after 审校发现问题时追加 [审校提示]，回复 OK 时保持原文不动。
class ParallelReviewPluginPackageTest {

    private fun locateZip(): File {
        val candidates = listOf(
            File("examples/plugins/parallel_review.zip"),
            File("../../examples/plugins/parallel_review.zip"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("找不到打包产物 parallel_review.zip，当前工作目录：${File(".").absolutePath}")
    }

    @Test
    fun `parallel_review zip 导入、opt_in按需挂载、并行提取与质量审校全绿`(@TempDir tempDir: File) = runBlocking {
        val engine = NodeTestJsEngine()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val llmPrompts = CopyOnWriteArrayList<String>()
        val taskPrompts = CopyOnWriteArrayList<String>()
        var reviewResponse = "缺少回滚步骤说明"

        val hostApi = fakeHostApi(
            onLlm = { input ->
                llmPrompts += input.systemPrompt.orEmpty()
                delay(25)
                when {
                    input.systemPrompt.orEmpty().contains("需求拆解") -> "1. 支持跨端钩子"
                    input.systemPrompt.orEmpty().contains("风险核查") -> "注意动态切换目录"
                    else -> reviewResponse
                }
            },
            onTask = { input ->
                taskPrompts += input.prompt
                delay(25)
                "子任务风险核查：防止脏钩子残留"
            },
        )

        val manager = PluginManager(File(tempDir, "plugins"), jsEngine = engine, hostApiProvider = { hostApi })
        val registry = TurnPipelineRegistry()
        val bridge = PluginAgentHookBridge(manager, registry, scope, engine = engine)
        try {
            val staged = manager.stageFromZip(locateZip().readBytes(), File(tempDir, "staging"))
            assertEquals("parallel_review", staged.manifest.id)
            assertEquals(2, staged.manifest.hooks.size)
            assertTrue(staged.manifest.hooks.all { it.attachment == "opt_in" })
            manager.installFrom(staged.stagingDir, existingToolNames = emptySet(), removeSource = true, confirmHighRisk = true)
            bridge.syncNow()

            val activities = CopyOnWriteArrayList<String>()
            val turnCtx = TurnLifecycleContext(
                runId = "r1",
                sessionId = "s1",
                replyId = "rep1",
                identity = TurnIdentity("s1", "rep1"),
                assistant = Assistant("a1", "Mio", ""),
                config = SessionConfig(),
                input = listOf(ChatMessagePart.Text("帮我上线工作区命令钩子")),
                reportActivity = { act: TurnActivity? -> act?.label?.let(activities::add) },
            )

            // 1. 未启用 enabledHooks：opt_in 不触发
            val skipped = registry.turnPipeline("s1", "a1", "r1", enabledHooks = emptyList()).runBeforeTurn(turnCtx)
            assertTrue(skipped.promptAdditions.isEmpty())
            assertTrue(llmPrompts.isEmpty())

            // 2. 启用双钩子：默认两路走 mio.llm.complete 并行提取
            val hooks = listOf("parallel_review:on_before_turn", "parallel_review:on_after_turn")
            val before = registry.turnPipeline("s1", "a1", "r1", enabledHooks = hooks).runBeforeTurn(turnCtx)
            assertEquals(1, before.promptAdditions.size)
            val addition = before.promptAdditions.single()
            assertTrue(addition.contains("支持跨端钩子"))
            assertTrue(addition.contains("注意动态切换目录"))
            assertTrue(activities.any { it.contains("并行分析需求与风险") })

            // 3. 开启 use_run_task：第二路改走 mio.agent.runTask
            manager.setConfigValue("parallel_review", "use_run_task", "true")
            val beforeWithTask = registry.turnPipeline("s1", "a1", "r2", enabledHooks = hooks)
                .runBeforeTurn(turnCtx.copy(runId = "r2"))
            assertTrue(beforeWithTask.promptAdditions.single().contains("子任务风险核查：防止脏钩子残留"))
            assertEquals(1, taskPrompts.size)

            // 4. turn.after 审校发现问题 → 追加审校提示
            val longCandidate = listOf(ChatMessagePart.Text("这里是一段超过二十个字的详细实现说明，用于触发后置审校逻辑。"))
            val appended = registry.turnPipeline("s1", "a1", "r1", enabledHooks = hooks)
                .runAfterTurn(turnCtx, longCandidate)
            val appendedText = appended.filterIsInstance<ChatMessagePart.Text>().joinToString("") { it.content }
            assertTrue(appendedText.contains("[审校提示]"))
            assertTrue(appendedText.contains("缺少回滚步骤说明"))

            // 5. turn.after 审校返回 OK → 保持原文
            reviewResponse = "OK"
            val kept = registry.turnPipeline("s1", "a1", "r1", enabledHooks = hooks)
                .runAfterTurn(turnCtx, longCandidate)
            assertEquals(longCandidate, kept)
        } finally {
            bridge.close()
            scope.cancel()
            engine.close()
        }
    }

    private fun fakeHostApi(
        onLlm: suspend (PluginLlmCompleteInput) -> String,
        onTask: suspend (PluginAgentTaskInput) -> String,
    ): PluginHostApi = object : PluginHostApi {
        override fun log(pluginId: String, level: String, message: String) = Unit

        override suspend fun llmComplete(pluginId: String, input: PluginLlmCompleteInput): PluginLlmCompleteResult =
            PluginLlmCompleteResult(text = onLlm(input), modelId = input.modelId ?: "m1", totalTokens = 12)

        override suspend fun runAgentTask(
            pluginId: String,
            input: PluginAgentTaskInput,
            allowToolInvoke: Boolean,
        ): PluginAgentTaskResult =
            PluginAgentTaskResult(text = onTask(input), steps = 2, modelId = input.modelId ?: "m1", totalTokens = 25)

        override suspend fun listSessions(assistantId: String?, limit: Int): List<PluginSessionSummary> = emptyList()
        override suspend fun getSession(sessionId: String): PluginSessionSummary? = null
        override suspend fun createSession(input: PluginCreateSessionInput): PluginSessionSummary = error("unused")
        override suspend fun updateSession(sessionId: String, input: PluginUpdateSessionInput): PluginSessionSummary = error("unused")
        override suspend fun deleteSession(sessionId: String): Boolean = false
        override suspend fun listAssistants(): List<PluginAssistantSummary> = emptyList()
        override suspend fun getAssistant(assistantId: String): PluginAssistantSummary? = null
        override suspend fun getDefaultAssistant(): PluginAssistantSummary? = null
        override suspend fun getAssistantConfig(assistantId: String): PluginAssistantConfigSummary? = null
        override suspend fun createAssistant(input: PluginCreateAssistantInput): PluginAssistantSummary = error("unused")
        override suspend fun updateAssistant(assistantId: String, input: PluginUpdateAssistantInput): PluginAssistantSummary = error("unused")
        override suspend fun deleteAssistant(assistantId: String): Boolean = false
        override suspend fun listModels(): List<PluginModelSummary> = emptyList()
        override suspend fun getDefaultModel(): PluginModelSummary? = null
        override suspend fun listMessages(sessionId: String, limit: Int, role: String?): List<PluginMessageSummary> = emptyList()
        override suspend fun getMessage(sessionId: String, messageId: String): PluginMessageSummary? = null
        override suspend fun appendMessage(sessionId: String, input: PluginAppendMessageInput): PluginMessageSummary = error("unused")
        override suspend fun deleteMessage(sessionId: String, messageId: String): Boolean = false
        override suspend fun sendAgentMessage(pluginId: String, sessionId: String, input: PluginAgentSendInput): PluginAgentSendResult = error("unused")
        override suspend fun stopAgent(sessionId: String): Boolean = false
        override suspend fun agentStatus(sessionId: String): PluginAgentStatus = PluginAgentStatus(false)
    }
}
