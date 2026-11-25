package com.mine.mio.feature.chat.message.parts.richtext.richcontent

import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.PreferenceSettings
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.feature.chat.message.document.ChatDocument
import com.mine.mio.feature.chat.message.document.DisplayOptions
import com.mine.mio.feature.chat.message.document.DocumentBlock
import com.mine.mio.feature.chat.message.document.DocumentId
import com.mine.mio.feature.chat.message.document.PartKey
import com.mine.mio.feature.chat.message.document.PartKeyMapper
import com.mine.mio.feature.chat.message.parts.richtext.PreparedMarkdown
import com.mine.mio.feature.chat.message.parts.richtext.markdownSource
import com.mine.mio.feature.chat.message.parts.richtext.preheatWindowIndices
import com.mine.mio.feature.chat.message.presentation.ChatPresentationProjector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// 富内容快照在普通正文准备完成时预恢复。开场白仍可按原始正文预热。
internal class RichContentPreheat(
    private val settingsRepo: SettingsRepository,
    private val richHost: RichContentHost,
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private var job: Job? = null

    // 首帧真高播种（装载点可等待口）：把磁盘快照索引读进内存并发布宽高比快照（RichAspectIndex），
    // 让首帧组合就能拿到已渲染过的富块真实高、占位不再谎报 4:3。
    // 只读索引（一次 JSON，O(条目数)），不碰数据文件、不解码位图 ⇒ 装载点等它不付 IO 罚。
    // Mermaid 关闭时零成本早退。与 preheat 的差别：本口是时序保证（返回即生效），preheat 是竞速预热。
    suspend fun seedAspects() {
        val prefs = settingsRepo.preferenceSettings.first()
        if (!prefs.markdown || !prefs.mermaid) return
        richHost.store.warmUp()
    }

    // 预恢复一窗消息：anchor 语义与 MarkdownPreheat.preheat 同（记忆滚动位/新者先行）。
    fun preheat(messages: List<ChatMessage>, anchor: Int?) {
        start(messages, anchor) { message, key, part, prefs ->
            val content = part.markdownSource()?.takeIf(String::isNotBlank) ?: return@start null
            ChatPresentationProjector.Shared.prepareDocument(DocumentId("", message.id, key), content,
                DisplayOptions(true, prefs.latex, prefs.html))
        }
    }

    fun preheatPrepared(messages: List<ChatMessage>, bodies: Map<String, PreparedMarkdown>, anchor: Int?) {
        start(messages, anchor) { message, key, _, _ -> bodies[message.id]?.documents?.get(key) }
    }

    private fun start(
        messages: List<ChatMessage>,
        anchor: Int?,
        documentFor: suspend (ChatMessage, PartKey, ChatMessagePart, PreferenceSettings) -> ChatDocument?,
    ) {
        if (messages.isEmpty()) return
        MineLog.w("RichRepro", "预热输入: 消息=${messages.size} 锚=$anchor")
        job?.cancel()
        job = scope.launch {
            val prefs = settingsRepo.preferenceSettings.first()
            if (!prefs.markdown || !prefs.mermaid) return@launch
            val order = preheatWindowIndices(messages.size, anchor)
            val restored = mutableListOf<RestoredBlock>()
            for (index in order) {
                ensureActive()
                val message = messages[index]
                PartKeyMapper.map(message.parts).forEachIndexed { partIndex, (key, part) ->
                    ensureActive()
                    val document = documentFor(message, key, part, prefs) ?: return@forEachIndexed
                    collectRich(document, message.id, richPartIndex(key, partIndex), prefs, restored)
                }
            }
            if (restored.isEmpty()) return@launch
            withContext(Dispatchers.Main.immediate) {
                restored.forEach { block -> richHost.coordinator.restore(block.spec, block.payload) }
            }
            MineLog.w("RichRepro", "预恢复: 块=${restored.size}")
        }
    }

    // Same CodeFence/codeOrdinal consumed by DocumentCodeFenceContent, including nested fences.
    private suspend fun collectRich(
        document: ChatDocument,
        messageId: String,
        partIndex: Int,
        prefs: PreferenceSettings,
        out: MutableList<RestoredBlock>,
    ) {
        val fences = richCodeFences(document.blocks)
        fences.forEach { block ->
            val route = RichContentRoute.decide(block.language, prefs.mermaid)
            if (route !is RichRoute.Rich) return@forEach
            val key = richHost.store.latestKeyFor(route.language, block.code) ?: run {
                MineLog.w("RichRepro", "反查落空: lang=${route.language} len=${block.code.length} pre数=${fences.size}")
                return@forEach
            }
            val payload = richHost.store.get(key) ?: return@forEach
            out += RestoredBlock(
                RichRenderSpec(
                    RichBlockId(messageId, partIndex, block.codeOrdinal), route.language, block.code,
                    key.widthPx, key.themeStamp,
                ),
                payload,
            )
        }
    }

    private class RestoredBlock(val spec: RichRenderSpec, val payload: RichSnapshotPayload)
}

internal fun richCodeFences(blocks: List<DocumentBlock>): List<DocumentBlock.CodeFence> = buildList {
    fun collect(children: List<DocumentBlock>) {
        children.forEach { block ->
            when (block) {
                is DocumentBlock.CodeFence -> add(block)
                is DocumentBlock.ListBlock -> block.items.forEach { collect(it.blocks) }
                is DocumentBlock.Blockquote -> collect(block.children)
                is DocumentBlock.Details -> collect(block.children)
                is DocumentBlock.StyledContainer -> collect(block.children)
                else -> Unit
            }
        }
    }
    collect(blocks)
}

internal fun richPartIndex(key: PartKey, rawIndex: Int): Int = (key as? PartKey.Body)?.ordinal ?: rawIndex
