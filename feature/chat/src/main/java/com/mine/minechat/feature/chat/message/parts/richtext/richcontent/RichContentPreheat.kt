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

/**
 * 富内容**快照态装载期预恢复**（滚动卡顿治理续，2026-10-14 真机取证立项；与 [MarkdownPreheat]
 * 同**四**装载点（切会话 / 重载 / 翻页 + 新聊天态开场白投影，当晚二轮取证补——虚拟开场白不落库，
 * 会话装载点的输入永远缺它，大开场白卡曾走完整旧链 175ms）同窗口顺序，热的是「渲染态」而非
 * 「解析产物」——[MarkdownPreheat] 在
 * com.mine.minechat.feature.chat.message.parts.richtext 包）。
 *
 * **症状（取证账面）**：冷启动 / 重进后富块（html/mermaid）**首次组合**时协调器态 = Idle ⇒
 * 卡片兜底源码卡（MarkdownCodeBlock），要等「卡内 request → 150ms settle 窗 → 串行队列 →
 * 引擎 → 磁盘仓命中（冷读最重）→ Ready」才换快照卡——实测 200-400ms 的「代码 → HTML/图」
 * 闪换（用户口中的「重新渲染一遍」；渲染缓存其实全程命中，纯 Idle→Ready 两段式）。位图侧
 * 再加一跳：Ready 后 RasterSnapshot 首帧 peek 未命中 → 后台解码 ~31ms → 占位再换图。
 *
 * **修法**：装载点（切会话 / 重载 / 翻页）把本页消息交本类，Default 上**先于组合**：
 * ①逐块以「与卡内同构」的方式提取（jsoup 产物 → pre 文档序 → 语言/源码/裸围栏嗅探 →
 * [RichContentRoute.decide] 同开关判定）——blockId / revision 与卡片自算逐字节同构；
 * ②磁盘仓反查（[RichContentSnapshotStore.latestKeyFor]：语言+源码哈希 → 最近一次落仓键，
 * 宽桶/主题戳原样带回——**仓里的键就是这块上次真渲用的键**，同设备同布局 ⇒ 必同 revision）；
 * ③产物直读后 [RichContentCoordinator.restore] **直填 Ready**（不排队不去抖——绕开 150ms
 * settle 才能赶在冷组合之前）；④视口窗位图预解码（[RichBitmapCache.await]，同字节实例入
 * 缓存 ⇒ 卡片组合期 peek 首帧即图）。
 *
 * **取舍**：
 *  - **只恢复已落仓的块**：新内容首渲（WebView/直载）留给用户真看到时的正常链——装载期
 *    不预付这份账。html 一律 ③ 直载后全量落仓 ⇒ 均可恢复（② 净档「不落仓无可恢复」的
 *    例外已随其废除消失，2026-10-15）。
 *  - **代次护栏自愈**：预恢复的 revision 与卡内不合（转屏换桶 / 换肤 / 内容重生成）⇒ 卡自身
 *    request 照常覆盖重渲——最坏退回旧行为，永不挡正路。
 *  - **主题不比对**：反查取最近一次落仓条目（主题未变 = 常态零成本命中）；换肤后的旧主题
 *    快照会被卡内 request 以新 themeStamp 重渲覆盖，与旧行为同级且罕见。
 *  - **竞速**：装载 → 首帧组合只隔 1-3 帧，恢复链（解析命中 + 索引查 + 小文件读 + Main
 *    跳转）与之赛跑：赢 = 首帧即快照面（本次目标）；输 = 闪 <50ms 后换面（旧账 200-400ms）。
 *  - 取消：新预热取消旧（快速切会话只恢复最后那个）；进程寿命 = 作用域寿命。开关全关
 *    （mermaid/richHtml）或 markdown 关 ⇒ 读一次偏好即退出，零装载成本。
 */
internal class RichContentPreheat(
    private val settingsRepo: SettingsRepository,
    private val richHost: RichContentHost,
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private var job: Job? = null

    /** 预恢复一窗消息（[anchor] 语义与 [MarkdownPreheat.preheat] 同：记忆滚动位/新者先行）。 */
    fun preheat(messages: List<ChatMessage>, anchor: Int?) {
        if (messages.isEmpty()) return
        MineLog.w("RichRepro", "预热输入: 消息=${messages.size} 锚=$anchor") // TODO(debug) 复现诊断（结案后移除）：第四装载点/输入可见性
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
            // 恢复次序（2026-10-14 真机二轮定罪后钉死 peek 竞速）：**视口窗块先 await 解码完成再恢复**
            // ——Ready 落地时位图已在缓存 ⇒ 卡片 peek 必命中、首帧即图，杜绝大 PNG（实测 5MB 字节/16MiB
            // 位图，解码 ~50ms）的「空盒→图」二段闪；窗外块立即恢复（不入视口不付解码账）。分块并行无屏障
            // = 小卡不被同窗大卡的解码账单拖住。解码失败照常恢复（卡片自兜占位，与旧路径同语义）。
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
            ) // TODO(debug) 复现诊断（结案后移除）：装载期预恢复对拍（后续卡片 状态 首发应直落 fq4/Ready）
        }
    }

    /** 单 part 提取富块并恢复（提取式与 MarkdownCodeBlockElement 同构——spec 不同构 = 白恢复）。 */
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
            if (content.length > 1000) MineLog.w("RichRepro", "预提取零pre: len=${content.length}") // TODO(debug) 复现诊断（结案后移除）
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
                MineLog.w("RichRepro", "反查落空: lang=${route.language} len=${code.length} pre数=${preElements.size}") // TODO(debug) 复现诊断（结案后移除）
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

/** 位图预解码窗口：≈ 视口窗跨度（8）+ 上方余量（2）+ 锚位自身（1）——只解码大概率首屏可见的块。 */
private const val PREDECODE_WINDOW = 11
