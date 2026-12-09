package com.mine.mio.core.domain.prompt.pipeline

import com.mine.mio.core.domain.harness.HarnessContext
import com.mine.mio.core.domain.harness.HarnessEvents
import com.mine.mio.core.domain.lifecycle.HookScope
import com.mine.mio.core.domain.lifecycle.RuntimeReminderEnvelope
import com.mine.mio.core.domain.lifecycle.RuntimeReminderFormatter
import com.mine.mio.core.domain.lifecycle.SessionContextDiff
import com.mine.mio.core.domain.lifecycle.SessionLifecycleSource
import com.mine.mio.core.domain.prompt.preset.DefaultPresetFactory
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.domain.repository.UserProfileRepository
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.model.UserProfile
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking

class PromptHarnessExtensionTest {

    private fun settingsRepo(): UserProfileRepository = Proxy.newProxyInstance(
        UserProfileRepository::class.java.classLoader,
        arrayOf(UserProfileRepository::class.java),
    ) { _, method, _ ->
        when (method.name) {
            "getUserProfile" -> flowOf(UserProfile(name = "Tester", persona = ""))
            else -> null
        }
    } as UserProfileRepository

    private fun modelRepo(): ModelRepository = Proxy.newProxyInstance(
        ModelRepository::class.java.classLoader,
        arrayOf(ModelRepository::class.java),
    ) { _, _, _ -> null } as ModelRepository

    private fun presetRepo(preset: TavernPreset): PresetRepository = Proxy.newProxyInstance(
        PresetRepository::class.java.classLoader,
        arrayOf(PresetRepository::class.java),
    ) { _, method, _ ->
        when (method.name) {
            "getById" -> preset
            else -> null
        }
    } as PresetRepository

    @Test
    fun `HarnessContext 动态注册的 MacroProvider 可按作用域向预设注入自定义宏并随 dispose 卸载`() = runBlocking {
        val base = DefaultPresetFactory.createMinimal()
        val preset = base.copy(
            id = "p1",
            entries = base.entries.map {
                if (it.identifier == "main") it.copy(content = "Env={{custom_env}} Tag={{session_tag}}") else it
            },
        )
        val root = HarnessContext.root()
        root.registerMacroProvider("p.env") { mapOf("custom_env" to "JVM-MultiPlatform") }
        val s1Ctx = root.fork(HookScope.Session("s1"))
        s1Ctx.registerMacroProvider("p.tag") { mapOf("session_tag" to "ALPHA") }

        val assembler = ChatPromptAssembler(
            presetRepo = presetRepo(preset),
            settingsRepo = settingsRepo(),
            modelRepo = modelRepo(),
            pipelineRegistry = root.pipelineRegistry,
            harnessEventsProvider = { root.events },
            macroProvidersProvider = { root.macroProviders },
        )
        val assistant = Assistant("a1", "Mio", "")

        val out1 = assembler.assemble(
            assistant = assistant,
            sessionConfig = SessionConfig(presetId = "p1"),
            modelWireId = "gpt-5",
            history = emptyList(),
            userInput = listOf(ChatMessagePart.Text("hi")),
            sessionId = "s1",
        )
        val text1 = out1.messages.flatMap { it.texts }.joinToString("\n")
        assertTrue("Env=JVM-MultiPlatform" in text1, "实际文本: $text1")
        assertTrue("Tag=ALPHA" in text1, "实际文本: $text1")

        // s2 不命中 s1 作用域的 session_tag 宏
        val out2 = assembler.assemble(
            assistant = assistant,
            sessionConfig = SessionConfig(presetId = "p1"),
            modelWireId = "gpt-5",
            history = emptyList(),
            userInput = listOf(ChatMessagePart.Text("hi")),
            sessionId = "s2",
        )
        val text2 = out2.messages.flatMap { it.texts }.joinToString("\n")
        assertTrue("Env=JVM-MultiPlatform" in text2)
        assertFalse("Tag=ALPHA" in text2)

        // dispose 后 s1 作用域宏自动卸载
        s1Ctx.dispose()
        val out3 = assembler.assemble(
            assistant = assistant,
            sessionConfig = SessionConfig(presetId = "p1"),
            modelWireId = "gpt-5",
            history = emptyList(),
            userInput = listOf(ChatMessagePart.Text("hi")),
            sessionId = "s1",
        )
        assertFalse("Tag=ALPHA" in out3.messages.flatMap { it.texts }.joinToString("\n"))
    }

