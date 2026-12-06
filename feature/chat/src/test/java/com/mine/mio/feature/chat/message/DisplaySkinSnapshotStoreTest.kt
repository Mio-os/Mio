package com.mine.mio.feature.chat.message

import com.mine.mio.feature.chat.pipeline.DisplayRegexPartCache
import com.mine.mio.feature.chat.pipeline.DisplaySkinHandle
import com.mine.mio.feature.chat.pipeline.DisplaySkinSnapshotStore
import com.mine.mio.feature.chat.pipeline.FreshSkinPart
import com.mine.mio.feature.chat.pipeline.skinnedPartsIfCached
import com.mine.mio.feature.chat.pipeline.transformPartsCached
import com.mine.mio.core.domain.prompt.regex.DisplaySkinFingerprints
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.RegexPlacement
import com.mine.mio.core.model.RegexScope
import com.mine.mio.core.model.RegexScript
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path

// 磁盘快照仓锁定（DisplaySkinSnapshotStore / recordSettled）：roundtrip 与全部失效/防御分支——
// 原文指纹、part 类型翻转、坏文件当空、条目帽、文件数帽、会话隔离。
class DisplaySkinSnapshotStoreTest {

    @TempDir
    lateinit var tempDir: Path

    @BeforeEach
    fun reset() = DisplayRegexPartCache.clearForTest()

    private val scripts = listOf(
        RegexScript(
            id = "s", name = "s", findRegex = "a", replaceString = "b",
            placement = listOf(RegexPlacement.USER_INPUT, RegexPlacement.AI_OUTPUT, RegexPlacement.REASONING),
            scope = RegexScope.GLOBAL,
        ),
    )
    private val stamp = DisplaySkinFingerprints.scriptsStamp(scripts)

    // 大去抖避免自动落盘：测试直调 flush 控制时序。
    private fun store() = DisplaySkinSnapshotStore(tempDir.toFile(), CoroutineScope(SupervisorJob() + Dispatchers.IO), debounceMs = 60_000L)

    private fun entry(
        product: String,
        raw: String,
        partIndex: Int = 0,
        thinking: Boolean = false,
        userRole: Boolean = false,
        depth: Int = 0,
        scriptsStamp: String = stamp,
        macroStamp: String = "",
    ) = DisplaySkinSnapshotStore.Entry(
        partIndex = partIndex, thinking = thinking, userRole = userRole, depth = depth,
        scriptsStamp = scriptsStamp, macroStamp = macroStamp,
        rawDigest = DisplaySkinFingerprints.contentStamp(raw), product = product,
    )

    private fun msg(id: String, vararg parts: ChatMessagePart) = ChatMessage(id, ChatRole.Assistant, parts.toList())

    private fun queryHit(raw: String): String? {
        val r = skinnedPartsIfCached(ChatRole.Assistant, listOf(ChatMessagePart.Text(raw)), 0, stamp, "")
        return if (r.missing == 0) (r.parts[0] as ChatMessagePart.Text).content else null
    }

    // ── roundtrip：record → flush → 新仓 → promote → L2 命中（冷启动主路径）──

    @Test
    fun `record flush then fresh store promotes into cache`() {
        val s = store()
        val handle = DisplaySkinHandle(scripts, stamp, "s1", s)
        handle.recordSettled(
            "m1", ChatRole.Assistant, 0, "",
            listOf(ChatMessagePart.Text("aaa")),
            listOf(FreshSkinPart(0, ChatMessagePart.Text("baa"), cacheable = true)),
        )
        assertFalse(tempDir.resolve("s1.skin.json").toFile().isFile) // 去抖未到 → 未落盘
        runBlocking { s.flush("s1") }
        assertTrue(tempDir.resolve("s1.skin.json").toFile().isFile)

        // 冷进程形态：清 L2、全新仓实例
        DisplayRegexPartCache.clearForTest()
        val cold = store()
        assertNull(queryHit("aaa")) // 提升前：未命中
        runBlocking { cold.promote("s1", listOf(msg("m1", ChatMessagePart.Text("aaa")))) }
        assertEquals("baa", queryHit("aaa")) // 提升后：命中磁盘皮肤（原文实例对位成功）
    }

