package com.mine.mio.core.backup

import com.mine.mio.core.domain.repository.DataBackupException
import com.mine.mio.core.model.BackupDatabaseInfo
import com.mine.mio.core.model.BackupSection
import com.mine.mio.core.model.DATA_BACKUP_FORMAT_VERSION
import com.mine.mio.core.model.DataBackupManifest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class ZipGuardTest {

    private lateinit var root: File
    private lateinit var staging: File
    private val json = Json { encodeDefaults = true }

    @BeforeEach
    fun setUp() {
        root = Files.createTempDirectory("zipguard-test").toFile()
        staging = File(root, "staging").also { it.mkdirs() }
        File(staging, "db").mkdirs()
        File(staging, "db/mio.db").writeBytes(ByteArray(256) { it.toByte() })
        File(staging, "datastore").mkdirs()
        File(staging, "datastore/settings.preferences_pb").writeBytes("settings".toByteArray())
        File(staging, "datastore/advanced_image_profiles.preferences_pb").writeBytes(byteArrayOf(0, 1, -1))
        File(staging, "files/upload").mkdirs()
        File(staging, "files/upload/a.bin").writeBytes("attachment".toByteArray())
    }

    @AfterEach
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun validBackupExtractsAndVerifiesHashes() {
        val manifest = manifest()
        val bytes = writeZip(manifest)
        val zip = ZipInputStream(ByteArrayInputStream(bytes))
        val read = BackupZip.readManifest(zip)
        val out = File(root, "out").also { it.mkdirs() }
        val extracted = ZipGuard.extract(zip, out, read)
        assertEquals(1, extracted.sections.first { it.name == "db" }.fileCount)
        assertEquals(256, File(out, "db/mio.db").length())
        assertTrue(File(out, "datastore/advanced_image_profiles.preferences_pb").readBytes().contentEquals(byteArrayOf(0, 1, -1)))
        assertEquals("settings", File(out, "datastore/settings.preferences_pb").readText())
        assertEquals("attachment", File(out, "files/upload/a.bin").readText())
    }

    @Test fun videoWorkAndExtraMediaSectionsRoundTrip() {
        val id = java.util.UUID.randomUUID().toString()
        val videoName = "files/videos/works/$id.mp4"
        staging.resolve(videoName).apply { parentFile!!.mkdirs(); writeBytes(byteArrayOf(1, 2, 3)) }
        staging.resolve("files/part_blobs/p1.txt").apply { parentFile!!.mkdirs(); writeText("blob") }
        staging.resolve("files/comfy-workflows/wf.json").apply { parentFile!!.mkdirs(); writeText("{}") }
        staging.resolve("files/comfy-image-jobs/j1.json").apply { parentFile!!.mkdirs(); writeText("{}") }
        staging.resolve("files/workspace-avatars/ws.png").apply { parentFile!!.mkdirs(); writeBytes(byteArrayOf(9, 8)) }
        staging.resolve("files/pet_packs/pet1/meta.json").apply { parentFile!!.mkdirs(); writeText("{}") }
        val usageDb = staging.resolve("db/usage.db").apply { writeText("fixture") }
        val current = manifest().let {
            it.copy(databases = it.databases + BackupDatabaseInfo("usage.db", 1, "usage", usageDb.length(), BackupZip.sha256(usageDb)))
        }
        val dest = root.resolve("current")
        ZipInputStream(ByteArrayInputStream(writeZip(current))).use {
            val header = BackupZip.readManifest(it)
            ZipGuard.extract(it, dest, header)
        }
        assertTrue(dest.resolve(videoName).readBytes().contentEquals(byteArrayOf(1, 2, 3)))
        assertEquals("blob", dest.resolve("files/part_blobs/p1.txt").readText())
        assertEquals("{}", dest.resolve("files/comfy-workflows/wf.json").readText())
        assertEquals("{}", dest.resolve("files/comfy-image-jobs/j1.json").readText())
        assertTrue(dest.resolve("files/workspace-avatars/ws.png").readBytes().contentEquals(byteArrayOf(9, 8)))
        assertEquals("{}", dest.resolve("files/pet_packs/pet1/meta.json").readText())
        assertEquals("fixture", dest.resolve("db/usage.db").readText())
    }

    @Test
    fun nonZipInputRejectedClearly() {
        val error = assertFails {
            ZipInputStream(ByteArrayInputStream("not-a-zip".toByteArray())).use {
                BackupZip.readManifest(it)
            }
        }
        assertTrue(error.message!!.contains("ZIP"))
    }

    @Test
    fun pathTraversalRejected() {
        val bytes = zipOf(
            entry("manifest.json", json.encodeToString(manifest()).toByteArray()),
            entry("../evil", byteArrayOf(1)),
        )
        val zip = ZipInputStream(ByteArrayInputStream(bytes))
        val read = BackupZip.readManifest(zip)
        val error = assertFails {
            ZipGuard.extract(zip, File(root, "out"), read)
        }
        assertTrue(error.message!!.contains("非法路径"))
    }

    @Test
    fun duplicateEntryRejected() {
        val bytes = zipOf(
            entry("manifest.json", json.encodeToString(manifest()).toByteArray()),
            entry("db/mio.db", ByteArray(256) { it.toByte() }),
            entry("db\\mio.db", ByteArray(256) { it.toByte() }),
        )
        val zip = ZipInputStream(ByteArrayInputStream(bytes))
        val read = BackupZip.readManifest(zip)
        val error = assertFails { ZipGuard.extract(zip, File(root, "out"), read) }
        assertTrue(error.message!!.contains("重复条目"))
    }

    @Test
    fun sectionHashMismatchRejected() {
        val wrong = manifest().copy(
            sections = manifest().sections.map {
                if (it.name == "db") it.copy(sha256 = "00") else it
            },
        )
        val bytes = writeZip(wrong)
        val zip = ZipInputStream(ByteArrayInputStream(bytes))
        val read = BackupZip.readManifest(zip)
        val error = assertFails { ZipGuard.extract(zip, File(root, "out"), read) }
        assertTrue(error.message!!.contains("段校验失败"))
    }

    @Test
    fun databaseHashMismatchRejected() {
        val wrongDb = manifest().databases.map { it.copy(sha256 = "00") }
        val wrong = manifest().copy(databases = wrongDb)
        val bytes = writeZip(wrong)
        val zip = ZipInputStream(ByteArrayInputStream(bytes))
        val read = BackupZip.readManifest(zip)
        val error = assertFails { ZipGuard.extract(zip, File(root, "out"), read) }
        assertTrue(error.message!!.contains("数据库校验失败"))
    }

    private fun manifest(): DataBackupManifest {
        val sections = ZipGuard.SECTIONS.map { section ->
            val files = filesOf(File(staging, section))
            BackupSection(
                name = section,
                fileCount = files.size,
                bytes = files.sumOf { it.length() },
                sha256 = SectionHasher.hash(files, staging),
            )
        }
        val db = File(staging, "db/mio.db")
        return DataBackupManifest(
            formatVersion = DATA_BACKUP_FORMAT_VERSION,
            filesDir = "/data/user/0/com.mine.mio/files",
            databases = listOf(
                BackupDatabaseInfo(
                    name = "mio.db",
                    schemaVersion = 32,
                    identityHash = "identity",
                    bytes = db.length(),
                    sha256 = BackupZip.sha256(db),
                ),
            ),
            sections = sections,
        )
    }

    private fun filesOf(dir: File): List<File> =
        if (!dir.isDirectory) emptyList() else dir.walkTopDown().filter { it.isFile }.toList()

    private fun writeZip(manifest: DataBackupManifest): ByteArray {
        val out = ByteArrayOutputStream()
        BackupZip.write(staging, manifest, out)
        return out.toByteArray()
    }

    private fun entry(name: String, bytes: ByteArray): Pair<String, ByteArray> = name to bytes

    private fun zipOf(vararg entries: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            entries.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun assertFails(block: () -> Unit): DataBackupException {
        try {
            block()
        } catch (e: DataBackupException) {
            return e
        }
        throw AssertionError("Expected DataBackupException")
    }
}