    @Test
    fun `HarnessEvents PROMPT_ASSEMBLE waterfall 支持包裹改写与按作用域短路接管整套提示词管线`() = runBlocking {
        val root = HarnessContext.root()
        val assembler = ChatPromptAssembler(
            settingsRepo = settingsRepo(),
            modelRepo = modelRepo(),
            pipelineRegistry = root.pipelineRegistry,
            harnessEventsProvider = { root.events },
            macroProvidersProvider = { root.macroProviders },
        )
        val assistant = Assistant("a1", "Mio", "")

        // 全局中间件在总装结果尾部追加一条系统提醒
        root.waterfall(HarnessEvents.PROMPT_ASSEMBLE, priority = 10) { inv, next ->
            val res = next(inv)
            res.copy(messages = res.messages + PromptMessage("system", listOf("[global-wrapper]")))
        }
        // 指定会话短路接管整套组装管线
        val customSession = root.fork(HookScope.Session("s-custom"))
        customSession.waterfall(HarnessEvents.PROMPT_ASSEMBLE, priority = 20) { inv, _ ->
            AssembledPrompt(listOf(PromptMessage("system", listOf("custom-pipeline:${inv.context.userInputText}"))))
        }

        val normal = assembler.assemble(
            assistant = assistant,
            sessionConfig = SessionConfig(),
            modelWireId = "gpt-5",
            history = emptyList(),
            userInput = listOf(ChatMessagePart.Text("hello")),
            sessionId = "s-normal",
        )
        assertEquals("[global-wrapper]", normal.messages.last().texts.single())
        assertTrue(normal.messages.any { it.role == "user" && it.texts.contains("hello") })

        val custom = assembler.assemble(
            assistant = assistant,
            sessionConfig = SessionConfig(),
            modelWireId = "gpt-5",
            history = emptyList(),
            userInput = listOf(ChatMessagePart.Text("hello")),
            sessionId = "s-custom",
        )
        assertEquals(
            listOf("custom-pipeline:hello", "[global-wrapper]"),
            custom.messages.map { it.texts.single() },
        )
    }

    @Test
    fun `RuntimeReminderEnvelope 收口提醒信封并支持自定义格式化策略`() {
        val original = RuntimeReminderEnvelope.formatter
        try {
            val defaultMsg = SessionContextDiff().project(listOf("note-a"), SessionLifecycleSource.COMPACT)
            assertEquals(
                "<system-reminder>\nSession context (compact):\nnote-a\n</system-reminder>",
                defaultMsg?.texts?.single(),
            )
            RuntimeReminderEnvelope.formatter = RuntimeReminderFormatter { body, header ->
                "[REMINDER:${header.orEmpty()}]$body"
            }
            val customMsg = SessionContextDiff().project(listOf("note-b"), SessionLifecycleSource.STARTUP)
            assertEquals("[REMINDER:Session context (startup):]note-b", customMsg?.texts?.single())
        } finally {
            RuntimeReminderEnvelope.formatter = original
        }
    }

    @Test
    fun `TavernMacroResolver 支持纯净模式关闭 Mio 原生宏，且 extraMacros 可覆写内置宏`() {
        val ctx = com.mine.mio.core.domain.prompt.macro.MacroContext(
            input = "hello",
            skillCatalog = "skills-raw",
            extraMacros = mapOf("skill" to "skills-override"),
        )
        val defaultResolver = com.mine.mio.core.domain.prompt.macro.TavernMacroResolver(ctx)
        assertEquals("hello|skills-override", defaultResolver.apply("{{input}}|{{skill}}"))

        val pureResolver = com.mine.mio.core.domain.prompt.macro.TavernMacroResolver(
            context = com.mine.mio.core.domain.prompt.macro.MacroContext(
                input = "hello",
                skillCatalog = "skills-raw",
            ),
            nativeMacroContributors = emptyList(),
        )
        assertEquals("|", pureResolver.apply("{{input}}|{{skill}}"))
    }

    @Test
    fun `MacroProviderRegistry 按预设引用的宏名懒惰求值，未引用提供者零 I-O`() = runBlocking {
        var expensiveCalled = 0
        var usedCalled = 0
        val root = HarnessContext.root()
        root.registerMacroProvider("p.expensive", macroNames = setOf("never_used")) {
            expensiveCalled++
            mapOf("never_used" to "EXPENSIVE")
        }
        root.registerMacroProvider("p.used", macroNames = setOf("used_macro")) {
            usedCalled++
            mapOf("used_macro" to "HELLO_LAZY")
        }
        val preset = TavernPreset(
            id = "p_lazy",
            name = "懒求值测试",
            entries = listOf(
                com.mine.mio.core.model.PresetEntry(
                    entryIndex = 0,
                    identifier = "main",
                    role = "system",
                    content = "Val={{used_macro}}",
                ),
            ),
        )
        val assembler = ChatPromptAssembler(
            presetRepo = presetRepo(preset),
            settingsRepo = settingsRepo(),
            modelRepo = modelRepo(),
            pipelineRegistry = root.pipelineRegistry,
            harnessEventsProvider = { root.events },
            macroProvidersProvider = { root.macroProviders },
        )
        val out = assembler.assemble(
            assistant = Assistant("a1", "Mio", ""),
            sessionConfig = SessionConfig(presetId = "p_lazy"),
            modelWireId = "gpt-5",
            history = emptyList(),
            userInput = listOf(ChatMessagePart.Text("hi")),
            sessionId = "s1",
        )
        val text = out.messages.flatMap { it.texts }.joinToString("\n")
        assertTrue("Val=HELLO_LAZY" in text, "实际文本: $text")
        assertEquals(1, usedCalled)
        assertEquals(0, expensiveCalled, "预设未引用 {{never_used}} 时，对应提供者不得被调用")
    }
}
