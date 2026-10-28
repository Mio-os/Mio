package com.mine.minechat.core.domain.task

import com.mine.minechat.core.domain.repository.ChatStreamRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.ChatStreamEvent
import com.mine.minechat.core.model.ChatStreamRequest
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.TokenUsage
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf

/**
 * 上下文压缩阶段 3 单测的共用夹具（裁决/边界/预算/引擎四组测试共用，见各测试文件头注）。
 * 全部是**假仓储**（不碰 Android、不碰 Room）——阶段 3 的验收口径就是「JVM 单测，fake repo」。
 */

internal const val TEST_MODEL_ID = "m1"
internal const val TEST_WIRE_ID = "wire-1"
internal const val TEST_PROVIDER_ID = "p1"

internal fun testModel() = ModelInfo(
    id = TEST_MODEL_ID,
    wireId = TEST_WIRE_ID,
    name = "便宜小模型",
    providerId = TEST_PROVIDER_ID,
)

internal fun testProvider() = Provider(id = TEST_PROVIDER_ID, name = "测试商", type = ProviderType.OpenAI)

// ---- 消息构造 ----

internal fun user(id: String, text: String) =
    ChatMessage(id = id, role = ChatRole.User, parts = listOf(ChatMessagePart.Text(text)))

internal fun assistant(id: String, text: String, usage: TokenUsage? = null, lastUsage: TokenUsage? = null) =
    ChatMessage(
        id = id,
        role = ChatRole.Assistant,
        parts = listOf(ChatMessagePart.Text(text)),
        usage = usage,
        lastUsage = lastUsage,
    )

internal fun summaryMsg(id: String, content: String, from: String, to: String) =
    ChatMessage(id = id, role = ChatRole.Assistant, parts = listOf(ChatMessagePart.Summary(content, from, to)))

/** 未执行的工具调用（`content` 空 = MR 的 `isExecuted == false`）。 */
internal fun toolCallMsg(id: String, name: String = "web_search") =
    ChatMessage(
        id = id,
        role = ChatRole.Assistant,
        parts = listOf(ChatMessagePart.Tool(name, arguments = """{"q":"x"}""")),
    )

/** 已执行的工具（`content` 非空 = MR 的 `isExecuted == true`）；MineChat 里调用与结果同处**一个** part。 */
internal fun toolDoneMsg(id: String, name: String = "web_search", result: String = "结果") =
    ChatMessage(
        id = id,
        role = ChatRole.Assistant,
        parts = listOf(ChatMessagePart.Tool(name, content = result, arguments = """{"q":"x"}""")),
    )

/** 交替 user/assistant 的短链（每条 ≈5 token：对齐用例与预算用例共用；量级小的链便于验门禁 ③④）。 */
internal fun shortChain(count: Int, from: Int = 0): List<ChatMessage> =
    (from until from + count).map { i ->
        if (i % 2 == 0) user("u$i", "啊") else assistant("a$i", "哦")
    }

/** 由 id 取下标（断言「边界落在哪一条」时比裸数字可读）。 */
internal fun List<ChatMessage>.indexOfId(id: String): Int = indexOfFirst { it.id == id }

// ---- 假仓储 ----

internal class FakeModelRepository(models: List<ModelInfo> = emptyList()) : ModelRepository {
    private val byId = models.associateBy { it.id }
    override val models: Flow<List<ModelInfo>> = flowOf(models)
    override fun modelsSnapshot(): List<ModelInfo> = byId.values.toList()
    override suspend fun getById(id: String): ModelInfo? = byId[id]
    override suspend fun getByProvider(providerId: String): List<ModelInfo> =
        byId.values.filter { it.providerId == providerId }

    override suspend fun upsert(model: ModelInfo) = Unit
    override suspend fun delete(id: String) = Unit
}

internal class FakeProviderRepository(providers: List<Provider> = emptyList()) : ProviderRepository {
    private val byId = providers.associateBy { it.id }
    override val providers: Flow<List<Provider>> = flowOf(providers)
    override suspend fun getById(id: String): Provider? = byId[id]
    override suspend fun upsert(provider: Provider) = Unit
    override suspend fun delete(id: String) = Unit
    override suspend fun reorder(orderedIds: List<String>) = Unit
}

/**
 * 记录型流式客户端：`reply` 按「请求 + 第几个请求」出事件（**可挂起**，超时用例靠它）；
 * [requests] 按**开始 collect 的顺序**记录（并发时用来断言请求条数/请求体形态）。
 */
internal class FakeStreamRepository(
    private val reply: suspend (ChatStreamRequest, Int) -> List<ChatStreamEvent> = { _, _ ->
        listOf(ChatStreamEvent.TextDelta("摘要"), ChatStreamEvent.Done())
    },
) : ChatStreamRepository {
    private val counter = AtomicInteger()
    val requests: MutableList<ChatStreamRequest> = Collections.synchronizedList(mutableListOf<ChatStreamRequest>())

    override fun stream(request: ChatStreamRequest): Flow<ChatStreamEvent> = flow {
        requests.add(request)
        for (event in reply(request, counter.incrementAndGet())) emit(event)
    }
}

/** 并发探针：每请求先挂 [delayMs] 再回文本，记录**同时在飞**的峰值。 */
internal class ConcurrencyProbeRepository(private val delayMs: Long = 20) : ChatStreamRepository {
    private val inFlight = AtomicInteger()
    val peak = AtomicInteger()
    val count = AtomicInteger()

    override fun stream(request: ChatStreamRequest): Flow<ChatStreamEvent> = flow {
        count.incrementAndGet()
        peak.updateAndGet { maxOf(it, inFlight.incrementAndGet()) }
        delay(delayMs)
        emit(ChatStreamEvent.TextDelta("块"))
        emit(ChatStreamEvent.Done())
        inFlight.decrementAndGet()
    }
}