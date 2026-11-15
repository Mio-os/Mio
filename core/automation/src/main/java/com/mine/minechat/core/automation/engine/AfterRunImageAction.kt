package com.mine.minechat.core.automation.engine

import com.mine.minechat.core.domain.automation.actionFor
import com.mine.minechat.core.domain.automation.AfterRunImage
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.domain.repository.ImageGenerationRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.repository.ReplyImageRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.model.AutomationAction
import com.mine.minechat.core.model.AutomationRun
import com.mine.minechat.core.model.AutomationRunStatus
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.RunSource
import com.mine.minechat.core.model.SessionType
import com.mine.minechat.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal class AfterRunImageAction(
    private val tasks: AutomationRepository,
    private val sessions: SessionRepository,
    private val assistants: AssistantRepository,
    private val models: ModelRepository,
    private val providers: ProviderRepository,
    private val generator: ImageGenerationRepository,
    private val replies: ReplyImageRepository,
) : AfterRunImage {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun enqueue(sessionId: String, replyId: String, source: RunSource?, onAttached: suspend () -> Unit) {
        if (source != RunSource.USER) return
        scope.launch {
            try {
                if (generateOnce(sessionId, replyId)) onAttached()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                MineLog.w("AfterRunImage", "回答后生图任务处理失败", error)
            }
        }
    }

    internal suspend fun generateOnce(sessionId: String, replyId: String): Boolean {
        val session = sessions.getById(sessionId)?.takeIf { it.sessionType == SessionType.MAIN } ?: return false
        val task = tasks.actionFor(AutomationAction.REPLY_IMAGE, sessionId, session.assistantId) ?: return false
        val reply = replies.claim(sessionId, replyId) ?: return false
        val started = System.currentTimeMillis()
        val result = try {
            val selected = task.modelId.ifBlank {
                session.config?.imageModelId ?: assistants.getById(session.assistantId)?.imageModelId.orEmpty()
            }
            generateAndAttach(sessionId, replyId, reply, selected, task.prompt)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            MineLog.w("AfterRunImage", "图片生成或保存失败", error)
            Result(AutomationRunStatus.FAILED, "图片生成或保存失败")
        }
        try {
            val now = System.currentTimeMillis()
            tasks.recordRun(
                AutomationRun(
                    taskId = task.id,
                    sessionId = sessionId,
                    startedAt = started,
                    finishedAt = now,
                    status = result.status,
                    error = result.reason,
                    durationMs = now - started,
                ),
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            MineLog.w("AfterRunImage", "记录生图结果失败", error)
        }
        return result.status == AutomationRunStatus.COMPLETED
    }

    private suspend fun generateAndAttach(sessionId: String, replyId: String, reply: String, modelId: String, instructions: String): Result {
        val model = modelId.takeIf { it.isNotBlank() }?.let { models.getById(it) }
        val provider = model?.takeIf { it.type == ModelType.IMAGE }?.let { providers.getById(it.providerId) }
        if (model == null || provider == null || !provider.enabled || provider.type != ProviderType.OpenAI) {
            return Result(AutomationRunStatus.SKIPPED, "未配置可用的生图模型")
        }
        val bytes = withTimeoutOrNull(IMAGE_TIMEOUT_MS) {
            generator.generate(
                provider, model.wireId,
                instructions.ifBlank { DEFAULT_PROMPT } + "\n\n" +
                    reply.take(MAX_REPLY_CHARS),
            )
        } ?: return Result(AutomationRunStatus.FAILED, "图片生成超时")
        return if (replies.attach(sessionId, replyId, bytes)) Result(AutomationRunStatus.COMPLETED)
        else Result(AutomationRunStatus.SKIPPED, "原回复已不存在或已有自动配图")
    }

    private data class Result(val status: AutomationRunStatus, val reason: String? = null)

    private companion object {
        const val DEFAULT_PROMPT = "Create one illustration inspired by the reply. Illustrate the subject without reproducing the text."
        const val MAX_REPLY_CHARS = 4_000
        const val IMAGE_TIMEOUT_MS = 125_000L
    }
}
