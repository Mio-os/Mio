package com.mine.mio.core.remote

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.SessionTimeline
import com.mine.mio.core.model.TimelineWindow
import com.mine.mio.core.server.api.InvalidateScopes
import com.mine.mio.core.server.api.ServerNodeProfile
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.ListSerializer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RemoteFlowAndSwrStoreTest {

    @Test
    fun flowRegistryReusesSameKeyAndCapsLruEntries() {
        val stream = ServerEventStream(
            RemoteHttpClient(ServerNodeProfile("n1", "Cloud", "http://127.0.0.1:1")),
            autoStart = false,
        )
        try {
            val registry = RemoteFlowRegistry(stream, maxEntries = 3)
            val f1 = registry.getOrCreate("session:byId:s1", InvalidateScopes.SESSIONS) { "s1" }
            val f1Again = registry.getOrCreate("session:byId:s1", InvalidateScopes.SESSIONS) { "s1" }
            assertSame(f1, f1Again, "同键必须复用同一 RemoteCachedFlow 实例")

            registry.getOrCreate("session:byId:s2", InvalidateScopes.SESSIONS) { "s2" }
            registry.getOrCreate("session:byId:s3", InvalidateScopes.SESSIONS) { "s3" }
            registry.getOrCreate("session:byId:s4", InvalidateScopes.SESSIONS) { "s4" }
            assertEquals(3, registry.size(), "超过上限按 LRU 淘汰")

            registry.clear()
            assertEquals(0, registry.size())
        } finally {
            stream.close()
        }
    }

    @Test
    fun swrStoreEnforcesDefaultTwelveSessionCapAndInPlaceCommitUpdate() {
        val dir = Files.createTempDirectory("mio-swr-sessions").toFile()
        var now = 1_000_000L
        val store = RemoteNodeSnapshotStore(
            swrDir = dir,
            clockMs = { now.also { now += 1_000L } },
            asyncWrites = false,
        )
        try {
            assertEquals(12, RemoteNodeSnapshotStore.DEFAULT_MAX_SWR_SESSIONS)
            for (i in 1..15) {
                val sid = "s-$i"
                val msg = ChatMessage(
                    id = "m-$i",
                    role = ChatRole.User,
                    parts = listOf(ChatMessagePart.Text("hello $i")),
                    slotId = "slot-$i",
                )
                val window = TimelineWindow(
                    timeline = SessionTimeline(messages = listOf(msg), versions = emptyMap()),
                    hasOlder = false,
                    newerCount = 0,
                    restoredAnchorId = null,
                )
                store.writeSessionWindow(sid, window)
                File(dir, "sessions/$sid.json").setLastModified(1_000_000L + i * 10_000L)
            }
            // 再写第 15 条触发最终按 mtime 淘汰：保留最新 12 个（s-4..s-15），淘汰最旧 3 个（s-1..s-3）。
            val refreshLast = store.readSessionWindow("s-15")!!
            store.writeSessionWindow("s-15", refreshLast)
            assertNull(store.readSessionWindow("s-1"))
            assertNull(store.readSessionWindow("s-2"))
            assertNull(store.readSessionWindow("s-3"))
            for (i in 4..15) {
                assertNotNull(store.readSessionWindow("s-$i"), "s-$i 应保留在 12 会话配额内")
            }

            // 终态落库事件原地更新尾页快照，0 HTTP 重拉也能在重启后立刻见到最新回复。
            val reply = ChatMessage(
                id = "reply-15",
                role = ChatRole.Assistant,
                parts = listOf(ChatMessagePart.Text("final answer")),
                slotId = "slot-reply-15",
            )
            store.recordCommittedTailMessage("s-15", reply, listOf("reply-15"))
            val updated = store.readSessionWindow("s-15")
            assertNotNull(updated)
            assertEquals(listOf("m-15", "reply-15"), updated!!.timeline.messages.map { it.id })
            assertEquals(listOf("reply-15"), updated.timeline.versions["reply-15"])
        } finally {
            store.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun remoteCachedFlowHydratesFromDiskImmediatelyThenRevalidatesInBackground() = runBlocking {
        val dir = Files.createTempDirectory("mio-swr-meta").toFile()
        val store = RemoteNodeSnapshotStore(swrDir = dir, asyncWrites = false)
        val stream = ServerEventStream(
            RemoteHttpClient(ServerNodeProfile("n2", "Cloud", "http://127.0.0.1:1")),
            autoStart = false,
        )
        try {
            val slot = store.metadataSlot("providers", ListSerializer(Provider.serializer()))
            val stale = listOf(Provider(id = "p1", name = "Old", type = ProviderType.entries.first()))
            val fresh = listOf(Provider(id = "p1", name = "Fresh", type = ProviderType.entries.first()))
            slot.writeCached(stale)

            val releaseNetwork = CompletableDeferred<Unit>()
            val calls = AtomicInteger(0)
            val flow = remoteObservedFlow(stream, InvalidateScopes.PROVIDERS, diskSlot = slot) {
                calls.incrementAndGet()
                releaseNetwork.await()
                fresh
            }
            assertEquals(stale, flow.currentOrNull())

            val emissions = mutableListOf<List<Provider>>()
            val collector = launch {
                flow.take(2).toList(emissions)
            }
            while (emissions.isEmpty()) {
                kotlinx.coroutines.delay(5)
            }
            assertEquals(stale, emissions.first())
            releaseNetwork.complete(Unit)
            collector.join()

            assertEquals(listOf(stale, fresh), emissions)
            assertEquals(1, calls.get())
            assertEquals(fresh, slot.readCached(), "后台刷新结果必须回写磁盘 SWR 仓")

            File(dir, "providers.json").writeText("{corrupted-json")
            assertNull(slot.readCached())
            assertTrue(!File(dir, "providers.json").exists())
        } finally {
            stream.close()
            store.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun flowRegistryPreservesActiveCollectorUnderLruPressure() = runBlocking {
        val stream = ServerEventStream(
            RemoteHttpClient(ServerNodeProfile("n3", "Cloud", "http://127.0.0.1:1")),
            autoStart = false,
        )
        try {
            val registry = RemoteFlowRegistry(stream, maxEntries = 2)
            val active = registry.getOrCreate("active:1", InvalidateScopes.SESSIONS) { "ok" }
            val ready = CompletableDeferred<String>()
            val collectorJob = launch {
                active.collect { value ->
                    if (!ready.isCompleted) ready.complete(value)
                }
            }
            assertEquals("ok", ready.await())
            assertTrue(active.hasActiveCollectors(), "活跃订阅流必须被记账保护")

            registry.getOrCreate("idle:2", InvalidateScopes.SESSIONS) { "2" }
            registry.getOrCreate("idle:3", InvalidateScopes.SESSIONS) { "3" }
            // active:1 正在被订阅，LRU 只能淘汰空闲的 idle:2，绝不能强杀 active:1
            assertSame(active, registry.getOrCreate("active:1", InvalidateScopes.SESSIONS) { "new" })
            collectorJob.cancel()
        } finally {
            stream.close()
        }
    }

    @Test
    fun remoteCachedFlowRetriesRevalidationAfterTransientFailure() = runBlocking {
        val dir = Files.createTempDirectory("mio-swr-retry").toFile()
        val store = RemoteNodeSnapshotStore(swrDir = dir, asyncWrites = false)
        val stream = ServerEventStream(
            RemoteHttpClient(ServerNodeProfile("n4", "Cloud", "http://127.0.0.1:1")),
            autoStart = false,
        )
        try {
            val slot = store.metadataSlot("providers", ListSerializer(Provider.serializer()))
            val stale = listOf(Provider(id = "p1", name = "Stale", type = ProviderType.entries.first()))
            val fresh = listOf(Provider(id = "p1", name = "Fresh", type = ProviderType.entries.first()))
            slot.writeCached(stale)

            val calls = AtomicInteger(0)
            val flow = remoteObservedFlow(stream, InvalidateScopes.PROVIDERS, diskSlot = slot) {
                if (calls.incrementAndGet() == 1) throw java.io.IOException("transient boot blip")
                fresh
            }
            // 首次订阅先拿到磁盘旧值，后台首次校对失败后 revalidatedOnce 不应被锁死
            val firstList = flow.take(1).toList()
            assertEquals(listOf(stale), firstList)
            kotlinx.coroutines.delay(50)
            assertEquals(1, calls.get())

            // 二次重进页面必须再次触发后台校对并成功拿到新值
            val secondList = flow.take(2).toList()
            assertEquals(listOf(stale, fresh), secondList)
            assertEquals(2, calls.get())
        } finally {
            stream.close()
            store.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun serverProtocolJsonCoercesNullBindingFieldsInSessionConfig() {
        val raw = """{"presetId":null,"knowledgeBaseId":null,"containerId":null,"chatModelId":"m1"}"""
        val decoded = com.mine.mio.core.server.api.ServerProtocol.json.decodeFromString(
            com.mine.mio.core.model.SessionConfig.serializer(),
            raw,
        )
        assertEquals(com.mine.mio.core.model.BUILTIN_PRESET_ID, decoded.presetId)
        assertEquals("", decoded.knowledgeBaseId)
        assertEquals("", decoded.containerId)
        assertEquals("m1", decoded.chatModelId)
    }

    @Test
    fun swrStorePreservesFileOnTransientIoExceptionAndDeletesOnlyOnCorruption() {
        val dir = Files.createTempDirectory("mio-swr-io-vs-corrupt").toFile()
        val failNextRead = java.util.concurrent.atomic.AtomicBoolean(false)
        val store = RemoteNodeSnapshotStore(
            swrDir = dir,
            asyncWrites = false,
            readTextFn = { f ->
                if (failNextRead.getAndSet(false)) {
                    throw java.io.IOException("simulated transient file lock")
                }
                f.readText(Charsets.UTF_8)
            },
        )
        try {
            val slot = store.metadataSlot("providers", ListSerializer(Provider.serializer()))
            val sample = listOf(Provider(id = "p1", name = "Primary", type = ProviderType.entries.first()))
            slot.writeCached(sample)
            val cacheFile = File(dir, "providers.json")
            assertTrue(cacheFile.isFile)

            // 反例：瞬态 IOException 返回 null，但绝不可删除有效缓存文件
            failNextRead.set(true)
            assertNull(slot.readCached())
            assertTrue(cacheFile.isFile, "瞬态 IOException 不得删除原有 SWR 缓存文件")

            // 恢复后再次读取仍完整命中
            assertEquals(sample, slot.readCached())

            // 正例：真正 JSON 损坏（SerializationException）时自动删除自愈
            cacheFile.writeText("{not-valid-json")
            assertNull(slot.readCached())
            assertTrue(!cacheFile.exists(), "损坏 JSON 缓存文件必须删除自愈")
        } finally {
            store.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun swrStoreConcurrentMetadataReadWriteNeverObservesMissingOrTornFile() {
        val dir = Files.createTempDirectory("mio-swr-atomic").toFile()
        val store = RemoteNodeSnapshotStore(swrDir = dir, asyncWrites = false)
        try {
            val slot = store.metadataSlot("providers", ListSerializer(Provider.serializer()))
            val initial = listOf(Provider(id = "p0", name = "Init", type = ProviderType.entries.first()))
            slot.writeCached(initial)

            val done = java.util.concurrent.atomic.AtomicBoolean(false)
            val missingOrCorrupt = AtomicInteger(0)
            val reader = Thread {
                while (!done.get()) {
                    val got = slot.readCached()
                    if (got == null || got.size != 1) {
                        missingOrCorrupt.incrementAndGet()
                    }
                }
            }
            reader.start()
            for (i in 1..60) {
                slot.writeCached(listOf(Provider(id = "p$i", name = "Name-$i", type = ProviderType.entries.first())))
            }
            done.set(true)
            reader.join(5_000)

            assertEquals(0, missingOrCorrupt.get(), "原子替换 + 同文件锁下并发读绝不可见到空文件或半截内容")
            assertTrue(!File(dir, "providers.json.tmp").exists(), "完成后不得残留 .tmp 临时文件")
        } finally {
            store.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun remoteCachedFlowPropagatesCancellationFromDiskSlotAndSurvivesDiskIoError() = runBlocking {
        val stream = ServerEventStream(
            RemoteHttpClient(ServerNodeProfile("n5", "Cloud", "http://127.0.0.1:1")),
            autoStart = false,
        )
        try {
            // 普通 I/O 异常：记日志但不阻断内存流拉取与发射
            val failingDisk = object : SwrDiskSlot<String> {
                override fun readCached(): String? = throw java.io.IOException("disk read err")
                override fun writeCached(value: String) = throw java.io.IOException("disk write err")
            }
            val flow = remoteObservedFlow(stream, InvalidateScopes.PROVIDERS, diskSlot = failingDisk) { "fresh-ok" }
            assertEquals("fresh-ok", flow.take(1).toList().single())

            // CancellationException：必须原样传播，不得被吞
            val cancellingDisk = object : SwrDiskSlot<String> {
                override fun readCached(): String? = null
                override fun writeCached(value: String) = throw kotlinx.coroutines.CancellationException("disk cancelled")
            }
            val flowCancel = remoteObservedFlow(stream, InvalidateScopes.PROVIDERS, diskSlot = cancellingDisk) { "v2" }
            var cancelled = false
            try {
                flowCancel.updateLocal("v1")
            } catch (_: kotlinx.coroutines.CancellationException) {
                cancelled = true
            }
            assertTrue(cancelled, "diskSlot 抛出 CancellationException 必须向上传播")
        } finally {
            stream.close()
        }
    }
}
