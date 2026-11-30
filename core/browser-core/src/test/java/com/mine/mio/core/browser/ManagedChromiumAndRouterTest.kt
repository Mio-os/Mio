package com.mine.mio.core.browser

import com.mine.mio.core.browser.cdp.CdpBrowserProcessManager
import com.mine.mio.core.browser.cdp.CdpInputDispatcher
import com.mine.mio.core.browser.cdp.CdpScreenshotProcessor
import com.mine.mio.core.browser.cdp.ManagedChromiumRuntime
import com.mine.mio.core.browser.cdp.ManagedChromiumState
import com.mine.mio.core.model.HostPlatform
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class ManagedChromiumAndRouterTest {

    @TempDir
    lateinit var tempDir: File

    @Test
    fun `explicit binary takes highest priority`() = runBlocking {
        val fakeBin = File(tempDir, "custom-chrome.exe").apply { writeText("bin") }
        val rt = ManagedChromiumRuntime(
            runtimeDir = File(tempDir, "runtime"),
            platform = HostPlatform.WINDOWS,
            explicitBinary = fakeBin.absolutePath,
            autoProvision = false,
            envProvider = { emptyMap() },
        )
        assertEquals(fakeBin.absolutePath, rt.ensureReady())
        assertEquals(ManagedChromiumState.Phase.READY, rt.state.value.phase)
    }

    @Test
    fun `auto provision downloads headless shell with mirror fallback and extracts cleanly`() = runBlocking {
        val attemptedUrls = mutableListOf<String>()
        val rt = ManagedChromiumRuntime(
            runtimeDir = File(tempDir, "runtime"),
            platform = HostPlatform.WINDOWS,
            arch = "amd64",
            autoProvision = true,
            mirrors = listOf("https://mirror-bad.invalid", "https://mirror-ok.test"),
            envProvider = { emptyMap() },
            downloader = { url, dest ->
                attemptedUrls += url
                if (url.contains("mirror-bad")) error("connection reset")
                ZipOutputStream(FileOutputStream(dest)).use { zos ->
                    zos.putNextEntry(ZipEntry("chrome-headless-shell-win64/chrome-headless-shell.exe"))
                    zos.write("fake-exe".toByteArray())
                    zos.closeEntry()
                }
            },
        )
        val bin = rt.ensureReady()
        assertEquals(2, attemptedUrls.size)
        assertTrue(File(bin).isFile)
        assertTrue(ManagedChromiumRuntime.isHeadlessShellBinary(bin))
        assertEquals(ManagedChromiumState.Phase.READY, rt.state.value.phase)
    }

    @Test
    fun `autoProvision=false fails with readable message when no browser exists`() {
        val rt = ManagedChromiumRuntime(
            runtimeDir = File(tempDir, "runtime"),
            platform = HostPlatform.LINUX,
            arch = "amd64",
            autoProvision = false,
            envProvider = { mapOf("PATH" to File(tempDir, "empty").absolutePath) },
        )
        val ex = assertThrows(IllegalStateException::class.java) {
            runBlocking { rt.ensureReady() }
        }
        assertTrue(ex.message.orEmpty().contains("--browser-bin"))
    }

    @Test
    fun `launch args omit --headless=new for chrome-headless-shell and add Linux sandbox flags`() {
        val shellArgs = CdpBrowserProcessManager.buildLaunchArgs(
            "/opt/chrome-headless-shell", File(tempDir, "p"), HostPlatform.LINUX,
        )
        assertFalse("--headless=new" in shellArgs)
        assertTrue("--no-sandbox" in shellArgs)

        val chromeArgs = CdpBrowserProcessManager.buildLaunchArgs(
            "C:\\Edge\\msedge.exe", File(tempDir, "p"), HostPlatform.WINDOWS,
        )
        assertTrue("--headless=new" in chromeArgs)
        assertFalse("--no-sandbox" in chromeArgs)
    }

    @Test
    fun `diagnoseLaunchFailure surfaces missing Linux shared library`() {
        val msg = ManagedChromiumRuntime.diagnoseLaunchFailure(
            "chrome-headless-shell: error while loading shared libraries: libnss3.so: cannot open shared object file",
        )
        assertTrue(msg.contains("libnss3.so"))
    }

    @Test
    fun `BrowserScriptBundle loads all three shared scripts plus CDP shim`() {
        val core = BrowserScriptBundle.loadCoreScript()
        assertTrue(core.contains("browserFrameTree"))
        assertTrue(core.contains("mineBrowserContent"))
        assertTrue(core.contains("globalThis.mineBrowser"))
        val cdp = BrowserScriptBundle.loadCdpScript()
        assertTrue(cdp.contains("__mioCdpSend"))
        assertTrue(cdp.contains("__mioCdpRecv"))
    }

    @Test
    fun `CDP key resolver and screenshot downscale with coordinate grid work on pure JVM`() = runBlocking {
        assertNotNull(CdpInputDispatcher.resolveKey("Enter"))
        assertNotNull(CdpInputDispatcher.resolveKey("Escape"))
        assertNull(CdpInputDispatcher.resolveKey("NotAKey"))

        val src = BufferedImage(2560, 1440, BufferedImage.TYPE_INT_RGB).apply {
            createGraphics().apply { color = Color.BLUE; fillRect(0, 0, width, height); dispose() }
        }
        val baos = ByteArrayOutputStream()
        ImageIO.write(src, "jpg", baos)
        val b64 = Base64.getEncoder().encodeToString(baos.toByteArray())

        val shot = CdpScreenshotProcessor.saveFromBase64(
            base64Data = b64,
            shotDir = File(tempDir, "shots"),
            viewportWidth = 1280,
            viewportHeight = 800,
            grid = true,
            quality = 80,
        )
        assertNotNull(shot)
        assertTrue(shot!!.file.isFile && shot.file.length() > 0)
        val decoded = ImageIO.read(shot.file)
        assertEquals(1280, decoded.width)
        assertEquals(720, decoded.height)
    }
}
