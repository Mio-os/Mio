package com.mine.mio.feature.chat.message.parts

import android.content.Context
import com.mine.mio.core.contentui.ContentPreparationDispatcher
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.feature.chat.A2uiActionBus
import com.mine.mio.feature.chat.message.parts.a2ui.expandA2uiBlocks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val A2uiPreheatReadyTimeoutMs = 200L

// A2UI 冷启动进屏前预热器（与 ChatPresentationPipeline 经纯函数回调解耦，保持 pipeline/ → message/ 零反向依赖）：
// 1. 在后台线程（ContentPreparationDispatcher）完成 JSON 信封解析与组件映射；
// 2. 切主线程（Main.immediate）幂等投喂进消息级 A2uiCardHost，并等待 activeSurfaces 就绪；
// 3. 列表上屏第 0 帧即同步命中完整 SurfaceModel，消除「30dp 占位 → 0dp 空壳 → 半屏真卡」冷启动跳动。
internal class A2uiColdPreheater(
    private val appContext: Context,
    private val registry: A2uiCardHostRegistry,
    private val bus: A2uiActionBus,
) {
    fun needsPreheat(message: ChatMessage): Boolean {
        val cards = closedA2uiParts(message)
        if (cards.isEmpty()) return false
        val host = registry.peek(message.id) ?: return true
        return cards.any { (ordinal, part) -> !host.isReady(ordinal, part.raw) }
    }

    suspend fun preheat(message: ChatMessage) {
        val cards = closedA2uiParts(message)
        if (cards.isEmpty()) return
        val existing = withContext(Dispatchers.Main.immediate) { registry.peek(message.id) }
        if (existing != null && cards.all { (ordinal, part) -> existing.isReady(ordinal, part.raw) }) return

        // 阶段一：在主线程拿到/建好稳定宿主（A2uiCardHostRegistry 仅主线程访问）
        val host = withContext(Dispatchers.Main.immediate) {
            registry.hostOf(message.id) { A2uiCardHost(appContext, bus) }
        }
        // 阶段二：后台线程解析每张未就绪卡片的 JSON 信封（同步缓存于 host.preparation(ordinal)）
        val preparedList = withContext(ContentPreparationDispatcher) {
            cards.map { (ordinal, part) -> ordinal to host.preparation(ordinal).prepare(part.raw) }
        }
        // 阶段三：主线程幂等投喂进 processor，并等待对应 surfaceId 进入 activeSurfaces（同线程微秒级完成）
        withContext(Dispatchers.Main.immediate) {
            val expectedSurfaces = LinkedHashSet<String>()
            for ((ordinal, prepared) in preparedList) {
                expectedSurfaces += host.feed(ordinal, prepared)
            }
            if (expectedSurfaces.isNotEmpty()) {
                withTimeoutOrNull(A2uiPreheatReadyTimeoutMs) {
                    host.processor.activeSurfaces.first { surfaces ->
                        val activeIds = surfaces.mapTo(HashSet(surfaces.size)) { it.id }
                        expectedSurfaces.all { it in activeIds }
                    }
                }
            }
        }
    }

    private fun closedA2uiParts(message: ChatMessage): List<Pair<Int, ChatMessagePart.A2ui>> {
        var ordinal = 0
        val out = ArrayList<Pair<Int, ChatMessagePart.A2ui>>()
        for (part in message.parts.expandA2uiBlocks()) {
            if (part is ChatMessagePart.A2ui) {
                if (part.closed && part.raw.isNotBlank()) out += ordinal to part
                ordinal++
            }
        }
        return out
    }
}
