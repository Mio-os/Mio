package com.mine.mio.core.agent.runtime

import com.mine.mio.core.domain.tool.AgentHook
import com.mine.mio.core.domain.tool.RequestErrorContext
import com.mine.mio.core.domain.tool.RequestErrorDecision

// 图片超限卸载恢复配置：支持经 HarnessManifest.withConfig(IMAGE_OFFLOAD, ...) 覆写每步触发次数。
data class ImageOffloadConfig(
    val maxTriggersPerKey: Int = 1,
)

// 内置图片超限卸载恢复钩子（P2-1B，priority = 820）：
// 每回合最多触发一次，命中多模态图片超限错误且尚未发出内容时卸载最老历史图片并指示重试（不扣瞬态次数）。
class ImageOffloadRecoveryHook(
    private val maxTriggersPerKey: Int = 1,
) : AgentHook {

    constructor(config: ImageOffloadConfig) : this(maxTriggersPerKey = config.maxTriggersPerKey)

    private val lock = Any()
    private val triggers = object : LinkedHashMap<String, Int>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Int>?): Boolean = size > MAX_KEYS
    }

    override suspend fun onRequestError(context: RequestErrorContext): RequestErrorDecision {
        if (context.sawContent || !isImagePayloadLimitError(context.error.message)) {
            return RequestErrorDecision.Propagate
        }
        val key = "${context.runId ?: context.sessionId ?: "default"}:${context.step}"
        val already = synchronized(lock) { triggers[key] ?: 0 }
        if (already >= maxTriggersPerKey) return RequestErrorDecision.Propagate
        val offloaded = offloadOldestImages(context.messages) ?: return RequestErrorDecision.Propagate
        synchronized(lock) { triggers[key] = already + 1 }
        return RequestErrorDecision.Retry(
            delayMs = 0L,
            reason = "image-offload",
            rewrittenMessages = offloaded,
            consumeTransientAttempt = false,
        )
    }

    fun reset(keyPrefix: String) {
        synchronized(lock) { triggers.keys.removeIf { it.startsWith(keyPrefix) } }
    }

    companion object {
        const val HOOK_ID = "builtin.image_offload_recovery"
        const val DEFAULT_PRIORITY = 820
        private const val MAX_KEYS = 128
    }
}
