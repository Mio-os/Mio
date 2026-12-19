package com.mine.mio.core.workenv.linuxenv

import com.mine.mio.core.workenv.probe.ManagedRipgrepRuntime
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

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
            assertThrows(IOException::class.java, {
                ManagedRipgrepRuntime.validateDownloadUrlOrThrow(badUrl)
            }, "expected ripgrep url validator to reject: $badUrl")
            assertFalse(dest.exists(), "must not create dest file on rejected url: $badUrl")
        }
    }

    @Test
    fun `ripgrep extractZip rejects archive exceeding max entry cap`() {
        val zipFile = File(tempDir, "too-many.zip")
        ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
            for (i in 0..(ManagedRipgrepRuntime.MAX_EXTRACT_ENTRIES + 2)) {
                zos.putNextEntry(ZipEntry("f$i.txt"))
                zos.write(byteArrayOf(0x61))
                zos.closeEntry()
            }
        }
        val runtime = ManagedRipgrepRuntime(binDir = File(tempDir, "bin"))
        val dest = File(tempDir, "out").apply { mkdirs() }
        assertThrows(IOException::class.java) {
            runtime.extractZip(zipFile, dest)
        }
    }
}
