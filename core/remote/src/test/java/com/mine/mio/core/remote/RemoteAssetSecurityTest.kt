package com.mine.mio.core.remote

import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class RemoteAssetSecurityTest {

    @TempDir
    lateinit var tempDir: File

    @Test
    fun `resolveSafeUiCacheTarget blocks pluginId and relativePath traversal`() {
        val cacheRoot = File(tempDir, "ui-cache").apply { mkdirs() }

        for ((pluginId, relPath) in listOf(
            "../escape" to "index.html",
            ".." to "index.html",
            "a/b" to "index.html",
            "a\\b" to "index.html",
            "valid-plugin" to "../secret.txt",
            "valid-plugin" to "..\\secret.txt",
            "valid-plugin" to "sub/../../secret.txt",
            "valid-plugin" to "C:evil.js",
            "valid-plugin" to "index.html\u0000.png",
            "valid-plugin" to "",
            "" to "index.html",
        )) {
            assertNull(
                RemotePluginStore.resolveSafeUiCacheTarget(cacheRoot, pluginId, relPath),
                "expected null for pluginId='$pluginId', relPath='$relPath'",
            )
        }

        val ok = RemotePluginStore.resolveSafeUiCacheTarget(cacheRoot, "demo.plugin_1", "assets/app.js")
        assertNotNull(ok)
        assertTrue(ok!!.canonicalPath.startsWith(File(cacheRoot, "demo.plugin_1").canonicalPath))
    }
}
