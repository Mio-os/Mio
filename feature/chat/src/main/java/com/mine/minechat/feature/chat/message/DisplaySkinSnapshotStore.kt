package com.mine.minechat.feature.chat.message

import com.mine.minechat.core.domain.prompt.regex.DisplaySkinFingerprints
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.log.MineLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.LinkedHashMap

/**
 * 显示换肤快照仓（design/功能/显示换肤快照/方案.md §3.3）：`cacheDir/display_cache/` 每会话
 * 一文件的**可再生派生缓存**——L2（[DisplayRegexPartCache]）的跨进程镜像层。
 *
 * 三条纪律（存储判据树见 architecture.md §5.5）：
 *  - **真相永远是库里的原文**：本仓只存皮的字符串投影 + 烘焙时的键指纹；丢了/坏了 = 当空
 *    退回现算路径（预算 + 慢名单护栏保证现算不挂死），故系统清缓存/文件损坏均非灾难；
 *  - **组合期零 IO**：读取只发生在会话时间线加载同程（[promote]）——把条目提升进 L2 后
 *    组合期照旧查 L2；
 *  - **写盘两段**：[record] 主线程安全（只进缓冲 + 调度），真正落盘 = 尾随去抖
 *    [FLUSH_DEBOUNCE_MS] 后在 IO 线程**读-合-写** + temp/rename 原子替换；只记可缓存条目
 *    （降级判定在 [DisplaySkinHandle.recordSettled] 上游，见方案 D4）。
 *
 * 失效语义（键即指纹 + 原文指纹双校验）：条目自带烘焙时的 role/depth/两指纹 + **原文内容指纹**
 * （[Entry.rawDigest]）；提升时对位**当前时间线 part**——内容被编辑 ⇒ [Entry.rawDigest] 不匹配 ⇒
 * 跳过该条（提升键的 part 分量是当前实例，没有这层校验会把旧皮贴给新原文）；深度随新消息漂移 ⇒
 * 键的 depth 分量不匹配 ⇒ 自然失效重算。(messageId, partIndex) 对不上当前时间线或 part 类型
 * 翻转 ⇒ 跳过（防御）。会话删除/主库清库 ⇒ 孤儿文件不再被读取触达，由 [sweep] 文件数帽挤出。
 */
