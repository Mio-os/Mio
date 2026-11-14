package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import com.mine.minechat.core.domain.repository.SettingsRepository
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.PreferenceSettings
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.feature.chat.message.parts.richtext.looksLikeHtmlDocument
import com.mine.minechat.feature.chat.message.parts.richtext.parseToArtifactCached
import com.mine.minechat.feature.chat.message.parts.richtext.preheatIndices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// 富内容快照态装载期预恢复：与 MarkdownPreheat 同四装载点（切会话/重载/翻页/开场白投影）同窗口顺序，
// 热的是「渲染态」——装载点把本页消息交本类，先于组合从磁盘仓恢复已落仓富块的 Ready 快照 + 预解码位图。
internal class RichContentPreheat(
    private val settingsRepo: SettingsRepository,
    private val richHost: RichContentHost,
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private var job: Job? = null

    // 首帧真高播种（装载点可等待口）：把磁盘快照索引读进内存并发布宽高比快照（RichAspectIndex），
    // 让首帧组合就能拿到已渲染过的富块真实高、占位不再谎报 4:3。
    // 只读索引（一次 JSON，O(条目数)），不碰数据文件、不解码位图 ⇒ 装载点等它不付 IO 罚。
    // 富渲染双开关全关时零成本早退。与 preheat 的差别：本口是时序保证（返回即生效），preheat 是竞速预热。
    suspend fun seedAspects() {
        val prefs = settingsRepo.preferenceSettings.first()
        if (!prefs.markdown || (!prefs.mermaid && !prefs.richHtml)) return
        richHost.store.warmUp()
    }

    // 预恢复一窗消息：anchor 语义与 MarkdownPreheat.preheat 同（记忆滚动位/新者先行）。
    fun preheat(messages: List<ChatMessage>, anchor: Int?) {
        if (messages.isEmpty()) return
        MineLog.w("RichRepro", "预热输入: 消息=${messages.size} 锚=$anchor")
        job?.cancel()
        job = scope.launch {
            val prefs = settingsRepo.preferenceSettings.first()
            if (!prefs.markdown || (!prefs.mermaid && !prefs.richHtml)) return@launch
            val order = preheatIndices(messages.size, anchor)
            val decodeWindow = order.take(PREDECODE_WINDOW).toSet()
            val restored = mutableListOf<RestoredBlock>()
            for (index in order) {
                ensureActive()
                val message = messages[index]
                message.parts.forEachIndexed { partIndex, part ->
                    ensureActive()
                    val content = when (part) {
                        is ChatMessagePart.Text -> part.content.takeIf { it.isNotBlank() }
                        is ChatMessagePart.Summary -> part.content
                        else -> null
                    } ?: return@forEachIndexed
                    collectRich(content, message.id, partIndex, index in decodeWindow, prefs, restored)
                }
            }
            if (restored.isEmpty()) return@launch
            // 恢复次序：视口窗块先 await 解码完成再恢复（首帧即图，杜绝「空盒→图」二段闪）；
            // 窗外块立即恢复（不入视口不付解码账）；解码失败照常恢复（卡片自兜占位）。
            coroutineScope {
                restored.forEach { block ->
                    launch {
                        if (block.inWindow) {
                            (block.payload.raster as? ByteArray)?.let { RichBitmapCache.await(it) }
                        }
                        withContext(Dispatchers.Main.immediate) { // 协调器单线程契约（同 request 的调用语境）
                            richHost.coordinator.restore(block.spec, block.payload)
                        }
                    }
                }
            }
            MineLog.w(
                "RichRepro",
                "预恢复: 块=${restored.size} 解码窗=${restored.count { it.inWindow }}",
            )
        }
    }

    // 单 part 提取富块并恢复（提取式与 MarkdownCodeBlockElement 同构——spec 不同构 = 白恢复）。
    private suspend fun collectRich(
        content: String,
        messageId: String,
        partIndex: Int,
        inWindow: Boolean,
        prefs: PreferenceSettings,
        out: MutableList<RestoredBlock>,
    ) {
        val artifact = parseToArtifactCached(content, prefs.latex) // 与 MarkdownPreheat 同键 ⇒ 通常已热
        val preElements = artifact.document.select("pre")
        if (preElements.isEmpty()) {
            if (content.length > 1000) MineLog.w("RichRepro", "预提取零pre: len=${content.length}")
            return
        }
        preElements.forEachIndexed { ordinal, el ->
            val codeEl = el.selectFirst("code")
            val languageRaw = codeEl?.classNames()
                ?.find { it.startsWith("language-") }
                ?.removePrefix("language-")
                ?: "plaintext"
            val code = codeEl?.wholeText()?.trimEnd('\n') ?: el.wholeText().trimEnd('\n')
            val language = if (languageRaw == "plaintext" && looksLikeHtmlDocument(code)) "html" else languageRaw
            val route = RichContentRoute.decide(language, prefs.mermaid, prefs.richHtml)
            if (route !is RichRoute.Rich) return@forEachIndexed
            val key = richHost.store.latestKeyFor(route.language, code) ?: run {
                MineLog.w("RichRepro", "反查落空: lang=${route.language} len=${code.length} pre数=${preElements.size}")
                return@forEachIndexed
            }
            val payload = richHost.store.get(key) ?: return@forEachIndexed
            out += RestoredBlock(
                RichRenderSpec(
                    RichBlockId(messageId, partIndex, ordinal), route.language, code,
                    key.widthPx, key.themeStamp,
                ),
                payload, inWindow,
            )
        }
    }

    private class RestoredBlock(val spec: RichRenderSpec, val payload: RichSnapshotPayload, val inWindow: Boolean)
}

// 位图预解码窗口：≈ 视口窗跨度 + 上方余量 + 锚位自身，只解码大概率首屏可见的块。
private const val PREDECODE_WINDOW = 11
