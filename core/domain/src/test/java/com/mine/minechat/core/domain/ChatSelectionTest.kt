package com.mine.minechat.core.domain

import com.mine.minechat.core.domain.repository.SelectionStore
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.StartupSnapshot
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * [ChatSelection.restoreAssistant] 让位三态判据的行为契约：
 *  ① 空指针必灌（即便用户已碰过会话级操作——旧 selectionTouched 一刀切曾把这条挡掉，
 *    真机复现 = 侧边栏兜底头像 + 发送静默吞消息整进程）；
 *  ② 预填猜测可被权威值纠偏（镜像漂移修正）；
 *  ③ 用户显式选中 / 深链确定的意图不覆盖（primed 随意图清空，含「切回预填同值」防顶）。
 *
 * fake 两接口只做最小实现；断言全部读内存态（同步写，与 IO 线程上的落盘消费者无竞态）。
 */
class ChatSelectionTest {

    private class FakeStore(private val snapshot: StartupSnapshot) : SelectionStore {
        private val model = MutableStateFlow(snapshot.modelId)
        private val assistant = MutableStateFlow(snapshot.assistantId)
        private val session = MutableStateFlow(snapshot.sessionId)
        override val modelId: Flow<String> = model
        override val assistantId: Flow<String> = assistant
        override val sessionId: Flow<String> = session
        override suspend fun setModelId(id: String) { model.value = id }
        override suspend fun setAssistantId(id: String) { assistant.value = id }
        override suspend fun setSessionId(id: String) { session.value = id }
        override suspend fun setAssistantAndSession(assistantId: String, sessionId: String) {
            assistant.value = assistantId
            session.value = sessionId
        }
        override fun startupSnapshot(): StartupSnapshot = snapshot
        override fun syncStartupMirror(snapshot: StartupSnapshot) = Unit
    }

    private class FakeSessions : SessionRepository {
        private val rows = mutableMapOf<String, ChatSession>()
        override fun observeByAssistant(assistantId: String): Flow<List<ChatSession>> =
            MutableStateFlow(rows.values.filter { it.assistantId == assistantId })
        override fun observeChildren(parentSessionId: String): Flow<List<ChatSession>> =
            MutableStateFlow(rows.values.filter { it.parentSessionId == parentSessionId })
        override suspend fun sessionIdsOfAssistant(assistantId: String): List<String> =
            rows.values.filter { it.assistantId == assistantId }.map { it.id }
        override suspend fun getById(id: String): ChatSession? = rows[id]
        override fun observeById(id: String): Flow<ChatSession?> = MutableStateFlow(rows[id])
        override suspend fun upsert(session: ChatSession) { rows[session.id] = session }
        override suspend fun updateConfig(sessionId: String, transform: (SessionConfig?) -> SessionConfig) {
            rows[sessionId]?.let { rows[sessionId] = it.copy(config = transform(it.config)) }
        }
        override suspend fun delete(id: String) { rows.remove(id) }
        override suspend fun delete(ids: List<String>) { ids.forEach { rows.remove(it) } }
        override suspend fun setPinned(id: String, pinned: Boolean) {
            rows[id]?.let { rows[id] = it.copy(pinned = pinned) }
        }
        override suspend fun setPinned(ids: List<String>, pinned: Boolean) = ids.forEach { setPinned(it, pinned) }
        override suspend fun rename(id: String, title: String) {
            rows[id]?.let { rows[id] = it.copy(title = title) }
        }
        override suspend fun touch(id: String) { rows[id]?.let { rows[id] = it.copy(updatedAt = 1L) } }
        override suspend fun sweepOrphanChildren() = Unit
        override suspend fun sweepEmptySessions(keep: Collection<String>, graceMs: Long) = Unit
    }

    private fun selection(snapshot: StartupSnapshot = StartupSnapshot(restoreLastSession = true)) =
        ChatSelection(FakeStore(snapshot), FakeSessions())

    /** ① 回归用例：首启空指针，用户先碰过会话级操作（点「新聊天」/点会话）也不挡兜底灌入。 */
    @Test
    fun `空指针在会话操作后仍必灌`() = runBlocking {
        val cs = selection()
        cs.selectSession("s1") // 置 selectionTouched（旧判据的卡死触发器）
        cs.restoreAssistant("a1")
        assertEquals("a1", cs.currentAssistantId.value)
    }

    /** ② 预填猜测可被权威值纠偏（镜像漂移：预填 x，DataStore 权威 y → 灌 y）。 */
    @Test
    fun `预填猜测可被权威值纠偏`() {
        val cs = selection(StartupSnapshot(assistantId = "x"))
        cs.restoreAssistant("y")
        assertEquals("y", cs.currentAssistantId.value)
    }

    /** ③ 用户显式切换后，盘上旧值不覆盖（深链保护语义承自旧守卫）。 */
    @Test
    fun `用户显式切换后不被盘上旧值覆盖`() {
        val cs = selection(StartupSnapshot(assistantId = "x"))
        cs.selectAssistant("z")
        cs.restoreAssistant("x")
        assertEquals("z", cs.currentAssistantId.value)
    }

    /** ③' 切回预填同值也不被顶（primed 已被显式切换清空，防「用户最终选择 = 预填值」被旧盘值顶掉）。 */
    @Test
    fun `切回预填同值后不被旧盘值顶掉`() {
        val cs = selection(StartupSnapshot(assistantId = "x"))
        cs.selectAssistant("z")
        cs.selectAssistant("x") // 用户切回预填同值
        cs.restoreAssistant("y") // 盘上（漂移）旧值
        assertEquals("x", cs.currentAssistantId.value)
    }

    /** ③'' 深链确定意图不被盘上旧值覆盖。 */
    @Test
    fun `深链确定意图不被盘上旧值覆盖`() {
        val cs = selection(StartupSnapshot(assistantId = "x"))
        cs.selectSessionInAssistant("d", "sd")
        cs.restoreAssistant("x")
        assertEquals("d", cs.currentAssistantId.value)
    }
}