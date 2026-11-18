package com.mine.minechat.di

import com.mine.minechat.core.domain.automation.AutomationEventPort
import com.mine.minechat.core.domain.prompt.pipeline.ChatPromptAssembler
import com.mine.minechat.core.domain.repository.*
import com.mine.minechat.core.domain.session.AgentCommands
import com.mine.minechat.core.domain.session.AgentQueries
import com.mine.minechat.core.domain.session.AgentRunView
import com.mine.minechat.core.domain.session.ContextBudget
import com.mine.minechat.core.kernel.KernelStore
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.RunSource
import com.mine.minechat.core.session.SessionRecorder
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
