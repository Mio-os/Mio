package com.mine.mio.server

import com.mine.mio.core.model.NodeRuntimeMode
import com.mine.mio.core.repository.security.ApiKeyCipher
import java.io.File
import java.util.Base64
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir

class LocalNodeServerConfigStoreTest {

    private val testCipher = object : ApiKeyCipher {
        override fun encrypt(plaintext: String): String =
            "enc:" + Base64.getEncoder().encodeToString(plaintext.toByteArray(Charsets.UTF_8))

        override fun decrypt(ciphertext: String): String =
            String(Base64.getDecoder().decode(ciphertext.removePrefix("enc:")), Charsets.UTF_8)
    }

    @Test
    fun `defaults to embedded mode with generated encrypted token and persists updates`(@TempDir dir: File) {
        val configFile = File(dir, "local_node_server.json")
        val statusFile = File(dir, "local_node_server_runtime.json")
        val store = LocalNodeServerConfigStore(configFile, statusFile, testCipher) { "Pixel Test" }

        val initial = store.readOrInit()
        assertEquals(NodeRuntimeMode.EMBEDDED, initial.mode)
        assertTrue(initial.useRustEngine)
        assertEquals(8765, initial.port)
        assertFalse(initial.exposeLan)
        assertEquals("127.0.0.1", initial.bindHost)
        assertEquals("http://127.0.0.1:8765", initial.loopbackUrl)
        assertEquals("Pixel Test", initial.nodeName)
        assertTrue(initial.token.length >= 32)
        // 磁盘文件不存明文令牌
        assertFalse(configFile.readText().contains(initial.token))

        val serverMode = store.updateMode(NodeRuntimeMode.SERVER)
        assertEquals(NodeRuntimeMode.SERVER, serverMode.mode)
        assertEquals(initial.nodeId, serverMode.nodeId)
        assertEquals(initial.token, serverMode.token)

        val lanUpdated = store.updateNetwork(port = 9001, exposeLan = true)
        assertEquals(9001, lanUpdated.port)
        assertTrue(lanUpdated.exposeLan)
        assertEquals("0.0.0.0", lanUpdated.bindHost)
        assertEquals("http://127.0.0.1:9001", lanUpdated.loopbackUrl)

        val rotated = store.rotateToken()
        assertNotEquals(initial.token, rotated.token)
        assertEquals(initial.nodeId, rotated.nodeId)

        assertThrows<IllegalArgumentException> {
            store.updateNetwork(port = 80, exposeLan = false)
        }

        // 重新构造实例后完整还原
        val reloaded = LocalNodeServerConfigStore(configFile, statusFile, testCipher) { "Other" }.readOrInit()
        assertEquals(NodeRuntimeMode.SERVER, reloaded.mode)
        assertEquals(9001, reloaded.port)
        assertTrue(reloaded.exposeLan)
        assertEquals(rotated.token, reloaded.token)
    }

    @Test
    fun `writes and reads cross-process runtime status snapshot atomically`(@TempDir dir: File) {
        val store = LocalNodeServerConfigStore(
            File(dir, "cfg.json"),
            File(dir, "status.json"),
            testCipher,
        )
        val snap = LocalServerRuntimeStatus(
            running = true,
            pid = 4242,
            boundHost = "0.0.0.0",
            actualPort = 8765,
            updatedAtMs = 1_700_000_000_000L,
            error = null,
        )
        store.writeRuntimeStatus(snap)
        assertEquals(snap, store.readRuntimeStatus())
    }
}
