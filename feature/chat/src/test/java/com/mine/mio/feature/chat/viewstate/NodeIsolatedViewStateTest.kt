package com.mine.mio.feature.chat.viewstate

import com.mine.mio.feature.chat.pipeline.ChatScaffoldCaches
import com.mine.mio.feature.chat.message.SavedScroll
import com.mine.mio.feature.chat.message.SavedScrollRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NodeIsolatedViewStateTest {

    @Test
    fun switchNodePreservesLocalDraftsAndIsolatesRemoteNodeDrafts() {
        val diskByNode = linkedMapOf<String, LinkedHashMap<String, String>>()
        val store = SessionDraftStore(
            readAllByNode = { node -> diskByNode[node]?.toMap().orEmpty() },
            writeByNode = { node, sid, text ->
                diskByNode.getOrPut(node, ::LinkedHashMap)[sid] = text
            },
            deleteByNode = { node, sid ->
                diskByNode[node]?.remove(sid)
            },
            clearDiskByNode = { node -> diskByNode.remove(node) },
            debounceMillis = 0L,
            initialNodeId = "local",
        )

        store["s-shared"] = "本机未发送草稿"
        assertEquals("本机未发送草稿", diskByNode["local"]?.get("s-shared"))

        // 切至云端节点：绝不删除本机磁盘草稿，且内存中不暴露本机草稿
        store.switchNode("cloud-a")
        assertNull(store["s-shared"])
        assertEquals("本机未发送草稿", diskByNode["local"]?.get("s-shared"))

        store["s-shared"] = "云端草稿"
        assertEquals("云端草稿", diskByNode["cloud-a"]?.get("s-shared"))

        // 切回本机：无损恢复本机草稿
        store.switchNode("local")
        assertEquals("本机未发送草稿", store["s-shared"])
        assertEquals("云端草稿", diskByNode["cloud-a"]?.get("s-shared"))
    }

    @Test
    fun savedScrollRegistryIsolatesLastScrollPerNode() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val diskScrollByNode = linkedMapOf<String, Pair<String, SavedScroll>>()
            val registry = SavedScrollRegistry(
                readLastScrollByNode = { node -> diskScrollByNode[node] },
                writeLastScrollByNode = { node, sid, scroll -> diskScrollByNode[node] = sid to scroll },
                scope = scope,
                debounceMillis = 10_000L,
                initialNodeId = "local",
            )
            registry.switchTo("s1")
            val localScroll = SavedScroll("m-local", 42)
            registry["s1"] = localScroll

            // 切节点前自动 flush 旧节点挂起写回到 local 桶，并加载 cloud-a 桶
            registry.switchNode("cloud-a")
            assertEquals("s1" to localScroll, diskScrollByNode["local"])
            assertNull(registry["s1"])

            registry.switchTo("s1")
            val cloudScroll = SavedScroll("m-cloud", 99)
            registry["s1"] = cloudScroll

            registry.switchNode("local")
            assertEquals("s1" to cloudScroll, diskScrollByNode["cloud-a"])
            assertEquals(localScroll, registry["s1"])
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun scaffoldCachesClearResetsMapsAndInvokesOnClear() {
        var cleared = false
        val caches = ChatScaffoldCaches(maxEntries = 4, onClear = { cleared = true })
        caches.clear()
        assertEquals(0, caches.contentCache.size)
        assertEquals(0, caches.historyCache.size)
        assertEquals(true, cleared)
    }
}
