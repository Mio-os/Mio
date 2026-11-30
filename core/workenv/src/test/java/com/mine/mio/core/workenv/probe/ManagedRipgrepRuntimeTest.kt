package com.mine.mio.core.workenv.probe

import com.mine.mio.core.model.HostPlatform
import com.mine.mio.core.workenv.env.SystemPathBinaryLocator
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class ManagedRipgrepRuntimeTest {

    @Test
    fun `extracts windows rg_exe into binDir and RipgrepRunner observes it dynamically`(@TempDir tempDir: File) = runBlocking {
        val binDir = File(tempDir, "runtime/bin")
        val locator = SystemPathBinaryLocator(
            bundledBinDir = binDir,
            pathEnvProvider = { "" },
            isWindows = true,
        )
        val runner = RipgrepRunner { locator.ripgrep }
        assertFalse(runner.available)

        var installedCallback: File? = null
        val runtime = ManagedRipgrepRuntime(
            binDir = binDir,
            platform = HostPlatform.WINDOWS,
            arch = "amd64",
            autoProvision = true,
            downloadUrls = listOf("https://rg.test/ripgrep-14.1.1-x86_64-pc-windows-msvc.zip"),
            pathEnvProvider = { "" },
            downloader = { _, dest ->
                dest.parentFile?.mkdirs()
                ZipOutputStream(dest.outputStream()).use { zos ->
                    zos.putNextEntry(ZipEntry("ripgrep-14.1.1/rg.exe"))
                    zos.write("fake-rg-exe".toByteArray())
                    zos.closeEntry()
                }
            },
            onInstalled = { installedCallback = it },
        )

        val ready = runtime.ensureReady()
        assertNotNull(ready)
        assertEquals("rg.exe", ready!!.name)
        assertTrue(ready.isFile)
        assertEquals(ready.canonicalPath, installedCallback?.canonicalPath)
        assertTrue(runner.available, "RipgrepRunner should dynamically pick up managed rg without restart")
    }

    @Test
    fun `extracts linux rg from tar_gz into binDir`(@TempDir tempDir: File) = runBlocking {
        val binDir = File(tempDir, "runtime/bin")
        val runtime = ManagedRipgrepRuntime(
            binDir = binDir,
            platform = HostPlatform.LINUX,
            arch = "x86_64",
            autoProvision = true,
            downloadUrls = listOf("https://rg.test/ripgrep-14.1.1-x86_64-unknown-linux-musl.tar.gz"),
            pathEnvProvider = { "" },
            downloader = { _, dest ->
                dest.parentFile?.mkdirs()
                val tarBytes = buildMinimalTar("ripgrep-14.1.1/rg", "#!/bin/sh\necho ripgrep 14.1.1\n".toByteArray())
                GZIPOutputStream(dest.outputStream()).use { it.write(tarBytes) }
            },
        )

        val ready = runtime.ensureReady()
        assertNotNull(ready)
        assertEquals("rg", ready!!.name)
        assertTrue(ready.isFile)
    }

    private fun buildMinimalTar(name: String, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        val header = ByteArray(512)
        name.toByteArray(Charsets.UTF_8).copyInto(header, 0)
        "0000755\u0000".toByteArray(Charsets.US_ASCII).copyInto(header, 100)
        "0000000\u0000".toByteArray(Charsets.US_ASCII).copyInto(header, 108)
        "0000000\u0000".toByteArray(Charsets.US_ASCII).copyInto(header, 116)
        "%011o\u0000".format(content.size).toByteArray(Charsets.US_ASCII).copyInto(header, 124)
        "00000000000\u0000".toByteArray(Charsets.US_ASCII).copyInto(header, 136)
        for (i in 148..155) header[i] = ' '.code.toByte()
        header[156] = '0'.code.toByte()
        "ustar\u000000".toByteArray(Charsets.US_ASCII).copyInto(header, 257)
        val sum = header.sumOf { it.toInt() and 0xFF }
        "%06o\u0000 ".format(sum).toByteArray(Charsets.US_ASCII).copyInto(header, 148)
        out.write(header)
        out.write(content)
        val pad = (512 - (content.size % 512)) % 512
        if (pad > 0) out.write(ByteArray(pad))
        out.write(ByteArray(1024))
        return out.toByteArray()
    }
}
