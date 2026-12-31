package com.mine.mio.core.container.runtime

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException

class RootfsDownloaderSecurityTest {

    @TempDir
    lateinit var tempDir: File

    @Test
    fun `rejects non-http schemes and malformed urls before opening connection`() {
        val downloader = HttpRootfsDownloader()
        val dest = File(tempDir, "rootfs.tar.gz")

        for (badUrl in listOf(
            "",
            "   ",
            "file:///etc/passwd",
            "ftp://example.com/rootfs.tar.gz",
            "javascript:alert(1)",
            "https://example.com/rootfs with space.tar.gz",
            "not-a-url",
        )) {
            assertThrows(IOException::class.java, {
                downloader.download(badUrl, dest, onProgress = {}, isActive = { true })
            }, "expected IOException for unsafe url: $badUrl")
            assertFalse(dest.exists(), "must not create dest file on rejected url: $badUrl")
        }
    }
}
