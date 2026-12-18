package com.mine.mio.core.mediaview

import androidx.compose.ui.unit.IntSize
import com.mine.mio.core.domain.remote.LOCAL_SERVER_NODE_ID
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 节点隔离单测：验证媒体缓存键按 nodeId 与解码尺寸隔离，且节点切换同步更新活跃作用域。
class MediaImageStateScopeTest {

    @Test
    fun `mediaScopedCacheKey isolates identical URLs and files across nodes and decode sizes`() {
        val url = "https://cdn.example.test/media/avatar.png"
        val localKey = mediaScopedCacheKey("local", url)
        val remoteAKey = mediaScopedCacheKey("node-a", url)
        val remoteBKey = mediaScopedCacheKey("node-b", url)

        assertNotEquals(localKey, remoteAKey)
        assertNotEquals(remoteAKey, remoteBKey)
        assertEquals(localKey, mediaScopedCacheKey("   ", url))

        val thumbKey = mediaScopedCacheKey("node-a", url, IntSize(128, 128))
        val fullKey = mediaScopedCacheKey("node-a", url, IntSize(1080, 1920))
        assertNotEquals(thumbKey, fullKey)
        assertTrue(thumbKey!!.contains("node:node-a|"))

        val file = File("sample.png")
        assertNotEquals(
            mediaScopedCacheKey("local", file),
            mediaScopedCacheKey("node-a", file),
        )
        assertNull(mediaScopedCacheKey("local", null))
        assertNull(mediaScopedCacheKey("local", "   "))
    }

    @Test
    fun `MediaImageNodeCaches updates activeNodeId on switch and normalizes blank to local`() {
        try {
            MediaImageNodeCaches.onNodeSwitched("remote-pc")
            assertEquals("remote-pc", MediaImageNodeCaches.activeNodeId.value)

            MediaImageNodeCaches.onNodeSwitched("  ")
            assertEquals(LOCAL_SERVER_NODE_ID, MediaImageNodeCaches.activeNodeId.value)
        } finally {
            MediaImageNodeCaches.onNodeSwitched(LOCAL_SERVER_NODE_ID)
        }
    }
}