    @Test
    fun `remove deletes session snapshot file`() = runBlocking {
        val s = store()
        val handle = DisplaySkinHandle(scripts, stamp, "s1", s)
        handle.recordSettled(
            "m1", ChatRole.Assistant, 0, "",
            listOf(ChatMessagePart.Text("aaa")),
            listOf(FreshSkinPart(0, ChatMessagePart.Text("baa"), cacheable = true)),
        )
        s.flush("s1")
        val file = tempDir.resolve("s1.skin.json").toFile()
        assertTrue(file.isFile, "前提：flush 已落盘")
        s.remove("s1")
        assertFalse(file.exists(), "删除会话后换肤快照文件不得残留")
    }

    @Test
    fun `full pipeline records cacheable entries via handle`() {
        val s = store()
        val handle = DisplaySkinHandle(scripts, stamp, "s1", s)
        val parts = listOf(ChatMessagePart.Text("aaa"), ChatMessagePart.Thinking("ta"))
        val built = transformPartsCached(ChatRole.Assistant, parts, 0, scripts, stamp, "", null)
        handle.recordSettled("m1", ChatRole.Assistant, 0, "", parts, built.fresh)
        runBlocking { s.flush("s1") }

        DisplayRegexPartCache.clearForTest()
        val cold = store()
        runBlocking { cold.promote("s1", listOf(msg("m1", ChatMessagePart.Text("aaa"), ChatMessagePart.Thinking("ta")))) }
        val text = skinnedPartsIfCached(ChatRole.Assistant, listOf(ChatMessagePart.Text("aaa")), 0, stamp, "")
        assertEquals(0, text.missing)
        assertEquals("baa", (text.parts[0] as ChatMessagePart.Text).content)
        val think = skinnedPartsIfCached(ChatRole.Assistant, listOf(ChatMessagePart.Thinking("ta")), 0, stamp, "")
        assertEquals(0, think.missing)
        assertEquals("tb", (think.parts[0] as ChatMessagePart.Thinking).content)
    }

    // ── 失效与防御分支 ──

    @Test
    fun `same message id different raw digests coexist (virtual greeting stable id, 治C)`() {
        val s = store()
        // 虚拟开场白稳定 id：四版本共用 messageId，皮肤条目按原文指纹共存（flush 合并身份收紧）
        s.record("newchat", "vg", listOf(entry(product = "皮0", raw = "原文0")))
        s.record("newchat", "vg", listOf(entry(product = "皮2", raw = "原文2")))
        runBlocking { s.flush("newchat") }
        DisplayRegexPartCache.clearForTest()
        val cold = store()
        runBlocking {
            cold.promote("newchat", listOf(msg("vg", ChatMessagePart.Text("原文0")))) // 切回版本0
            cold.promote("newchat", listOf(msg("vg", ChatMessagePart.Text("原文2")))) // 切到版本2
        }
        assertEquals("皮0", queryHit("原文0")) // 两条互不顶替：各自按原文对位命中
        assertEquals("皮2", queryHit("原文2"))
    }

    @Test
    fun `edited message raw digest mismatch skips stale skin`() {
        val s = store()
        s.record("s1", "m1", listOf(entry(product = "旧皮", raw = "旧原文")))
        runBlocking { s.flush("s1") }
        DisplayRegexPartCache.clearForTest()
        runBlocking { store().promote("s1", listOf(msg("m1", ChatMessagePart.Text("新原文")))) }
        assertNull(queryHit("新原文")) // 原文指纹不匹配 ⇒ 不提升（防新原文 × 旧皮肤）
    }

