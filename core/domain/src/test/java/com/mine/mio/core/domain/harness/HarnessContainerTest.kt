package com.mine.mio.core.domain.harness

import com.mine.mio.core.domain.lifecycle.HookScope
import com.mine.mio.core.domain.lifecycle.TurnLifecycleHook
import com.mine.mio.core.domain.prompt.pipeline.PromptContributionContext
import com.mine.mio.core.domain.prompt.pipeline.PromptContributor
import com.mine.mio.core.domain.prompt.pipeline.PromptSection
import com.mine.mio.core.domain.prompt.pipeline.PromptSlot
import com.mine.mio.core.domain.tool.AgentHook
import com.mine.mio.core.model.ChatMessagePart
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class HarnessContainerTest {

    @Test
    fun `fork 与 dispose 级联回收全部子上下文与挂载钩子`() {
        val log = mutableListOf<String>()
        val root = HarnessContext.root()
        root.effect { log += "root-effect" }

        val sessionCtx = root.fork(HookScope.Session("s1"), id = "session:s1")
        sessionCtx.effect { log += "session-effect" }
        sessionCtx.registerStepHook("s.step", object : AgentHook {})
        sessionCtx.registerTurnHook(object : TurnLifecycleHook { override val id = "s.turn" })
        sessionCtx.registerPersistencePartsFilter("s.filter", { parts, _ -> parts })
        sessionCtx.registerPromptContributor(object : PromptContributor {
            override val id = "s.prompt"
            override suspend fun contribute(context: PromptContributionContext) =
                listOf(PromptSection("k", "v", PromptSlot.DYNAMIC_TAIL))
        })

        assertTrue(root.pipelineRegistry.hasStepHook("s.step"))
        assertTrue(root.pipelineRegistry.hasTurnHook("s.turn"))
        assertTrue(root.pipelineRegistry.hasPromptContributor("s.prompt"))
        assertTrue(root.pipelineRegistry.stepHooks(sessionId = "s2").isEmpty(), "Session 作用域隔离")
        assertEquals(1, root.pipelineRegistry.stepHooks(sessionId = "s1").size)

        root.dispose()
        root.dispose() // 幂等

        assertTrue(root.isDisposed)
        assertTrue(sessionCtx.isDisposed)
        assertEquals(listOf("session-effect", "root-effect"), log)
        assertFalse(root.pipelineRegistry.hasStepHook("s.step"))
        assertFalse(root.pipelineRegistry.hasTurnHook("s.turn"))
        assertFalse(root.pipelineRegistry.hasPromptContributor("s.prompt"))

        // 已销毁上下文注册的新 effect 立即回收
        var lateCleaned = false
        root.effect { lateCleaned = true }
        assertTrue(lateCleaned)
    }

    @Test
    fun `EventBus 支持 emit 容错广播、serial 冒泡、waterfall 洋葱短路与作用域过滤`() = runBlocking {
        val root = HarnessContext.root()
        val pingKey = HarnessEventKey<String, Unit>("test.ping")
        val transformKey = HarnessEventKey<String, String>("test.transform")
        val seen = mutableListOf<String>()

        root.on(pingKey, priority = 10) { seen += "g1:$it" }
        root.on(pingKey, priority = 20) { error("boom") }
        root.onRaw("test.ping", priority = 30) { seen += "raw:$it" }
        val s1 = root.fork(HookScope.Session("s1"))
        s1.on(pingKey, priority = 15) { seen += "s1:$it" }

        // emit 隔离单监听器异常并过滤作用域
        root.events.emit(pingKey, "hi", HarnessScopeMatch(sessionId = "s1"))
        assertEquals(listOf("g1:hi", "s1:hi", "raw:hi"), seen)

        seen.clear()
        root.events.emit(pingKey, "hi", HarnessScopeMatch(sessionId = "s2"))
        assertEquals(listOf("g1:hi", "raw:hi"), seen)

        // serial 遇到异常直接冒泡
        assertFailsWith<IllegalStateException> {
            root.events.serial(pingKey, "hi")
        }

        // waterfall 洋葱包裹 + 参数改写 + 返回值包装
        root.waterfall(transformKey, priority = 10) { input, next ->
            "[outer:" + next("$input+outer") + "]"
        }
        s1.waterfall(transformKey, priority = 20) { input, next ->
            if (input.startsWith("SHORT")) "short-circuited" else "<inner:" + next("$input+inner") + ">"
        }

        val full = root.events.waterfall(transformKey, "base", HarnessScopeMatch(sessionId = "s1")) { "TERM($it)" }
        assertEquals("[outer:<inner:TERM(base+outer+inner)>]", full)

        val short = root.events.waterfall(transformKey, "SHORT", HarnessScopeMatch(sessionId = "s1")) {
            error("短路时不应到达 terminal")
        }
        assertEquals("[outer:short-circuited]", short)

        // 作用域清空不影响 Global
        root.events.clearScope(HookScope.Session("s1"))
        val afterClear = root.events.waterfall(transformKey, "base", HarnessScopeMatch(sessionId = "s1")) { "TERM($it)" }
        assertEquals("[outer:TERM(base+outer)]", afterClear)
    }

    @Test
    fun `ServiceRegistry 支持拓扑就绪激活、服务撤回自动回收与替换重激活`() {
        val root = HarnessContext.root()
        val keyA = ServiceKey<String>("svc.a")
        val keyB = ServiceKey<Int>("svc.b")
        val lifecycle = mutableListOf<String>()

        val plugin = object : UnitHarnessPlugin("dep.plugin", requires = listOf(keyA, keyB)) {
            override fun apply(ctx: HarnessContext) {
                val a = ctx.requireService(keyA)
                val b = ctx.requireService(keyB)
                lifecycle += "start:$a:$b"
                ctx.effect { lifecycle += "stop:$a:$b" }
            }
        }

        root.use(plugin)
        assertTrue(lifecycle.isEmpty(), "依赖未齐前不得激活")

        val handleA = root.provide(keyA, "alpha")
        assertTrue(lifecycle.isEmpty(), "仅满足一半依赖不得激活")

        root.provide(keyB, 1)
        assertEquals(listOf("start:alpha:1"), lifecycle)

        // 替换 B：自动回收旧实例并按新实例重激活
        root.provide(keyB, 2)
        assertEquals(listOf("start:alpha:1", "stop:alpha:1", "start:alpha:2"), lifecycle)

        // 撤回 A：自动回收插件
        handleA.dispose()
        assertNull(root.serviceOrNull(keyA))
        assertEquals(listOf("start:alpha:1", "stop:alpha:1", "start:alpha:2", "stop:alpha:2"), lifecycle)

        // 重新提供 A：插件自动重新就绪
        root.provide(keyA, "beta")
        assertEquals(
            listOf("start:alpha:1", "stop:alpha:1", "start:alpha:2", "stop:alpha:2", "start:beta:2"),
            lifecycle,
        )
    }

    @Test
    fun `HarnessManifest 支持按 ID 启停、配置覆盖、非法配置回落默认值与整体卸载`() {
        data class RateConfig(val limit: Int)
        val seenConfigs = mutableListOf<Int>()
        val ratePlugin = object : HarnessPlugin<RateConfig> {
            override val id = "p.rate"
            override val defaultConfig = RateConfig(limit = 5)
            override fun apply(ctx: HarnessContext, config: RateConfig) {
                seenConfigs += config.limit
                ctx.registerPersistencePartsFilter("p.rate.filter", { parts, _ ->
                    parts + ChatMessagePart.Text("limit=${config.limit}")
                })
            }
        }
        val togglePlugin = object : UnitHarnessPlugin("p.toggle") {
            override fun apply(ctx: HarnessContext) {
                ctx.registerStepHook("p.toggle.hook", object : AgentHook {})
            }
        }
        val catalog = HarnessPluginCatalog(listOf(ratePlugin, togglePlugin))
        val manifest = HarnessManifest.ofIds("p.rate", "p.toggle", "p.unknown")
            .withDisabled("p.toggle")
            .withConfig("p.rate", RateConfig(limit = 42))

        val root = HarnessContext.root()
        val mounted = root.mount(catalog, manifest)

        assertEquals(listOf(42), seenConfigs)
        assertFalse(root.pipelineRegistry.hasStepHook("p.toggle.hook"), "禁用的插件不应挂载")
        val filtered = root.pipelineRegistry.preparePartsForPersistence(emptyList(), completed = true)
        assertEquals(listOf(ChatMessagePart.Text("limit=42")), filtered)

        mounted.dispose()
        assertTrue(root.pipelineRegistry.preparePartsForPersistence(emptyList(), completed = true).isEmpty())

        // 类型不匹配的配置自动回落 defaultConfig
        seenConfigs.clear()
        val badManifest = HarnessManifest(listOf(HarnessPluginEntry("p.rate", enabled = true, config = "wrong-type")))
        root.mount(catalog, badManifest)
        assertEquals(listOf(5), seenConfigs)
    }

    @Test
    fun `RunCapabilities 默认能力矩阵与 capabilitiesOverride 覆写生效`() {
        val userCtx = com.mine.mio.core.model.RunContext.user("s1")
        val userCaps = userCtx.capabilities(com.mine.mio.core.model.RunSource.USER)
        assertTrue(userCaps.allowInterventions)
        assertTrue(userCaps.allowRoundAutomation)
        assertTrue(userCaps.allowMemoryExtraction)
        assertTrue(userCaps.allowScheduleTools)
        assertTrue(userCaps.allowGoalContinuation)

        val schedCaps = com.mine.mio.core.model.RunContext().capabilities(com.mine.mio.core.model.RunSource.SCHEDULE)
        assertFalse(schedCaps.allowInterventions)
        assertFalse(schedCaps.allowMemoryExtraction)
        assertFalse(schedCaps.allowScheduleTools)
        assertTrue(schedCaps.allowGoalContinuation)

        val subCaps = com.mine.mio.core.model.RunContext().capabilities(com.mine.mio.core.model.RunSource.SUBAGENT)
        assertFalse(subCaps.allowGoalContinuation)

        val custom = com.mine.mio.core.model.RunCapabilities(
            allowInterventions = false,
            allowRoundAutomation = false,
            allowMemoryExtraction = true,
            allowScheduleTools = false,
            allowGoalContinuation = false,
        )
        val overridden = userCtx.copy(capabilitiesOverride = custom)
        assertEquals(custom, overridden.capabilities(com.mine.mio.core.model.RunSource.USER))
        assertNull(overridden.continuation().capabilitiesOverride)
    }

    @Test
    fun `GoalRoundDriverPlugin 通过拓扑服务就绪订阅事件、支持模板配置与能力位阻断`() = runBlocking {
        val root = HarnessContext.root()
        val submitted = mutableListOf<String>()
        var currentGoal: com.mine.mio.core.model.Goal? =
            com.mine.mio.core.model.Goal(text = "完成重构", maxTurns = 2, turnCount = 0)
        val goalCtx = com.mine.mio.core.model.RunContext.user("s1")
        val access = object : com.mine.mio.core.domain.tool.GoalAccess {
            override fun get(sessionId: String) = currentGoal
            override fun context(sessionId: String) = goalCtx
            override fun set(sessionId: String, goal: com.mine.mio.core.model.Goal?, context: com.mine.mio.core.model.RunContext) {
                currentGoal = goal
            }
            override fun set(sessionId: String, goal: com.mine.mio.core.model.Goal?) {
                currentGoal = goal
            }
            override fun compareAndSet(sessionId: String, expected: com.mine.mio.core.model.Goal, updated: com.mine.mio.core.model.Goal): Boolean {
                if (currentGoal != expected) return false
                currentGoal = updated
                return true
            }
        }
        val host = object : GoalContinuationHost {
            override fun isSendHeld(sessionId: String) = false
            override fun goalFor(sessionId: String) = access
            override fun submitGoalTurn(sessionId: String, parts: List<ChatMessagePart>, context: com.mine.mio.core.model.RunContext): Boolean {
                submitted += parts.filterIsInstance<ChatMessagePart.Text>().joinToString("") { it.content }
                return true
            }
        }

        // 先挂载插件（此时 GOAL_HOST 未就绪）
        root.use(
            GoalRoundDriverPlugin(),
            GoalRoundDriverConfig { next, max, text -> "GO($next/$max):$text" },
        )
        root.events.emit(
            HarnessEvents.CONVERSATION_COMPLETED,
            ConversationCompletedEvent("s1", com.mine.mio.core.model.RunSource.USER, goalCtx),
        )
        assertTrue(submitted.isEmpty(), "GOAL_HOST 未提供前不应续跑")

        // 提供 GOAL_HOST 后自动激活
        root.provide(HarnessServiceKeys.GOAL_HOST, host)

        // 若能力位关闭 allowGoalContinuation，则不触发续跑
        val noGoalCtx = goalCtx.copy(
            capabilitiesOverride = goalCtx.capabilities(com.mine.mio.core.model.RunSource.USER).copy(allowGoalContinuation = false),
        )
        root.events.emit(
            HarnessEvents.CONVERSATION_COMPLETED,
            ConversationCompletedEvent("s1", com.mine.mio.core.model.RunSource.USER, noGoalCtx),
        )
        assertTrue(submitted.isEmpty())

        // 正常回合收口触发自定义模板续跑，2 轮后超预算标 EXHAUSTED
        repeat(3) {
            root.events.emit(
                HarnessEvents.CONVERSATION_COMPLETED,
                ConversationCompletedEvent("s1", com.mine.mio.core.model.RunSource.USER, goalCtx),
            )
        }
        assertEquals(listOf("GO(1/2):完成重构", "GO(2/2):完成重构"), submitted)
        assertEquals(com.mine.mio.core.model.Goal.Status.EXHAUSTED, currentGoal?.status)
    }
}
