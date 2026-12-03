package com.mine.mio.core.domain.remote

import java.io.File
import java.nio.file.Files
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NodeStorageAndCacheRegistryTest {

    @Test
    fun nodePrefsNamePreservesLocalAndNamespacesRemote() {
        assertEquals("chat_view_state", NodeStorageLayout.nodePrefsName("chat_view_state", LOCAL_SERVER_NODE_ID))
        assertEquals("chat_view_state", NodeStorageLayout.nodePrefsName("chat_view_state", null))
        assertEquals("chat_view_state", NodeStorageLayout.nodePrefsName("chat_view_state", "  "))
        assertEquals(
            "chat_view_state_node_cloud_a_1",
            NodeStorageLayout.nodePrefsName("chat_view_state", "cloud/a:1"),
        )
    }

    @Test
    fun purgeNodeRemovesUnifiedAndLegacyDirsWithoutTouchingLocalOrOtherNodes() {
        val root = Files.createTempDirectory("mio-node-layout").toFile()
        try {
            val cacheRoot = File(root, "cache")
            val filesRoot = File(root, "files")
            val layout = NodeStorageLayout(cacheRoot, filesRoot)

            val localSkin = File(layout.displaySkinDir(LOCAL_SERVER_NODE_ID), "s1.skin.json").apply {
                parentFile.mkdirs(); writeText("local")
            }
            val nodeASwr = File(layout.swrDir("node-a"), "models.json").apply {
                parentFile.mkdirs(); writeText("a")
            }
            val nodeAFiles = File(layout.nodeFilesDir("node-a"), "view.json").apply {
                parentFile.mkdirs(); writeText("a-files")
            }
            val nodeALegacyMedia = File(cacheRoot, "remote-media/node-a/img.png").apply {
                parentFile.mkdirs(); writeText("img")
            }
            val nodeALegacyAvatar = File(cacheRoot, "remote-avatars/node-a/av.png").apply {
                parentFile.mkdirs(); writeText("av")
            }
            val nodeBSwr = File(layout.swrDir("node-b"), "models.json").apply {
                parentFile.mkdirs(); writeText("b")
            }

            layout.purgeNode(LOCAL_SERVER_NODE_ID)
            assertTrue(localSkin.isFile, "purgeNode 绝不能删本机目录")

            layout.purgeNode("node-a")
            assertFalse(nodeASwr.exists())
            assertFalse(nodeAFiles.exists())
            assertFalse(nodeALegacyMedia.exists())
            assertFalse(nodeALegacyAvatar.exists())
            assertTrue(nodeBSwr.isFile, "其他节点缓存不受影响")
            assertTrue(localSkin.isFile, "本机缓存不受影响")
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun nodeCacheRegistryNotifiesSwitchAndDeleteCleanly() {
        val registry = NodeCacheRegistry()
        val switches = mutableListOf<Pair<String, String>>()
        val deletes = mutableListOf<String>()
        val sub1 = registry.registerOnSwitch { prev, next -> switches += prev to next }
        val sub2 = registry.registerOnDelete { id -> deletes += id }

        registry.notifyNodeSwitched("local", "local")
        assertTrue(switches.isEmpty())

        registry.notifyNodeSwitched("local", "cloud-1")
        assertEquals(listOf("local" to "cloud-1"), switches)

        registry.notifyNodeDeleted(LOCAL_SERVER_NODE_ID)
        assertTrue(deletes.isEmpty(), "绝不通知删除本机节点")

        registry.notifyNodeDeleted("cloud-1")
        assertEquals(listOf("cloud-1"), deletes)

        sub1.close()
        sub2.close()
        registry.notifyNodeSwitched("cloud-1", "cloud-2")
        registry.notifyNodeDeleted("cloud-2")
        assertEquals(1, switches.size)
        assertEquals(1, deletes.size)
    }
}