internal class DisplaySkinSnapshotStore(
    private val dir: File,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val debounceMs: Long = FLUSH_DEBOUNCE_MS,
) {

    @Serializable
    internal data class Entry(
        val partIndex: Int,
        val thinking: Boolean,
        val userRole: Boolean,
        val depth: Int,
        val scriptsStamp: String,
        val macroStamp: String,
        /** 烘焙时 part **原文**内容指纹（[DisplaySkinFingerprints.contentStamp]）：提升时与当前
         *  part 内容比对，不匹配（消息被编辑）即跳过——防新原文 × 旧皮肤静默串皮。 */
        val rawDigest: String,
        val product: String,
    )

    @Serializable
    private data class SkinFile(val version: Int = FILE_VERSION, val entries: LinkedHashMap<String, List<Entry>> = LinkedHashMap())

    private val json = Json { ignoreUnknownKeys = true }

    /** 待落盘缓冲（sessionId → messageId → 条目）与去抖任务表；[lock] 内访问。 */
    private val pending = LinkedHashMap<String, LinkedHashMap<String, List<Entry>>>()
    private val flushJobs = HashMap<String, Job>()
    /** 已删会话墓碑：删除与在飞 flush 赛跑时，写完还要再删一次（见 [remove]/[flush]）。 */
    private val removed = HashSet<String>()
    private val lock = Any()

    /**
     * 会话时间线加载同程预取（[ChatSessionManager] 的 switchSession/reload 调用；IO 线程）：
     * 读会话文件 → 逐条对位当前时间线 → 提升进 [DisplayRegexPartCache]。
     * 文件缺失/损坏 = 当空（可再生缓存，MineLog.w 一行）。提升幂等：热进程重复调 = 同键重 put。
     */
    suspend fun promote(sessionId: String, messages: List<ChatMessage>) = withContext(Dispatchers.IO) {
        if (sessionId.isBlank() || messages.isEmpty()) return@withContext
        if (synchronized(lock) { sessionId in removed }) return@withContext
        val file = fileOf(sessionId)
        if (!file.isFile) return@withContext
        val entries = read(file).entries
        if (entries.isEmpty()) return@withContext
        val byId = HashMap<String, ChatMessage>(messages.size)
        messages.forEach { byId[it.id] = it }
        for ((messageId, list) in entries) {
            val message = byId[messageId] ?: continue // 消息已删/不在驻留窗口 → 跳过（文件侧自净）
            for (e in list) {
                val part = message.parts.getOrNull(e.partIndex) ?: continue
                if (e.thinking != (part is ChatMessagePart.Thinking)) continue // 类型翻转防御
                // 原文指纹校验：消息被编辑 ⇒ 当前内容 ≠ 烘焙时内容 ⇒ 跳过（防新原文贴旧皮肤）
                if (DisplaySkinFingerprints.contentStamp(skinnableContent(part) ?: "") != e.rawDigest) continue
                val value = when (part) {
                    is ChatMessagePart.Text -> part.copy(content = e.product)
                    is ChatMessagePart.Thinking -> part.copy(content = e.product)
                    else -> continue
                }
                DisplayRegexPartCache.put(
                    DisplayRegexPartCache.Key(
                        role = if (e.userRole) ChatRole.User else ChatRole.Assistant,
                        depth = e.depth,
                        scriptsStamp = e.scriptsStamp,
                        macroStamp = e.macroStamp,
                        part = part,
                    ),
                    value,
                )
            }
        }
    }

    /**
     * settle 记账入口（DisplaySkin 的 LaunchedEffect 现算收尾调用；主线程安全）：
     * 进缓冲 + 尾随去抖调度（同会话在飞任务取消重排——取消只可能命中 delay 段，IO 段不可
     * 中断必跑完，读-合-写期间新到的条目由收尾重排兜底，无丢失窗口）。缓冲内即按
     * [mergeEntries] 身份合并（同 id 连续记账不互相顶掉）。
     */
    fun record(sessionId: String, messageId: String, entries: List<Entry>) {
        if (sessionId.isBlank() || messageId.isBlank() || entries.isEmpty()) return
        synchronized(lock) {
            if (sessionId in removed) return
            val byMsg = pending.getOrPut(sessionId, ::LinkedHashMap)
            byMsg[messageId] = mergeEntries(byMsg[messageId].orEmpty(), entries)
            flushJobs.remove(sessionId)?.cancel()
            flushJobs[sessionId] = scope.launch {
                if (debounceMs > 0) delay(debounceMs)
                flush(sessionId)
            }
        }
    }

    /**
     * 单会话读-合-写（IO 线程；测试直调）。合并语义：条目身份 = messageId
     * + partIndex + thinking + **原文指纹**——同身份最新烘焙胜（替换），**异指纹共存**：虚拟开场白
     * 改稳定 id 后多版本共用一个 messageId，按原文指纹共存互不顶替，promote 按当前原文对位取皮；
     * 真实消息内容按 id 不可变 ⇒ 共存分支对它们天然不触发（行为与旧「整组替换」等价）。
     */
    internal suspend fun flush(sessionId: String): Unit = withContext(Dispatchers.IO) {
        val batch: LinkedHashMap<String, List<Entry>> = synchronized(lock) {
            pending.remove(sessionId) ?: return@withContext
        }
        val file = fileOf(sessionId)
        val merged = (if (file.isFile) read(file) else SkinFile()).entries
        batch.forEach { (mid, es) -> merged[mid] = mergeEntries(merged.remove(mid).orEmpty(), es) }
        capEntries(merged)
        write(file, SkinFile(entries = merged))
        // 与 remove 赛跑：若写盘期间会话被删，删掉刚写的文件，终止本轮补写
        val stillLive = synchronized(lock) { sessionId !in removed }
        if (!stillLive) {
            file.delete()
            return@withContext
        }
        // 写盘期间又有新条目到达（record 的取消没赶上 IO 段）→ 立刻补一轮
        synchronized(lock) {
            if (sessionId in pending && sessionId !in removed) {
                flushJobs[sessionId] = scope.launch { flush(sessionId) }
            }
        }
    }

    /**
     * 文件数帽清扫（宿主 init 一次，IO 线程）：按 mtime 保留最新 [MAX_SESSION_FILES] 个会话文件。
     * **刻意不做「按库差集删孤儿」**：会话仓库没有跨助手的全量会话流，按当前助手的会话集差集
     * 会误删其他助手的活文件（它们的快照会在下次进入时白白重建）；删除会话/主库清库留下的
     * 孤儿文件**不再被任何 promote 读到**（删掉的会话不会被切换进去），只占帽内一席、由新会话
     * 文件自然挤出 = 无界增长已封死，正确性零风险。
     */
    suspend fun sweep() = withContext(Dispatchers.IO) {
        dir.mkdirs()
        val live = dir.listFiles { f -> f.isFile && f.name.endsWith(SUFFIX) } ?: return@withContext
        if (live.size > MAX_SESSION_FILES) {
            live.sortedByDescending { it.lastModified() }
                .drop(MAX_SESSION_FILES)
                .forEach { it.delete() }
        }
    }

    /**
     * 会话删除联动：丢缓冲 + 撤在飞写 + 删该会话文件（可再生缓存，删失败也无害）。
     * 删除用例调用；与 [record] 并发时以 [lock] 收口，不会删完又被尾随写补回。
     */
    suspend fun remove(sessionId: String): Unit = withContext(Dispatchers.IO) {
        if (sessionId.isBlank()) return@withContext
        synchronized(lock) {
            removed += sessionId
            pending.remove(sessionId)
            flushJobs.remove(sessionId)?.cancel()
        }
        fileOf(sessionId).delete()
    }

    /** 条目身份合并（治C）：身份 = partIndex + thinking + 原文指纹——同身份最新烘焙胜、异指纹共存。 */
    private fun mergeEntries(prev: List<Entry>, new: List<Entry>): List<Entry> =
        prev.filterNot { old -> new.any { it.partIndex == old.partIndex && it.thinking == old.thinking && it.rawDigest == old.rawDigest } } + new

    private fun capEntries(merged: LinkedHashMap<String, List<Entry>>) {
        // 先按条目数帽（对齐 L2 的 256 part 量级）再按字节帽（Izumi 级皮肤 77K 字/条时的硬界）
        var total = merged.values.sumOf { it.size }
        var iter = merged.entries.iterator()
        while (total > MAX_FILE_ENTRIES && iter.hasNext()) {
            total -= iter.next().value.size
            iter.remove()
        }
        var bytes = merged.values.sumOf { list -> list.sumOf { it.product.length } }
        iter = merged.entries.iterator()
        while (bytes > MAX_FILE_CHARS && iter.hasNext()) {
            bytes -= iter.next().value.sumOf { it.product.length }
            iter.remove()
        }
    }

    private fun read(file: File): SkinFile = try {
        json.decodeFromString(SkinFile.serializer(), file.readText(Charsets.UTF_8))
    } catch (e: Exception) {
        MineLog.w(TAG, "快照文件读失败当空（可再生）: ${file.name}", e)
        SkinFile()
    }

    private fun write(file: File, data: SkinFile) {
        try {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(json.encodeToString(SkinFile.serializer(), data), Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                tmp.delete()
                MineLog.w(TAG, "快照原子替换失败: ${file.name}")
            }
        } catch (e: Exception) {
            MineLog.w(TAG, "快照写失败（可再生，丢弃）: ${file.name}", e)
        }
    }

    private fun fileOf(sessionId: String): File {
        val safe = sessionId.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.ifEmpty { "x" }
        return File(dir, safe + SUFFIX)
    }

    /** 可换肤文本字段（Text/Thinking 的 content；与 DisplaySkin 的 skinnableText 同域）。 */
    private fun skinnableContent(part: ChatMessagePart): String? = when (part) {
        is ChatMessagePart.Text -> part.content
        is ChatMessagePart.Thinking -> part.content
        else -> null
    }

    /**
     * 播种器侧的免协程提升口（[promote] 的即发即忘形态，治A 配套）：ChatGreetingSeeder.applyVirtual
     * 是非挂起函数（五处调用点零改动），经本口借仓自有 scope 派发 IO 提升；幂等同 [promote]。
     */
    internal fun promoteAsync(sessionId: String, messages: List<ChatMessage>) {
        scope.launch { promote(sessionId, messages) }
    }

    /**
     * 播种器冷启首帧专用**可等待**提升：即发即忘形态与 uiState 投影赛跑
     * ⇒ 首组合的 skinnedPartsIfCached 晚到一拍 = 1 帧原文（冷启「气泡高 15324 原文高 → 11988 皮肤高」
     * 真机头部定罪）。[refreshForNewChat] 在 applyVirtual **之前**挂起等本口（IO 数 ms，主线程不阻塞），
     * 首组合必命中 L2；幂等同 [promote]，与 applyVirtual 内的 promoteAsync 双发无害。
     */
    internal suspend fun promoteNow(sessionId: String, messages: List<ChatMessage>) {
        promote(sessionId, messages)
    }

    internal companion object {
        /**
         * 新聊天虚拟期的**合成会话键**：开场白皮肤此前
         * 「只现算不落盘」⇒ 每次冷启动重付换肤变换、首帧闪原文 30-50ms（探针「正文解析
         * len=原文 → len=皮肤」两连发定罪）。键值无魔法要求：条目自带全部失效指纹（脚本/宏/
         * 原文 + role/depth），换助手/换模型/编辑 ⇒ 指纹不匹配自动失效重算——合成键只是一条
         * **地址**不是第二真相（§5.5 判据树原样适用）。ChatScreen 记账侧与播种器提升侧共用。
         */
        internal const val NEW_CHAT_SESSION_KEY = "newchat"
        const val TAG = "DisplaySkinSnapshotStore"
        const val SUFFIX = ".skin.json"
        const val FILE_VERSION = 1

        /** 每会话条目帽：对齐 L2 的 256 part 量级（约两屏），深历史滚动时现算。 */
        const val MAX_FILE_ENTRIES = 256

        /** 每会话字节帽（字符数）：Izumi 级皮肤 77K 字/条时的硬界（≈4MB 文件）。 */
        const val MAX_FILE_CHARS = 4 * 1024 * 1024

        /** 会话文件数帽（sweep 时按 mtime 保留最新）。 */
        const val MAX_SESSION_FILES = 16

        /** 尾随去抖：settle 后合并一批写，流式期间不逐帧碰盘。 */
        const val FLUSH_DEBOUNCE_MS = 2_000L
    }
}
