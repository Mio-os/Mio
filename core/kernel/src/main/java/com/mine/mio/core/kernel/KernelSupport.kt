package com.mine.mio.core.kernel

import com.mine.mio.core.domain.session.HistoryRun
import com.mine.mio.core.domain.session.HistoryRuns
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatSession
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// AgentKernel 内部件收口：历史运行投影、恢复串行闸门、宿主能力端口与在飞相位注册表。

class KernelHistoryRuns(private val kernel: AgentKernel) : HistoryRuns {
    override fun observe(id: String) = flow {
        kernel.recover()
        emitAll(
            kernel.observe(id).map {
                kernel.runs().filter { it.sessionId == id }.map { run ->
                    HistoryRun(run.runId.value, run.startedAt, run.state.name.lowercase(), run.source.name, run.resultMessageId)
                }
            }.distinctUntilChanged(),
        )
    }
}

internal fun AgentKernel.traceState(record: RunRecord, type: String) = sessionRecorder.custom(
    record.sessionId,
    type,
    buildJsonObject {
        put("runId", record.runId.value)
        put("source", record.source.name)
        put("status", record.state.name.lowercase())
    },
)

internal class KernelRecovery(scope: CoroutineScope, restore: suspend () -> Unit) {
    private val restored by lazy { scope.async(start = CoroutineStart.LAZY) { restore() } }
    private val inputs = Mutex()

    suspend fun await() = restored.await()

    // 恢复前到达的输入按接收顺序等待，旧快照装入后才分配队列 ID、发布并写盘。
    suspend fun admitInput(admit: () -> Unit) = inputs.withLock {
        await()
        admit()
    }
}

// 宿主向 AgentKernel 一次性挂载的不可变能力集：消灭装配期逐个打补丁的 5 处可变 var 端口。
data class KernelHostConfig(
    val createSession: (suspend (String) -> String?)? = null,
    val deleteSession: (suspend (String) -> Unit)? = null,
    val listAssistants: (suspend () -> List<Assistant>)? = null,
    val listSessions: (suspend (String?) -> List<ChatSession>)? = null,
    val getTimeline: (suspend (String) -> List<ChatMessage>)? = null,
) {
    companion object {
        val EMPTY = KernelHostConfig()
    }
}

internal class KernelHostPorts(
    private val cancelAndForget: (String) -> Unit,
) {
    @Volatile
    private var config: KernelHostConfig = KernelHostConfig.EMPTY

    fun attach(config: KernelHostConfig) {
        this.config = config
    }

    suspend fun createSession(assistantId: String): String? = config.createSession?.invoke(assistantId)

    suspend fun deleteSession(sessionId: String) {
        config.deleteSession?.invoke(sessionId) ?: cancelAndForget(sessionId)
    }

    suspend fun listAssistants(): List<Assistant> = config.listAssistants?.invoke() ?: emptyList()
    suspend fun listSessions(assistantId: String? = null): List<ChatSession> = config.listSessions?.invoke(assistantId) ?: emptyList()
    suspend fun getTimeline(sessionId: String): List<ChatMessage> = config.getTimeline?.invoke(sessionId) ?: emptyList()
}

// 会话在飞轮相位注册表（AgentKernel 的内部件）：给 UI 派发 KernelLive。
internal class KernelLiveRegistry {

    private val lock = Any()
    private val lives = ConcurrentHashMap<String, MutableStateFlow<KernelLive?>>()

    fun liveFor(sessionId: String): StateFlow<KernelLive?> =
        lives.getOrPut(sessionId) { MutableStateFlow(null) }.asStateFlow()

    fun start(sessionId: String, runId: RunId, replyId: String?) {
        synchronized(lock) {
            lives.getOrPut(sessionId) { MutableStateFlow(null) }.value = KernelLive(runId = runId, replyId = replyId)
        }
    }

    fun end(sessionId: String, runId: RunId) {
        synchronized(lock) {
            val flow = lives[sessionId] ?: return
            if (flow.value?.runId == runId) flow.value = null
        }
    }

    fun forget(sessionId: String) {
        synchronized(lock) {
            lives.remove(sessionId)?.let { it.value = null }
        }
    }

    fun update(sessionId: String, runId: RunId, transform: (KernelLive) -> KernelLive) {
        synchronized(lock) {
            val flow = lives[sessionId] ?: return
            val cur = flow.value ?: return
            if (cur.runId == runId) flow.value = transform(cur)
        }
    }
}
