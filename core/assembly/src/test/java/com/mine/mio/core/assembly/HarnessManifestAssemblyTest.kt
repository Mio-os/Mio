package com.mine.mio.core.assembly

import com.mine.mio.core.agent.runtime.DefaultLlmRetryHook
import com.mine.mio.core.agent.runtime.ImageOffloadRecoveryHook
import com.mine.mio.core.database.db.FlowExecutionDatabase
import com.mine.mio.core.database.db.MioDatabase
import com.mine.mio.core.database.db.UsageDatabase
import com.mine.mio.core.database.db.VideoDatabase
import com.mine.mio.core.domain.harness.HarnessContext
import com.mine.mio.core.domain.lifecycle.TurnPipelineRegistry
import com.mine.mio.core.domain.prompt.memory.StorySceneMemory
import com.mine.mio.core.domain.tool.DoomLoopGuardHook
import com.mine.mio.core.knowledge.db.KnowledgeDatabase
import com.mine.mio.core.memory.db.MemoryDatabase
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.HostPlatform
import com.mine.mio.core.tools.ToolOutputSpillHook
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.koin.core.Koin
import org.koin.dsl.koinApplication

class HarnessManifestAssemblyTest {

    private fun withDesktopKoin(dir: File, block: (Koin) -> Unit) {
        val config = DesktopNodeConfig(
            platform = HostPlatform.LINUX,
            dataDir = dir,
            nodeName = "test-harness",
            autoProvisionRuntime = false,
        )
        val backupPaths = config.ensureDirectories()
        val dataStoreScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val app = koinApplication {
            modules(mioDesktopNodeModules(config, backupPaths, dataStoreScope))
        }
        try {
            block(app.koin)
        } finally {
            runCatching { app.koin.get<MioCoreScopes>().shutdown() }
            runCatching { app.koin.get<MioDatabase>().close() }
            runCatching { app.koin.get<UsageDatabase>().close() }
            runCatching { app.koin.get<VideoDatabase>().close() }
            runCatching { app.koin.get<FlowExecutionDatabase>().close() }
            runCatching { app.koin.get<MemoryDatabase>().close() }
            runCatching { app.koin.get<KnowledgeDatabase>().close() }
            runCatching { runBlocking { dataStoreScope.coroutineContext.job.cancelAndJoin() } }
            runCatching { app.close() }
        }
    }

    @Test
    fun `默认声明式清单挂载全部内置插件，且可整体 dispose 反注册`(@TempDir dir: File) {
        withDesktopKoin(File(dir, "full").apply { mkdirs() }) { koin ->
            val ctx = koin.get<HarnessContext>()
            val registry = koin.get<TurnPipelineRegistry>()
            assertTrue(registry.hasStepHook(DoomLoopGuardHook.HOOK_ID))
            assertTrue(registry.hasStepHook(ImageOffloadRecoveryHook.HOOK_ID))
            assertTrue(registry.hasStepHook(DefaultLlmRetryHook.HOOK_ID))
            assertTrue(registry.hasStepHook(ToolOutputSpillHook.HOOK_ID))
            assertTrue(registry.sessionHooks("s1").any { it.id == BuiltinHarnessPluginIds.SESSION_CLEANUP })
            assertTrue(registry.turnHooks("s1").size >= 4)
            assertTrue(registry.promptContributors("s1").isNotEmpty())
            assertTrue(
                ctx.serviceOrNull(com.mine.mio.core.tools.ToolPolicyRegistry.SERVICE_KEY) ===
                    koin.get<com.mine.mio.core.tools.ToolPolicyRegistry>(),
            )
            val jobCenter = koin.get<com.mine.mio.core.domain.tool.MutableBackgroundJobCenter>()
            assertTrue(
                ctx.serviceOrNull(com.mine.mio.core.domain.tool.MutableBackgroundJobCenter.SERVICE_KEY) === jobCenter,
            )
            // StepCompactionPolicy 与 SubagentExecutionConfig 通过 HarnessContext.services 热覆盖并在子作用域 dispose 后回退
            val child = ctx.fork(id = "plugin:custom-compact")
            val customCompact = object : com.mine.mio.core.agent.runtime.StepCompactionPolicy {}
            val customSubagent = com.mine.mio.core.agent.orchestrate.SubagentExecutionConfig(defaultMaxSteps = 8, allowNestedAgent = true)
            child.provide(com.mine.mio.core.agent.runtime.StepCompactionPolicy.SERVICE_KEY, customCompact)
            child.provide(com.mine.mio.core.agent.orchestrate.SubagentExecutionConfig.SERVICE_KEY, customSubagent)
            assertTrue(ctx.serviceOrNull(com.mine.mio.core.agent.runtime.StepCompactionPolicy.SERVICE_KEY) === customCompact)
            assertEquals(customSubagent, ctx.serviceOrNull(com.mine.mio.core.agent.orchestrate.SubagentExecutionConfig.SERVICE_KEY))
            child.dispose()
            assertEquals(null, ctx.serviceOrNull(com.mine.mio.core.agent.runtime.StepCompactionPolicy.SERVICE_KEY))
            assertEquals(null, ctx.serviceOrNull(com.mine.mio.core.agent.orchestrate.SubagentExecutionConfig.SERVICE_KEY))

            ctx.dispose()
            assertFalse(registry.hasStepHook(DoomLoopGuardHook.HOOK_ID))
            assertTrue(registry.turnHooks("s1").isEmpty())
            assertTrue(registry.sessionHooks("s1").isEmpty())
            assertTrue(registry.promptContributors("s1").isEmpty())
        }
    }