    @Test
    fun `part kind mismatch skips and unknown message id skips`() {
        val s = store()
        s.record(
            "s1", "m1",
            listOf(
                entry(product = "p0", raw = "t0", thinking = true), // 条目 = Thinking，当前 = Text
                entry(product = "p1", raw = "t1", partIndex = 1),
            ),
        )
        runBlocking { s.flush("s1") }
        DisplayRegexPartCache.clearForTest()
        // m2 不在文件里；m1 的第 0 条类型不匹配、第 1 条 partIndex 越界（消息只有 1 个 part）
        runBlocking {
            store().promote("s1", listOf(msg("m2", ChatMessagePart.Text("x"))))
            store().promote("s1", listOf(msg("m1", ChatMessagePart.Text("t0"))))
        }
        assertNull(queryHit("t0"))
    }

    @Test
    fun `corrupt file treated as empty without crash`() {
        tempDir.resolve("s1.skin.json").toFile().writeText("这不是 JSON {{{")
        DisplayRegexPartCache.clearForTest()
        runBlocking { store().promote("s1", listOf(msg("m1", ChatMessagePart.Text("a")))) }
        assertNull(queryHit("a")) // 坏文件当空：可再生缓存
    }

    @Test
    fun `sessions are isolated by file`() {
        val s = store()
        s.record("s1", "m1", listOf(entry(product = "b", raw = "a")))
        runBlocking { s.flush("s1") }
        DisplayRegexPartCache.clearForTest()
        runBlocking { store().promote("s2", listOf(msg("m1", ChatMessagePart.Text("a")))) }
        assertNull(queryHit("a")) // s2 的文件不存在 ⇒ 零提升
    }

    // ── 帽 ──

    @Test
    fun `entry cap keeps latest 256 and evicts eldest`() {
        val s = store()
        for (i in 0 until 300) s.record("s1", "m$i", listOf(entry(product = "p$i", raw = "r$i")))
        runBlocking { s.flush("s1") }
        DisplayRegexPartCache.clearForTest()
        val timeline = (0 until 300).map { msg("m$it", ChatMessagePart.Text("r$it")) }
        runBlocking { store().promote("s1", timeline) }
        assertNull(skinnedPartsIfCached(ChatRole.Assistant, listOf(ChatMessagePart.Text("r0")), 0, stamp, "").let {
            if (it.missing == 0) "hit" else null
        }) // 最老 44 条被挤出
        assertEquals(
            0,
            skinnedPartsIfCached(ChatRole.Assistant, listOf(ChatMessagePart.Text("r299")), 0, stamp, "").missing,
        ) // 最新保留
    }

    @Test
    fun `sweep keeps 16 newest files by mtime`() {
        val s = store()
        for (i in 0 until 20) {
            val f = tempDir.resolve("sess$i.skin.json").toFile()
            f.writeText("{}")
            f.setLastModified(1_000_000_000_000L + i * 1_000L) // i 越大越新
        }
        runBlocking { s.sweep() }
        val remaining = tempDir.toFile().listFiles { f: File -> f.name.endsWith(".skin.json") }!!
        assertEquals(16, remaining.size)
        assertTrue(remaining.none { it.name == "sess0.skin.json" || it.name == "sess3.skin.json" }) // 最老的被清
        assertTrue(remaining.any { it.name == "sess19.skin.json" }) // 最新的保留
    }

    // ── 去抖自动落盘路径 ──

    @Test
    fun `scheduled flush writes after debounce`() {
        val s = DisplaySkinSnapshotStore(tempDir.toFile(), CoroutineScope(SupervisorJob() + Dispatchers.IO), debounceMs = 0)
        s.record("s1", "m1", listOf(entry(product = "b", raw = "a")))
        val file = tempDir.resolve("s1.skin.json").toFile()
        val written = runBlocking {
            withTimeoutOrNull(2_000L) {
                while (!file.isFile) delay(20)
                true
            } ?: false
        }
        assertTrue(written) // 记账 → 调度 → 自动落盘（IO 段不可中断）
    }
}
