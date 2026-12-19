package com.mine.mio.core.repository

import com.mine.mio.core.domain.repository.AttachmentRepository
import com.mine.mio.core.model.NODE_FILE_READ_MAX_BYTES
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class NodeFileRepositorySecurityTest {

    @TempDir
    lateinit var tempDir: File

    @Test
    fun `allows normal files inside managed roots, clamps maxBytes, and blocks UNC, ADS, junctions, and internal secrets`() = runBlocking {
        val filesDir = File(tempDir, "files").apply { mkdirs() }
        val uploadDir = File(filesDir, AttachmentRepository.UploadDirName).apply { mkdirs() }
        val mediaDir = File(uploadDir, "media").apply { mkdirs() }
        val outsideDir = File(tempDir, "outside-secret").apply { mkdirs() }

        val validText = File(uploadDir, "notes.txt").apply { writeText("0123456789abcdef") }
        val outsideSecret = File(outsideDir, "secret.txt").apply { writeText("HOST_SECRET") }

        val deniedFiles = listOf(
            File(mediaDir, "r2_settings.json").apply { writeText("""{"secret":"R2"}""") },
            File(mediaDir, "index.json").apply { writeText("""{}""") },
            File(filesDir, "mio.db").apply { writeText("DB") },
            File(filesDir, "mio.db-wal").apply { writeText("WAL") },
            File(uploadDir, "private.key").apply { writeText("KEY") },
            File(uploadDir, "master.key.dpapi").apply { writeText("DPAPI") },
            File(uploadDir, ".env").apply { writeText("TOKEN=1") },
            File(uploadDir, ".env.production").apply { writeText("TOKEN=2") },
            File(uploadDir, "scratch.tmp").apply { writeText("TMP") },
            File(uploadDir, "state.json").apply { writeText("{}") },
            File(uploadDir, "media-credentials.json").apply { writeText("{}") },
        )

        val repo = NodeFileRepositoryImpl(
            filesDir = filesDir,
            allowedRootsProvider = { listOf(filesDir) },
        )

        // Positive: normal text file inside upload/ succeeds across stat/readText/openLocalCopy
        assertNotNull(repo.stat(validText.absolutePath))
        assertNotNull(repo.openLocalCopy(validText.absolutePath))
        val full = repo.readText(validText.absolutePath, Int.MAX_VALUE)
        assertNotNull(full)
        assertEquals("0123456789abcdef", full!!.text)

        // maxBytes <= 0 falls back to default NODE_FILE_READ_MAX_BYTES (Rule #4), explicit positive clamps to max
        val zeroCap = repo.readText(validText.absolutePath, 0)
        assertNotNull(zeroCap)
        assertEquals("0123456789abcdef", zeroCap!!.text)
        assertFalse(zeroCap.truncated)

        val negCap = repo.readText(validText.absolutePath, -5)
        assertNotNull(negCap)
        assertEquals("0123456789abcdef", negCap!!.text)
        assertFalse(negCap.truncated)

        val smallPos = repo.readText(validText.absolutePath, 4)
        assertNotNull(smallPos)
        assertEquals("0123", smallPos!!.text)
        assertTrue(smallPos.truncated)

        val oversizedFile = File(uploadDir, "big.txt").apply {
            outputStream().use { out ->
                val chunk = ByteArray(64 * 1024) { 'A'.code.toByte() }
                var remaining = NODE_FILE_READ_MAX_BYTES + 4096
                while (remaining > 0) {
                    val n = minOf(chunk.size, remaining)
                    out.write(chunk, 0, n)
                    remaining -= n
                }
            }
        }
        val capped = repo.readText(oversizedFile.absolutePath, Int.MAX_VALUE)
        assertNotNull(capped)
        assertEquals(NODE_FILE_READ_MAX_BYTES, capped!!.text.length)
        assertTrue(capped.truncated)

        // Negative: outside file, denied internal files, UNC/mixed-slash/authority/device, and NTFS ADS
        for (denied in deniedFiles) {
            assertNull(repo.stat(denied.absolutePath), "stat must deny ${denied.name}")
            assertNull(repo.readText(denied.absolutePath, 1024), "readText must deny ${denied.name}")
            assertNull(repo.openLocalCopy(denied.absolutePath), "openLocalCopy must deny ${denied.name}")
        }
        for (bad in listOf(
            outsideSecret.absolutePath,
            outsideSecret.toURI().toString(),
            """\\attacker\share\a.txt""",
            "//attacker/share/a.txt",
            """\/attacker\share\a.txt""",
            """/\attacker\share\a.txt""",
            """\\?\C:\Windows\win.ini""",
            """\\.\PhysicalDrive0""",
            "file://attacker/share/a.txt",
            "file:////attacker/share/a.txt",
            "${validText.absolutePath}:Zone.Identifier",
            "${validText.toURI()}:Zone.Identifier",
        )) {
            assertNull(repo.stat(bad), "stat must reject $bad")
            assertNull(repo.readText(bad, 1024), "readText must reject $bad")
            assertNull(repo.openLocalCopy(bad), "openLocalCopy must reject $bad")
        }

        // Negative: symlink / Windows NTFS directory junction escaping managed root must be rejected via toRealPath()
        val escapeLink = File(uploadDir, "escape_dir")
        val linkCreated = try {
            if (System.getProperty("os.name").orEmpty().lowercase().contains("win")) {
                ProcessBuilder("cmd", "/c", "mklink", "/J", escapeLink.absolutePath, outsideDir.absolutePath)
                    .redirectErrorStream(true).start().waitFor() == 0
            } else {
                Files.createSymbolicLink(escapeLink.toPath(), outsideDir.toPath())
                true
            }
        } catch (_: Exception) {
            false
        }
        assertTrue(linkCreated, "Expected symlink or NTFS junction creation to succeed")
        try {
            val escapedTarget = File(escapeLink, "secret.txt").absolutePath
            assertNull(repo.stat(escapedTarget), "Junction escape must be rejected by stat")
            assertNull(repo.readText(escapedTarget, 1024), "Junction escape must be rejected by readText")
            assertNull(repo.openLocalCopy(escapedTarget), "Junction escape must be rejected by openLocalCopy")
        } finally {
            escapeLink.delete()
        }
    }
}
