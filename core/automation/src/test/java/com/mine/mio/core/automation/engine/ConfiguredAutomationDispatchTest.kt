package com.mine.mio.core.automation.engine

import com.mine.mio.core.domain.automation.*
import com.mine.mio.core.domain.repository.*
import com.mine.mio.core.domain.session.AgentConfigResolver
import com.mine.mio.core.model.*
import java.lang.reflect.Proxy
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ConfiguredAutomationDispatchTest {
    private val source = ChatSession("s", "来源", "a")
    private val testRecipe = AutomationRecipe(
        userInput = "根据来源对话整理会话、助手和全局记忆。",
        mode = DispatchMode.SILENT,
        history = AutomationHistory.RECENT,
        recentTurns = 6,
    )
    private val task = AutomationTask("rule", "普通任务", anchorType = "GLOBAL", anchorId = "", createdAt = 0, triggers = listOf(AutomationTrigger.Rounds(6)),
        recipe = testRecipe)
    private val created = mutableListOf<ChatSession>()
    private val sent = mutableListOf<AutomationDelivery>()
    private val finished = mutableListOf<AutomationRun>()
    private val claims = mutableSetOf<String>()
    private val counted = mutableSetOf<String>()
    private val receipts = mutableListOf<Pair<String, String?>>()
    private val forked = mutableMapOf<String, List<String>>()
    private var status = AutomationRunStatus.COMPLETED
    private var branch = (1..6).flatMap(::turn)

    private fun turn(n: Int) = listOf(ChatMessage("u$n", ChatRole.User, listOf(ChatMessagePart.Text("问题$n"))),
        ChatMessage("r$n", ChatRole.Assistant, listOf(ChatMessagePart.Text("答$n")), finishedAt = 1))

    private val ledger = object : AutomationDeliveryLedger {
        override suspend fun claimedUsers(taskId: String, sessionId: String) = counted.toSet()
        override suspend fun begin(task: AutomationTask, claim: AutomationDeliveryClaim?, run: AutomationRun): Long? {
            if (!claims.add(requireNotNull(run.triggerKey))) return null
            if (claim is AutomationDeliveryClaim.Window) counted += claim.eligibleUsers
            return claims.size.toLong()
        }
        override suspend fun setTarget(id: Long, sessionId: String) = Unit
        override suspend fun unfinished() = emptyList<AutomationRun>()
        override suspend fun finish(run: AutomationRun) {
            finished += run
        }
    }
    private val dispatcher = ConfiguredAutomationDispatch(
        object : SessionRepository by unused() {
            override suspend fun getById(id: String): ChatSession? = source.takeIf { it.id == id }
            override suspend fun createWithBaseline(session: ChatSession, baseline: AgentConfigBaseline, origin: AgentConfigSource) {
                created += session
            }
        }, object : AssistantRepository by unused() {
            override suspend fun getById(id: String) = Assistant(id, "助手", "")
        }, object : MessageRepository by unused() {
            override suspend fun deliverAutomationReceipt(sessionId: String, replyId: String?, runId: String, output: List<ChatMessagePart>): Boolean {
                assertEquals(listOf(ChatMessagePart.Text("新结果")), output)
                receipts += sessionId to replyId
                return true
            }
            override suspend fun automationBranch(sessionId: String, replyId: String) = branch
            override suspend fun messageVersion(id: String) = ChatMessage(id, ChatRole.Assistant, listOf(ChatMessagePart.Text("新结果")))
            override suspend fun getTimeline(sessionId: String) = SessionTimeline(branch, emptyMap())
        }, object : PresetRepository by unused() {
            override suspend fun getById(id: String) = TavernPreset(id = id, name = "预设")
        }, object : AutomationRepository by unused() {
            override fun observeConfigBase(anchorType: String, anchorId: String) =
                flowOf(AgentConfigResolver.builtin.copy(values = SessionConfig(presetId = "p")))
        }, object : SessionForkRepository by unused() {
            override suspend fun forkWindow(sourceSessionId: String, targetSessionId: String, messageIds: List<String>, requireComplete: Boolean) {
                assertEquals(source.id, sourceSessionId)
                assertEquals(created.last().id, targetSessionId)
                forked[targetSessionId] = messageIds
            }
        }, ledger, lazy { object : AutomationTurnPort {
            override suspend fun submit(delivery: AutomationDelivery): AutomationDeliveryResult {
                assertTrue(forked.containsKey(delivery.sessionId))
                sent += delivery
                return AutomationDeliveryResult(status, resultMessageId = "child-result")
            }
            override fun recoveredResult(runId: String): AutomationDeliveryResult? = null
        } }, AutomationDeliverBus(),
    )

    @Test fun `manual and sixth turn use the same child history without consuming each other or returning`() = runBlocking {
        val manual = AutomationDeliveryClaim.Manual("clicked")
        var opened: String? = null
        dispatcher.dispatch(task.copy(enabled = false), source.id, null, manual, onChild = { opened = it })
        assertEquals(created.single().id, opened)
        assertTrue(counted.isEmpty())
        dispatcher.dispatch(task, source.id, 6, null, "r6")
        assertEquals(2, created.size)
        assertTrue(created.all { it.parentSessionId == source.id && it.sessionType == SessionType.SUBAGENT })
        assertEquals(listOf(true, false), sent.map { it.manual })
        assertEquals(forked.values.first(), forked.values.last())
        assertEquals(1, sent.map { it.prompt }.distinct().size)
        assertTrue(receipts.isEmpty())
        assertEquals(listOf("manual:clicked", "round:s:u6"), finished.map { it.triggerKey })
    }

    @Test fun `six completed turns fork before each user input even after a failed run`() = runBlocking {
        status = AutomationRunStatus.FAILED
        dispatcher.dispatch(task, "s", 6, null, "r6")
        assertEquals((1..6).flatMap(::turn).map { it.id }, forked.values.single())
        branch = branch.dropLast(1) + branch.last().copy(id = "regenerated")
        dispatcher.dispatch(task, "s", 6, null, "regenerated")
        assertEquals(1, created.size)
        branch += (7..12).flatMap(::turn)
        status = AutomationRunStatus.COMPLETED
        dispatcher.dispatch(task, "s", 6, null, "r12")
        assertEquals(listOf(SessionType.SUBAGENT, SessionType.SUBAGENT), created.map { it.sessionType })
        assertTrue(created.all { it.parentSessionId == "s" })
        assertEquals((7..12).flatMap(::turn).map { it.id }, forked.values.last())
        assertTrue(receipts.isEmpty())
        assertEquals("r12", finished.last().sourceReplyId)
        assertEquals(testRecipe.userInput, sent.last().prompt)
    }

    @Test fun `history length is independent of the trigger interval during catch up`() = runBlocking {
        val rule = task.copy(recipe = task.recipe!!.copy(recentTurns = 2))
        branch = (1..12).flatMap(::turn)
        dispatcher.dispatch(rule, "s", 6, null)
        assertEquals(listOf(5..6, 11..12).map { range -> range.flatMap(::turn).map { it.id } }, forked.values.toList())
    }

    @Test fun `effective context starts at the latest summary and stops at each trigger`() = runBlocking {
        val summary = ChatMessage("summary", ChatRole.Assistant, listOf(ChatMessagePart.Summary("摘要", "u1", "r3", 1)))
        branch = (1..3).flatMap(::turn) + summary + (4..12).flatMap(::turn)
        val full = task.copy(recipe = task.recipe!!.copy(history = AutomationHistory.EFFECTIVE))
        dispatcher.dispatch(full, "s", 6, null, null)
        assertEquals(listOf("summary") + (4..6).flatMap(::turn).map { it.id }, forked.values.first())
        assertEquals(listOf("summary") + (4..12).flatMap(::turn).map { it.id }, forked.values.last())
    }

    @Test fun `without compression effective context keeps the whole branch including the greeting`() = runBlocking {
        branch = listOf(ChatMessage("greeting", ChatRole.Assistant, listOf(ChatMessagePart.Text("你好")))) + branch
        dispatcher.dispatch(task.copy(recipe = task.recipe!!.copy(history = AutomationHistory.EFFECTIVE)), "s", 6, null, "r6")
        assertEquals(branch.map { it.id }, forked.values.single())
    }

    @Test fun `each six turns return to the triggering reply from one child of the same host`() = runBlocking {
        val rule = task.copy(recipe = AutomationRecipe("日报", DispatchMode.RETURN_TO_PARENT))
        dispatcher.dispatch(rule, source.id, 6, null, "r6")
        branch += (7..12).flatMap(::turn)
        repeat(2) { dispatcher.dispatch(rule, source.id, 6, null, "r12") }
        assertEquals(listOf(source.id to "r6", source.id to "r12"), receipts)
        assertEquals(2, created.size)
        assertTrue(created.all { it.sessionType == SessionType.SUBAGENT && it.parentSessionId == source.id })
    }

    @Test fun `a timer needs a host and duplicate expiry creates only one child`() = runBlocking {
        val clock = task.copy(triggers = listOf(AutomationTrigger.At(10)), nextFireAt = 10)
        val due = AutomationDeliveryClaim.Scheduled(null, 12)
        assertFalse(clock.isSupportedSetup())
        dispatcher.dispatch(clock, null, null, due)
        assertTrue(created.isEmpty())

        val scheduled = clock.copy(recipe = AutomationRecipe("日报", DispatchMode.SILENT, timerSessionId = source.id))
        repeat(2) { dispatcher.dispatch(scheduled, null, null, due) }
        assertEquals(SessionType.SUBAGENT, created.single().sessionType)
        assertEquals(source.assistantId, created.single().assistantId)
        assertEquals(source.id, created.single().parentSessionId)
        assertEquals(emptyList<String>(), forked.values.single())
        assertEquals("session:s", finished.single().logicalTarget)
    }

    private inline fun <reified T> unused(): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, m, _ -> error(m.name) } as T
}
