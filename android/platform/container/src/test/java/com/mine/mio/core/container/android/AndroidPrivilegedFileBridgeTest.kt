package com.mine.mio.core.container.android

import com.mine.mio.core.domain.privilege.AdbShellExecutor
import com.mine.mio.core.domain.privilege.AdbShellOutcome
import com.mine.mio.core.model.AndroidPrivilegeStatus
import com.mine.mio.core.model.AndroidPrivilegeTier
import com.mine.mio.core.container.env.HostPrivilegeGateway
import com.mine.mio.core.container.filecore.ContainerFileException
import java.io.BufferedReader
import java.io.PipedReader
import java.io.PipedWriter
import java.io.StringReader
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AndroidPrivilegedFileBridgeTest {

    @Test
    fun `normalizeProtectedPath collapses slashes dot and parent segments`() {
        assertEquals("/", AndroidPrivilegedFileBridge.normalizeProtectedPath(""))
        assertEquals("/", AndroidPrivilegedFileBridge.normalizeProtectedPath("///"))
        assertEquals("/", AndroidPrivilegedFileBridge.normalizeProtectedPath("/system/.."))
        assertEquals("/system", AndroidPrivilegedFileBridge.normalizeProtectedPath("//system"))
        assertEquals("/system", AndroidPrivilegedFileBridge.normalizeProtectedPath("/system/."))
        assertEquals("/system", AndroidPrivilegedFileBridge.normalizeProtectedPath("/system/app/.."))
        assertEquals("/data/data", AndroidPrivilegedFileBridge.normalizeProtectedPath("/data/./data/"))
        assertEquals("/storage/emulated/0", AndroidPrivilegedFileBridge.normalizeProtectedPath("/storage/emulated/0/foo/.."))
        assertEquals("/data/local/tmp/mio", AndroidPrivilegedFileBridge.normalizeProtectedPath("/data/local/tmp/a/../mio/"))
    }

    @Test
    fun `delete blocks protected roots even with traversal or duplicate slashes`() {
        val bridge = AndroidPrivilegedFileBridge(
            privilegeGateway = object : HostPrivilegeGateway {
                override fun configuredTier() = AndroidPrivilegeTier.STANDARD
                override fun defaultShellTrack() = AndroidPrivilegeTier.STANDARD
                override fun effectiveTier() = AndroidPrivilegeTier.STANDARD
                override fun isAdbReady() = false
                override fun isRootReady() = false
                override fun currentStatus() = AndroidPrivilegeStatus()
            },
            rootBackend = RootShellBackend(),
        )
        val dangerous = listOf(
            "/",
            "//system",
            "/system/.",
            "/system/app/..",
            "/data/./",
            "/data/data/sub/..",
            "/storage/emulated/0/Download/..",
        )
        for (path in dangerous) {
            assertThrows(
                ContainerFileException::class.java,
                { bridge.delete(path) },
                "expected protected root block for $path",
            )
        }
    }

    @Test
    fun `readUntilSentinelBounded caps output while parsing sentinel exit code`() {
        val sentinel = "__MIO_DONE_test__"
        val reader = BufferedReader(StringReader("hello\nworld-extra\n${sentinel}0\n"))
        val (exit, out, truncated) = AndroidPrivilegedFileBridge.readUntilSentinelBounded(
            reader = reader,
            sentinelPrefix = sentinel,
            timeoutMs = 2_000L,
            maxChars = 8,
            onTimeout = {},
        )
        assertEquals(0, exit)
        assertEquals("hello\nwo", out)
        assertTrue(truncated, "output exceeding maxChars must report truncated=true")

        val exactReader = BufferedReader(StringReader("hello\n${sentinel}0\n"))
        val exact = AndroidPrivilegedFileBridge.readUntilSentinelBounded(
            reader = exactReader,
            sentinelPrefix = sentinel,
            timeoutMs = 2_000L,
            maxChars = 64,
            onTimeout = {},
        )
        assertEquals(0, exact.exitCode)
        assertEquals("hello", exact.output)
        assertFalse(exact.truncated, "output within maxChars must report truncated=false")
    }

    @Test
    fun `MAX_ROOT_OUTPUT_CHARS accommodates full base64 expansion of MAX_PRIVILEGED_READ_BYTES`() {
        val rawCap = AndroidPrivilegedFileBridge.MAX_PRIVILEGED_READ_BYTES.toLong()
        val b64Chars = ((rawCap + 2) / 3) * 4
        val wrappedNewlines = (b64Chars / 76) + 2
        val worstCaseChars = b64Chars + wrappedNewlines + 64 // size header
        assertTrue(
            AndroidPrivilegedFileBridge.MAX_ROOT_OUTPUT_CHARS.toLong() >= worstCaseChars,
            "MAX_ROOT_OUTPUT_CHARS (${AndroidPrivilegedFileBridge.MAX_ROOT_OUTPUT_CHARS}) must cover full 16 MiB base64 ($worstCaseChars)",
        )
    }

    @Test
    fun `readUntilSentinelBounded unblocks hung reader on timeout`() {
        val pipeOut = PipedWriter()
        val pipeIn = PipedReader(pipeOut)
        val reader = BufferedReader(pipeIn)
        val killed = AtomicBoolean(false)
        assertThrows(AndroidPrivilegedFileBridge.RootSessionTimeoutException::class.java) {
            AndroidPrivilegedFileBridge.readUntilSentinelBounded(
                reader = reader,
                sentinelPrefix = "__MIO_DONE_never__",
                timeoutMs = 80L,
                maxChars = 1024,
                onTimeout = {
                    killed.set(true)
                    runCatching { pipeOut.close() }
                    runCatching { reader.close() }
                },
            )
        }
        assertTrue(killed.get(), "watchdog should invoke onTimeout to kill hung process")
    }

    @Test
    fun `readBytes clamps negative maxBytes to zero instead of passing negative count to head`() {
        var capturedCmd = ""
        val bridge = AndroidPrivilegedFileBridge(
            privilegeGateway = object : HostPrivilegeGateway {
                override fun configuredTier() = AndroidPrivilegeTier.ADB
                override fun defaultShellTrack() = AndroidPrivilegeTier.ADB
                override fun effectiveTier() = AndroidPrivilegeTier.ADB
                override fun isAdbReady() = true
                override fun isRootReady() = false
                override fun currentStatus() = AndroidPrivilegeStatus()
            },
            rootBackend = RootShellBackend(),
            adbExecutor = object : AdbShellExecutor {
                override val ready: Boolean = true
                override val isRootUid: Boolean = false
                override suspend fun exec(command: String, cwd: String?, timeoutMs: Long): AdbShellOutcome {
                    capturedCmd = command
                    return AdbShellOutcome(exitCode = 0, output = "42\n")
                }
            },
        )
        val (bytes, total) = bridge.readBytes("/data/local/tmp/sample.txt", maxBytes = -100)
        assertEquals(0, bytes.size)
        assertEquals(42L, total)
        assertTrue(capturedCmd.contains("head -c 0 --"), "expected clamped head -c 0, got: $capturedCmd")
    }
}
