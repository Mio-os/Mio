package com.mine.mio.core.plugin

import com.mine.mio.core.model.HostPlatform
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class ManagedNodeRuntimeTest {

    @Test
    fun `version gate requires node 22_13 or newer`() {
        assertFalse(ManagedNodeRuntime.isVersionSupported("v18.20.4"))
        assertFalse(ManagedNodeRuntime.isVersionSupported("v20.19.0"))
        assertFalse(ManagedNodeRuntime.isVersionSupported("v22.12.9"))
        assertTrue(ManagedNodeRuntime.isVersionSupported("v22.13.0"))
        assertTrue(ManagedNodeRuntime.isVersionSupported("v22.15.0"))
        assertTrue(ManagedNodeRuntime.isVersionSupported("v23.0.0"))
    }

    @Test
    fun `skips outdated system node and auto-provisions portable zip with mirror fallback on Windows`(@TempDir tempDir: File) = runBlocking {
        val fakePathDir = File(tempDir, "sys-path").apply { mkdirs() }
        val oldNode = File(fakePathDir, "node.exe").apply { writeText("old-node") }
        val runtimeDir = File(tempDir, "runtime")
        val attemptedUrls = mutableListOf<String>()

        val runtime = ManagedNodeRuntime(
            runtimeDir = runtimeDir,
            platform = HostPlatform.WINDOWS,
            arch = "amd64",
            autoProvision = true,
            mirrors = listOf("https://mirror-a.test/dist", "https://mirror-b.test/dist"),
            pathEnvProvider = { fakePathDir.absolutePath },
            versionProber = { f ->
                if (f.canonicalPath == oldNode.canonicalPath) "v20.18.0" else "v22.15.0"
            },
            downloader = { url, dest ->
                attemptedUrls += url
                if (url.startsWith("https://mirror-a.test")) {
                    throw IllegalStateException("simulated mirror failure")
                }
                writeSingleFileZip(dest, "node-v22.15.0-win-x64/node.exe", "fake-node-binary".toByteArray())
            },
        )

        val resolved = runtime.ensureReady()
        assertEquals(2, attemptedUrls.size)
        assertTrue(attemptedUrls[1].endsWith("/v22.15.0/node-v22.15.0-win-x64.zip"))
        assertTrue(File(resolved).isFile)
        assertTrue(resolved.contains("runtime"))
        assertEquals(ManagedNodeState.Phase.READY, runtime.state.value.phase)
        assertEquals("v22.15.0", runtime.state.value.version)

        // Second call hits cache / installed dir with zero additional download.
        val second = runtime.ensureReady()
        assertEquals(resolved, second)
        assertEquals(2, attemptedUrls.size)
    }

    @Test
    fun `auto-provisions portable tar_gz archive on Linux`(@TempDir tempDir: File) = runBlocking {
        val runtimeDir = File(tempDir, "runtime")
        val runtime = ManagedNodeRuntime(
            runtimeDir = runtimeDir,
            platform = HostPlatform.LINUX,
            arch = "x86_64",
            autoProvision = true,
            mirrors = listOf("https://linux-mirror.test/dist"),
            pathEnvProvider = { "" },
            versionProber = { "v22.15.0" },
            downloader = { _, dest ->
                writeSingleFileTarGz(dest, "node-v22.15.0-linux-x64/bin/node", "#!/bin/sh\necho v22.15.0\n".toByteArray())
            },
        )

        val resolved = runtime.ensureReady()
        val bin = File(resolved)
        assertTrue(bin.isFile)
        assertEquals("node", bin.name)
        assertEquals(ManagedNodeState.Phase.READY, runtime.state.value.phase)
    }

    @Test
    fun `fails cleanly when autoProvision is disabled and no valid node exists`(@TempDir tempDir: File) {
        val runtime = ManagedNodeRuntime(
            runtimeDir = File(tempDir, "runtime"),
            platform = HostPlatform.LINUX,
            arch = "x86_64",
            autoProvision = false,
            pathEnvProvider = { "" },
        )
        val ex = assertThrows(PluginSandboxException::class.java) {
            runBlocking { runtime.ensureReady() }
        }
        assertTrue(ex.message.orEmpty().contains("22.13.0"))
        assertEquals(ManagedNodeState.Phase.FAILED, runtime.state.value.phase)
    }

    @Test
    fun `NodeJsSandboxEngine executes using ManagedNodeRuntime resolved binary`(@TempDir tempDir: File) = runBlocking {
        val runtime = ManagedNodeRuntime(
            runtimeDir = File(tempDir, "runtime"),
            autoProvision = false,
        )
        val engine = NodeJsSandboxEngine(managedRuntime = runtime)
        val out = engine.execute(
            script = "function add(a, b) { return a + b; }",
            entryExpression = "add(19, 23)",
            timeoutMs = 5_000L,
        )
        assertEquals("42", out)
        assertEquals(ManagedNodeState.Phase.READY, runtime.state.value.phase)
    }

    private fun writeSingleFileZip(dest: File, entryPath: String, content: ByteArray) {
        dest.parentFile?.mkdirs()
        ZipOutputStream(dest.outputStream()).use { zos ->
            zos.putNextEntry(ZipEntry(entryPath))
            zos.write(content)
            zos.closeEntry()
        }
    }

    private fun writeSingleFileTarGz(dest: File, entryPath: String, content: ByteArray) {
        dest.parentFile?.mkdirs()
        val tarBytes = buildMinimalTar(entryPath, content)
        GZIPOutputStream(dest.outputStream()).use { it.write(tarBytes) }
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
