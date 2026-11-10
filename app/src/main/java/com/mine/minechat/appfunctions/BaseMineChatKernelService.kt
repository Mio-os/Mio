package com.mine.minechat.appfunctions

import android.os.Build
import androidx.annotation.RequiresApi
import androidx.appfunctions.AppFunctionDeclaration
import androidx.appfunctions.AppFunctionService
import androidx.appfunctions.AppFunctionServiceEntryPoint
import com.mine.minechat.core.kernel.AgentKernel
import com.mine.minechat.core.model.RunSource
import com.mine.minechat.core.agent.TurnRequest
import com.mine.minechat.core.model.ChatMessagePart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.core.context.GlobalContext

// MineChat 内核的 AppFunctions 服务：系统代理/其他 app/语音助手经平台 API 发现并调用，不开 UI；
// 所有操作经内核完成，与 UI 消费同一份内核（create_chat_session → send_message → 订阅 events/await(runId)）
@RequiresApi(36)
@AppFunctionServiceEntryPoint(
    serviceName = "MineChatKernelService",
    appFunctionXmlFileName = "minechat_kernel_service",
)
abstract class BaseMineChatKernelService : AppFunctionService() {

    // 经接线钩取内核（T9.4：内核是 app 单例；ensureWired 拉起主宿主完成执行体接线——冷调可用性与旧形态一致）
    private val kernel: AgentKernel by lazy {
        val koin = GlobalContext.getOrNull() ?: error("Koin not initialized")
        koin.get<com.mine.minechat.core.kernel.KernelUiWiring>().ensureWired()
    }

    /**
     * Creates a new chat session for the specified assistant and returns the session ID.
     * Use the returned session ID with send_message to start a conversation.
     *
     * @param assistantId The ID of the assistant to create the session for.
     * @return The session ID (UUID string).
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    internal suspend fun create_chat_session(assistantId: String): String = withContext(Dispatchers.IO) {
        kernel.createSession(assistantId)
            ?: throw IllegalArgumentException("Assistant not found: $assistantId")
    }

    /**
     * Sends a text message to the specified chat session and starts AI generation.
     * Returns a run ID that can be used to track this generation.
     *
     * @param sessionId The session ID obtained from create_chat_session.
     * @param text The text message to send.
     * @return The run ID (UUID string) for tracking the generation.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    internal suspend fun send_message(sessionId: String, text: String): String = withContext(Dispatchers.IO) {
        val runId = kernel.submit(
            TurnRequest.Send(
                sessionId = sessionId,
                input = listOf(ChatMessagePart.Text(text)),
                // 外部调用来源显式标 EXTERNAL（落库 ⇒ UI 触发卡「外部请求」）
                source = RunSource.EXTERNAL,
            ),
        )
        runId.value
    }

    /**
     * Cancels any ongoing generation in the specified chat session.
     *
     * @param sessionId The session ID to cancel generation for.
     * @return True if a generation was cancelled, false if none was running.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    internal suspend fun cancel_generation(sessionId: String): Boolean = withContext(Dispatchers.IO) {
        kernel.cancelSession(sessionId) != null
    }
}
