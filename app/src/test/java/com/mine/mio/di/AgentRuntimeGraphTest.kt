package com.mine.mio.di

import com.mine.mio.core.agent.orchestrate.InterventionStepStore
import com.mine.mio.core.domain.automation.AutomationEventPort
import com.mine.mio.core.domain.memory.MemoryExtractionPort
import com.mine.mio.core.domain.prompt.pipeline.ChatPromptAssembler
import com.mine.mio.core.domain.repository.*
import com.mine.mio.core.domain.session.AgentCommands
import com.mine.mio.core.domain.session.AgentQueries
import com.mine.mio.core.domain.session.AgentRunView
import com.mine.mio.core.domain.session.ContextBudget
import com.mine.mio.core.domain.tool.ToolRevealRegistry
import com.mine.mio.core.kernel.KernelStore
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.RunSource
import com.mine.mio.core.session.SessionRecorder
import java.io.File
import java.lang.reflect.Proxy
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.koin.dsl.koinApplication
import org.koin.dsl.module

class AgentRuntimeGraphTest {
    @Test
    fun `production Koin graph alone accepts and reports a headless request`() = runBlocking {
        val testPorts = module {
            single<KernelStore> { KernelStore.Noop }
            single<SessionRecorder> { SessionRecorder.Noop }
            single<ContextBudget> { port() }
            single<ChatPromptAssembler> { ChatPromptAssembler(get(), port(), port(), get(), get()) }
            single<SessionRepository> {
                port { method, args ->
                    check(method == "getById" && args.first() == "test")
                    ChatSession("test", "Headless test", "missing-assistant")
                }
            }
            single<AssistantRepository> { port { method, _ -> check(method == "getById"); null } }
            single<MessageRepository> { port() }
            single<ModelRepository> { port() }
            single<FlowRepository> { port() }
            single<FlowExecutionRepository> { port() }
            single<AutomationRepository> { port() }
            single<PresetRepository> { port() }
            single<SettingsRepository> { port() }
            single<ProviderRepository> { port() }
            single<ChatStreamRepository> { port() }
            single<ToolDescriptionRepository> { port() }
            single<McpServerRepository> { port() }
            single<ToolRevealRegistry> { ToolRevealRegistry() }
            single<MemoryExtractionPort> { port() }
            single { InterventionStepStore(File(System.getProperty("java.io.tmpdir"), "mio-agent-graph-test")) }
            single<AutomationEventPort> { port() }
        }
        val app = koinApplication { modules(agentRuntimeModule, testPorts) }
        try {
            val commands = app.koin.get<AgentCommands>()
            val runId = commands.submitExternal("test", listOf(ChatMessagePart.Text("test")))
            val result = withTimeout(5_000) { app.koin.get<AgentQueries>().awaitRun(runId) }
            assertEquals(AgentRunView.State.FAILED, result?.state)
            assertEquals(RunSource.EXTERNAL, result?.source)
            assertEquals("TURN_FAILED", result?.failureCode)
        } finally {
            app.close()
        }
    }

    private inline fun <reified T> port(
        crossinline handle: (String, Array<out Any?>) -> Any? = { method, _ -> error("Unexpected port call $method") },
    ): T = Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args ->
        handle(method.name, args ?: emptyArray())
    } as T
}