    @Test
    fun `清单禁用指定内置插件时对应钩子与落库过滤器均不注册`(@TempDir dir: File) {
        val trimmedManifest = defaultBuiltinHarnessManifest().withDisabled(
            BuiltinHarnessPluginIds.DOOM_LOOP,
            BuiltinHarnessPluginIds.STORY_SCENE_PERSISTENCE,
            BuiltinHarnessPluginIds.MEMORY_EXTRACTION,
        )
        withDesktopKoin(File(dir, "trimmed").apply { mkdirs() }) { koin ->
            val customCtx = buildDefaultHarnessContext(koin, manifest = trimmedManifest)
            val registry = customCtx.pipelineRegistry
            assertFalse(registry.hasStepHook(DoomLoopGuardHook.HOOK_ID))
            assertTrue(registry.hasStepHook(DefaultLlmRetryHook.HOOK_ID))
            // 禁用 story_scene_persistence 后，未完成的 memory_scene 工具块不会被落库过滤器剥离
            val rawParts = listOf(
                ChatMessagePart.Text("hi"),
                ChatMessagePart.Tool(name = StorySceneMemory.TOOL, arguments = "{}", content = "ok"),
            )
            assertEquals(rawParts, registry.preparePartsForPersistence(rawParts, completed = false))
            customCtx.dispose()
        }
    }

    @Test
    fun `清单 withConfig 可覆写 DoomLoop、LlmRetry 与 ToolOutputSpill 阈值`(@TempDir dir: File) {
        val manifest = defaultBuiltinHarnessManifest()
            .withConfig(
                BuiltinHarnessPluginIds.DOOM_LOOP,
                com.mine.mio.core.domain.tool.DoomLoopGuardConfig(softRemindAt = 1, hardRemindAt = 2, blockAt = 2),
            )
            .withConfig(
                BuiltinHarnessPluginIds.LLM_RETRY,
                com.mine.mio.core.agent.runtime.LlmRetryConfig(maxRetries = 1),
            )
            .withConfig(
                BuiltinHarnessPluginIds.TOOL_OUTPUT_SPILL,
                com.mine.mio.core.tools.ToolOutputSpillConfig(capChars = 10, headChars = 4, tailChars = 4),
            )
        withDesktopKoin(File(dir, "configured").apply { mkdirs() }) { koin ->
            val customCtx = buildDefaultHarnessContext(koin, manifest = manifest)
            try {
                val bus = customCtx.pipelineRegistry.stepHookBusFor("s1")
                val dummyTool = object : com.mine.mio.core.domain.tool.Tool {
                    override val definition = com.mine.mio.core.model.ToolDefinition(
                        "demo", "", kotlinx.serialization.json.JsonObject(emptyMap()), com.mine.mio.core.model.ToolSource.LOCAL,
                    )
                    override suspend fun invoke(
                        arguments: kotlinx.serialization.json.JsonObject,
                        call: com.mine.mio.core.domain.tool.ToolCallContext,
                    ) = com.mine.mio.core.model.ToolResultContent("ok")
                }
                val call = com.mine.mio.core.domain.tool.ToolCallContext(
                    dummyTool, "demo", kotlinx.serialization.json.JsonObject(emptyMap()), "s1", runId = "r1",
                )
                runBlocking {
                    // DoomLoop blockAt=2：第 2 次即熔断
                    val first = bus.evaluateToolPreExecute(call)
                    assertEquals(null, first.deniedReason)
                    val second = bus.evaluateToolPreExecute(call)
                    assertTrue(second.deniedReason?.contains("DOOM_LOOP") == true)

                    // LlmRetry maxRetries=1：attempt=1 重试，attempt=2 停止冒泡
                    val err = com.mine.mio.core.agent.runtime.LlmRetryPolicy.LlmRequestFailed(503, null, "503")
                    val retry1 = bus.requestError(
                        com.mine.mio.core.domain.tool.RequestErrorContext(1, "m", err, attempt = 1, sawContent = false, sessionId = "s1"),
                    )
                    assertTrue(retry1 is com.mine.mio.core.domain.tool.RequestErrorDecision.Retry)
                    val retry2 = bus.requestError(
                        com.mine.mio.core.domain.tool.RequestErrorContext(1, "m", err, attempt = 2, sawContent = false, sessionId = "s1"),
                    )
                    assertTrue(retry2 is com.mine.mio.core.domain.tool.RequestErrorDecision.Propagate)

                    // ToolOutputSpill capChars=10：15 字符触发截断
                    val post = bus.toolPostExecute(call, com.mine.mio.core.model.ToolResultContent("0123456789ABCDE"))
                    assertTrue(post.text.contains("中段已截断"))
                }
            } finally {
                customCtx.dispose()
            }
        }
    }
}
