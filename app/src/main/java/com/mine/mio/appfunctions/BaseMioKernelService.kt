package com.mine.mio.appfunctions

import androidx.annotation.RequiresApi
import androidx.appfunctions.AppFunctionDeclaration
import androidx.appfunctions.AppFunctionService
import androidx.appfunctions.AppFunctionServiceEntryPoint
import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatSession
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.core.context.GlobalContext

// Mio 内核的 AppFunctions 服务：系统代理/其他 app/语音助手经平台 API 发现并调用，不开 UI；
// 全部操作统一经 MioApi 单总插座路由至当前活动内核（主进程嵌入式 Rust / 远端节点）。
@RequiresApi(36)
@AppFunctionServiceEntryPoint(
    serviceName = "MioKernelService",
    appFunctionXmlFileName = "mio_kernel_service",
)
abstract class BaseMioKernelService : AppFunctionService() {

    private fun api(): MioApi {
        val koin = GlobalContext.getOrNull() ?: error("Koin not initialized")
        return koin.get<MioApi>()
    }

    /**
     * Creates a new chat session (optionally mounting an assistant role card) and returns the session ID.
     * Use the returned session ID with send_message to start a conversation.
     *
     * @param assistantId Optional role card ID to mount; pass empty string for a direct general chat.
     * @return The session ID (UUID string).
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    internal suspend fun create_chat_session(assistantId: String): String = withContext(Dispatchers.IO) {
        val mio = api()
        val normalizedId = assistantId.trim()
        val assistant = if (normalizedId.isBlank()) null else mio.chat.assistants.getById(normalizedId)
        if (normalizedId.isNotBlank() && assistant == null) {
            throw IllegalArgumentException("Assistant not found: $assistantId")
        }
        val globalCfg = runSuspendCatching { mio.chat.config.global() }.getOrNull()
        val created = mio.chat.sessions.createSession(
            ChatSession(
                id = UUID.randomUUID().toString(),
                title = assistant?.name?.take(24).orEmpty(),
                assistantId = assistant?.id.orEmpty(),
                modelId = globalCfg?.chatModelId?.ifBlank { null },
            ),
        ) { it }
        created.id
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
        api().agent.commands
            .submitExternal(sessionId, listOf(ChatMessagePart.Text(text)))
    }

    /**
     * Cancels any ongoing generation in the specified chat session.
     *
     * @param sessionId The session ID to cancel generation for.
     * @return True if a generation was cancelled, false if none was running.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    internal suspend fun cancel_generation(sessionId: String): Boolean = withContext(Dispatchers.IO) {
        api().agent.commands.cancelSession(sessionId)
    }
}
