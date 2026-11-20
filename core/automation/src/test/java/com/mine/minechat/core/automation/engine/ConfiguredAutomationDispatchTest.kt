package com.mine.minechat.core.automation.engine

import com.mine.minechat.core.domain.automation.*
import com.mine.minechat.core.domain.repository.*
import com.mine.minechat.core.domain.session.AgentConfigResolver
import com.mine.minechat.core.model.*
import java.lang.reflect.Proxy
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ConfiguredAutomationDispatchTest {
    private val source = ChatSession("s", "来源", "a")
    private val task = AutomationTask("rule", "普通任务", anchorType = "GLOBAL", anchorId = "", createdAt = 0, triggers = listOf(AutomationTrigger.Rounds(6)),
        recipe = AutomationRecipe("整理", DispatchMode.SILENT, AutomationInput.INCREMENTAL))
    private val created = mutableListOf<ChatSession>()
    private val sent = mutableListOf<AutomationDelivery>()
    private val finished = mutableListOf<AutomationRun>()
    private val claims = mutableSetOf<String>()
    private val counted = mutableSetOf<String>()
    private val receipts = mutableListOf<Pair<String, String?>>()
    private val consumed = mutableSetOf<String>()
    private var status = AutomationRunStatus.COMPLETED
    private var branch = (1..6).flatMap(::turn)

    private fun turn(n: Int) = listOf(ChatMessage("u$n", ChatRole.User, listOf(ChatMessagePart.Text("问题$n"))),
        ChatMessage("r$n", ChatRole.Assistant, listOf(ChatMessagePart.Text("答$n")), parentId = "u$n", finishedAt = 1))

    private val ledger = object : AutomationDeliveryLedger {
        override suspend fun window(taskId: String, sessionId: String) = AutomationWindowState(counted.toSet(), consumed.toSet())
        override suspend fun begin(task: AutomationTask, claim: AutomationDeliveryClaim?, run: AutomationRun): Long? {
            if (!claims.add(requireNotNull(run.triggerKey))) return null
            if (claim is AutomationDeliveryClaim.Window) counted += claim.eligibleUsers
            return claims.size.toLong()
        }
        override suspend fun setTarget(id: Long, sessionId: String) = Unit
        override suspend fun unfinished() = emptyList<AutomationRun>()
        override suspend fun finish(run: AutomationRun) {
            finished += run
            if (run.status == AutomationRunStatus.COMPLETED) consumed += run.inputIds
        }
    }
    private val dispatcher = ConfiguredAutomationDispatch(
        object : SessionRepository by unused() {
            override suspend fun getById(id: String): ChatSession? = source.takeIf { it.id == id }
            override suspend fun createWithBaseline(session: ChatSession, baseline: AgentConfigBaseline, origin: AgentConfigSource) {
                created += session
            }
        }, object : AssistantRepository by unused() {
            override suspend fun getById(id: String) = Assistant(id, "助手", "", modelId = "m")
        }, object : MessageRepository by unused() {
            override suspend fun deliverAutomationReceipt(sessionId: String, replyId: String?, runId: String, output: List<ChatMessagePart>): Boolean {
                receipts += sessionId to replyId
                return true
            }
            override suspend fun automationBranch(sessionId: String, replyId: String) = branch
            override suspend fun getTimeline(sessionId: String) = SessionTimeline(branch, emptyMap())
        }, object : PresetRepository by unused() {
            override suspend fun getById(id: String) = TavernPreset(id = id, name = "预设")
        }, object : AutomationRepository by unused() {
            override fun observeConfigBase(anchorType: String, anchorId: String) =
                flowOf(AgentConfigResolver.builtin.copy(values = SessionConfig(presetId = "p")))
        }, ledger, lazy { object : AutomationTurnPort {
            override suspend fun submit(delivery: AutomationDelivery): AutomationDeliveryResult {
                sent += delivery
                return AutomationDeliveryResult(status)
            }
            override fun recoveredResult(runId: String): AutomationDeliveryResult? = null
        } }, AutomationDeliverBus(), null,
    )

    @Test fun `incremental windows are local and only successful work consumes messages`() = runBlocking {
        status = AutomationRunStatus.FAILED
        dispatcher.dispatch(task, "s", 6, null, "r6")
        assertTrue(consumed.isEmpty())
        branch = branch.dropLast(1) + branch.last().copy(id = "regenerated")
        dispatcher.dispatch(task, "s", 6, null, "regenerated")
        assertEquals(1, created.size)
        branch += (7..12).flatMap(::turn)
        status = AutomationRunStatus.COMPLETED
        dispatcher.dispatch(task, "s", 6, null, "r12")
        assertEquals(listOf(SessionType.AUTO, SessionType.AUTO), created.map { it.sessionType })
        assertTrue(created.all { it.parentSessionId == "s" })
        assertEquals(branch.map { it.id }.toSet(), consumed)
        assertTrue(receipts.isEmpty())
        assertEquals("r12", finished.last().sourceReplyId)
        assertEquals("整理", sent.last().prompt)
        assertTrue(sent.last().materials.contains(ChatMessagePart.Text("问题1")))
    }

    @Test fun `each six turns return to the triggering reply from one child of the same host`() = runBlocking {
        val rule = task.copy(recipe = AutomationRecipe("日报", DispatchMode.RETURN_TO_PARENT))
        dispatcher.dispatch(rule, source.id, 6, null, "r6")
        branch += (7..12).flatMap(::turn)
        repeat(2) { dispatcher.dispatch(rule, source.id, 6, null, "r12") }
        assertEquals(listOf(source.id to "r6", source.id to "r12"), receipts)
        assertEquals(2, created.size)
        assertTrue(created.all { it.sessionType == SessionType.AUTO && it.parentSessionId == source.id })
    }

    @Test fun `a timer needs a host and duplicate expiry creates only one child`() = runBlocking {
        val clock = task.copy(triggers = listOf(AutomationTrigger.At(10)), nextFireAt = 10)
        val due = AutomationDeliveryClaim.Scheduled(null, 12)
        assertFalse(clock.isSupportedSetup())
        dispatcher.dispatch(clock, null, null, due)
        assertTrue(created.isEmpty())

        val scheduled = clock.copy(recipe = AutomationRecipe("日报", DispatchMode.SILENT, timerSessionId = source.id))
        repeat(2) { dispatcher.dispatch(scheduled, null, null, due) }
        assertEquals(SessionType.AUTO, created.single().sessionType)
        assertEquals(source.assistantId, created.single().assistantId)
        assertEquals(source.id, created.single().parentSessionId)
        assertTrue(sent.single().materials.isEmpty())
        assertEquals("session:s", finished.single().logicalTarget)
    }

    private inline fun <reified T> unused(): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, m, _ -> error(m.name) } as T
}
