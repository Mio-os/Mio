package com.mine.mio.core.backup

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.mine.mio.core.database.db.MioDatabase
import com.mine.mio.core.database.db.UsageDatabase
import com.mine.mio.core.domain.repository.DataBackupException
import com.mine.mio.core.knowledge.db.KnowledgeDatabase
import com.mine.mio.core.memory.db.MemoryDatabase
import com.mine.mio.core.model.BackupDatabaseInfo
import com.mine.mio.core.model.BackupSection
import com.mine.mio.core.model.DATA_BACKUP_FORMAT_VERSION
import com.mine.mio.core.model.DataBackupManifest
import com.mine.mio.core.model.DataBackupResult
import com.mine.mio.core.model.RestorePhase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Random
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BackupSecurityAndCrossKernelTest {

    private val json = Json { encodeDefaults = true }

    @Test
    fun `streaming zip bomb with unknown entry size is rejected live mid-stream`(@TempDir root: File) {
        val dbBytes = ByteArray(128) { it.toByte() }
        val dbFile = File(root, "mio.db").apply { writeBytes(dbBytes) }
        val manifest = DataBackupManifest(
            formatVersion = DATA_BACKUP_FORMAT_VERSION,
            filesDir = root.absolutePath,
            databases = listOf(BackupDatabaseInfo("mio.db", 1, "", dbFile.length(), BackupZip.sha256(dbFile))),
            sections = listOf(
                BackupSection("db", 1, dbFile.length(), SectionHasher.hashEntries(listOf("db/mio.db" to dbFile))),
            ),
        )

        // Streaming ZipOutputStream writes DEFLATED entries with data descriptor (entry.size == -1, compressedSize == -1)
        val zipBytes = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zip ->
                zip.putNextEntry(ZipEntry(BackupZip.MANIFEST))
                zip.write(json.encodeToString(manifest).toByteArray())
                zip.closeEntry()

                zip.putNextEntry(ZipEntry("db/mio.db"))
                zip.write(dbBytes)
                zip.closeEntry()

                // 12 MiB zeros deflate to ~12 KiB (~1000:1 > MAX_COMPRESSION_RATIO=200)
                zip.putNextEntry(ZipEntry("files/upload/bomb.bin"))
                val zeros = ByteArray(64 * 1024)
                repeat(192) { zip.write(zeros) }
                zip.closeEntry()
            }
        }.toByteArray()

        val staging = File(root, "staging")
        val ex = assertThrows(DataBackupException::class.java) {
            CountingZipInputStream(ByteArrayInputStream(zipBytes)).use { zip ->
                val parsed = BackupZip.readManifest(zip)
                ZipGuard.extract(zip, staging, parsed)
            }
        }
        assertTrue(ex.message.orEmpty().contains("压缩比异常"), "unexpected error: ${ex.message}")
        assertFalse(File(staging, "files/upload/bomb.bin").exists(), "partial zip-bomb artifact must be deleted")
    }

    @Test
    fun `streaming entry over 10 MiB with normal compression ratio succeeds`(@TempDir root: File) {
        val src = File(root, "src").apply { mkdirs() }
        val dbFile = File(src, "db/mio.db").apply { parentFile!!.mkdirs(); writeBytes(ByteArray(64) { 1 }) }
        val payload = ByteArray(11 * 1024 * 1024)
        Random(42L).nextBytes(payload) // incompressible (~1:1 ratio)
        val uploadFile = File(src, "files/upload/random.bin").apply { parentFile!!.mkdirs(); writeBytes(payload) }

        val manifest = DataBackupManifest(
            formatVersion = DATA_BACKUP_FORMAT_VERSION,
            filesDir = root.absolutePath,
            databases = listOf(BackupDatabaseInfo("mio.db", 1, "", dbFile.length(), BackupZip.sha256(dbFile))),
            sections = listOf(
                BackupSection("db", 1, dbFile.length(), SectionHasher.hashEntries(listOf("db/mio.db" to dbFile))),
                BackupSection("files/upload", 1, uploadFile.length(), SectionHasher.hashEntries(listOf("files/upload/random.bin" to uploadFile))),
            ),
        )
        val outBytes = ByteArrayOutputStream().also { BackupZip.write(src, manifest, it) }.toByteArray()
        val staging = File(root, "staging")
        CountingZipInputStream(ByteArrayInputStream(outBytes)).use { zip ->
            val parsed = BackupZip.readManifest(zip)
            val extracted = ZipGuard.extract(zip, staging, parsed)
            assertEquals(payload.size.toLong(), File(staging, "files/upload/random.bin").length())
            assertTrue(extracted.totalBytes > ZipGuard.RATIO_CHECK_MIN_BYTES)
        }
    }

    @Test
    fun `standard zip directory entries are accepted while illegal directories are rejected`(@TempDir root: File) {
        val dbFile = File(root, "mio.db").apply { writeBytes(ByteArray(64) { 7 }) }
        val uploadFile = File(root, "a.txt").apply { writeText("hello") }
        val manifest = DataBackupManifest(
            formatVersion = DATA_BACKUP_FORMAT_VERSION,
            filesDir = root.absolutePath,
            databases = listOf(BackupDatabaseInfo("mio.db", 1, "", dbFile.length(), BackupZip.sha256(dbFile))),
            sections = listOf(
                BackupSection("db", 1, dbFile.length(), SectionHasher.hashEntries(listOf("db/mio.db" to dbFile))),
                BackupSection("files/upload", 1, uploadFile.length(), SectionHasher.hashEntries(listOf("files/upload/nested/a.txt" to uploadFile))),
            ),
        )

        val validWithDirs = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zip ->
                zip.putNextEntry(ZipEntry(BackupZip.MANIFEST))
                zip.write(json.encodeToString(manifest).toByteArray())
                zip.closeEntry()

                for (dir in listOf("db/", "datastore/", "shared_prefs/", "files/", "files/upload/", "files/upload/nested/", "files/videos/", "files/videos/works/")) {
                    zip.putNextEntry(ZipEntry(dir))
                    zip.closeEntry()
                }
                zip.putNextEntry(ZipEntry("db/mio.db"))
                zip.write(dbFile.readBytes())
                zip.closeEntry()
                zip.putNextEntry(ZipEntry("files/upload/nested/a.txt"))
                zip.write(uploadFile.readBytes())
                zip.closeEntry()
            }
        }.toByteArray()

        val staging = File(root, "staging-valid")
        CountingZipInputStream(ByteArrayInputStream(validWithDirs)).use { zip ->
            val parsed = BackupZip.readManifest(zip)
            val extracted = ZipGuard.extract(zip, staging, parsed)
            assertEquals(1, extracted.dbFiles.size)
            assertEquals("hello", File(staging, "files/upload/nested/a.txt").readText())
        }

        // Negative cases: traversal, double-slash, nested flat dir, unknown dir
        for (badDir in listOf("../evil/", "db//", "db/sub/", "datastore/sub/", "files/unknown/", "outside/")) {
            val badZip = ByteArrayOutputStream().apply {
                ZipOutputStream(this).use { zip ->
                    zip.putNextEntry(ZipEntry(BackupZip.MANIFEST))
                    zip.write(json.encodeToString(manifest).toByteArray())
                    zip.closeEntry()
                    zip.putNextEntry(ZipEntry(badDir))
                    zip.closeEntry()
                }
            }.toByteArray()
            assertThrows(DataBackupException::class.java, {
                CountingZipInputStream(ByteArrayInputStream(badZip)).use { zip ->
                    val parsed = BackupZip.readManifest(zip)
                    ZipGuard.extract(zip, File(root, "staging-bad-${badDir.hashCode()}"), parsed)
                }
            }, "expected illegal directory '$badDir' to be rejected")
        }
    }

    @Test
    fun `rust 3-db manifest with databases section and empty identityHash restores cleanly without usage db`(@TempDir root: File) = runBlocking {
        val filesDir = File(root, "live/files").apply { mkdirs() }
        val dbDir = File(root, "live/databases").apply { mkdirs() }
        val prefsDir = File(root, "live/shared_prefs").apply { mkdirs() }
        val paths = BackupPaths(filesDir, dbDir, prefsDir)

        val mainDb = Room.databaseBuilder<MioDatabase>(name = paths.database(BackupPaths.MAIN_DB).absolutePath)
            .setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO).build()
        val memoryDb = Room.databaseBuilder<MemoryDatabase>(name = paths.database(BackupPaths.MEMORY_DB).absolutePath)
            .setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO).build()
        val knowledgeDb = Room.databaseBuilder<KnowledgeDatabase>(name = paths.database(BackupPaths.KNOWLEDGE_DB).absolutePath)
            .setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO).build()
        val usageDb = Room.databaseBuilder<UsageDatabase>(name = paths.database(BackupPaths.USAGE_DB).absolutePath)
            .setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO).build()
        try {
            // Ensure Room initializes schema & user_version on all 4 live DBs
            val (mainVer, _) = DbSnapshot.readVersionAndIdentity(mainDb)
            val (memVer, _) = DbSnapshot.readVersionAndIdentity(memoryDb)
            val (knowVer, _) = DbSnapshot.readVersionAndIdentity(knowledgeDb)
            val (usageVer, usageIdentity) = DbSnapshot.readVersionAndIdentity(usageDb)

            // Build 3 Rust-style SQLite DB files (NO room_master_table, empty identityHash, NO usage.db)
            val rustSrc = File(root, "rust-src").apply { mkdirs() }
            val rustDbs = listOf(
                BackupPaths.MAIN_DB to mainVer,
                BackupPaths.MEMORY_DB to memVer,
                BackupPaths.KNOWLEDGE_DB to knowVer,
            ).map { (name, ver) ->
                val file = File(rustSrc, name)
                createPlainSqliteDb(file, ver, marker = "rust-$name")
                // Positive DbSnapshot.verify with empty expectedIdentity; negative with non-empty expectedIdentity
                DbSnapshot.verify(file, ver, expectedIdentity = "")
                assertThrows(Exception::class.java) { DbSnapshot.verify(file, ver, expectedIdentity = "non-empty-hash") }
                Triple(name, ver, file)
            }

            // Package using Rust section name "databases" + entries "databases/<name>" + directory entry "databases/"
            val dbSectionEntries = rustDbs.map { (name, _, file) -> "databases/$name" to file }
            val rustManifest = DataBackupManifest(
                formatVersion = DATA_BACKUP_FORMAT_VERSION,
                filesDir = "/rust/data",
                databases = rustDbs.map { (name, ver, file) ->
                    BackupDatabaseInfo(name, ver, identityHash = "", bytes = file.length(), sha256 = BackupZip.sha256(file))
                },
                sections = listOf(
                    BackupSection(
                        name = "databases",
                        fileCount = rustDbs.size,
                        bytes = rustDbs.sumOf { it.third.length() },
                        sha256 = SectionHasher.hashEntries(dbSectionEntries),
                    ),
                ),
            )
            val rustZipBytes = ByteArrayOutputStream().apply {
                ZipOutputStream(this).use { zip ->
                    zip.putNextEntry(ZipEntry(BackupZip.MANIFEST))
                    zip.write(json.encodeToString(rustManifest).toByteArray())
                    zip.closeEntry()
                    zip.putNextEntry(ZipEntry("databases/"))
                    zip.closeEntry()
                    for ((name, _, file) in rustDbs) {
                        zip.putNextEntry(ZipEntry("databases/$name"))
                        zip.write(file.readBytes())
                        zip.closeEntry()
                    }
                }
            }.toByteArray()

            val taker = SnapshotTaker(BackupHostInfo(), paths, mainDb, memoryDb, knowledgeDb, usageDb)
            val repo = DataBackupRepositoryImpl(paths, mainDb, memoryDb, knowledgeDb, usageDb, taker)

            // Negative pre-close validation check: manifest missing core DBs fails BEFORE closing live DBs
            val incompleteManifest = rustManifest.copy(databases = rustManifest.databases.take(1))
            val incompleteZip = ByteArrayOutputStream().apply {
                ZipOutputStream(this).use { zip ->
                    zip.putNextEntry(ZipEntry(BackupZip.MANIFEST))
                    zip.write(json.encodeToString(incompleteManifest).toByteArray())
                    zip.closeEntry()
                }
            }.toByteArray()
            assertThrows(DataBackupException::class.java) {
                runBlocking { repo.importFrom(ByteArrayInputStream(incompleteZip)) {} }
            }
            // Live DBs must still be open and readable after pre-close rejection
            assertEquals(mainVer, DbSnapshot.readVersionAndIdentity(mainDb).first)

            // Positive 3-DB Rust restore succeeds cleanly and leaves live usage.db intact
            val result = repo.importFrom(ByteArrayInputStream(rustZipBytes)) {}
            assertTrue(result is DataBackupResult.NeedsRestart, "expected NeedsRestart, got $result")
            assertEquals(RestorePhase.COMMITTED, RestoreFiles.readState(paths)?.phase)
            assertEquals("rust-mio.db", readMarker(paths.database(BackupPaths.MAIN_DB)))
            assertEquals("rust-memory.db", readMarker(paths.database(BackupPaths.MEMORY_DB)))
            assertEquals("rust-knowledge.db", readMarker(paths.database(BackupPaths.KNOWLEDGE_DB)))
            assertTrue(paths.database(BackupPaths.USAGE_DB).isFile)
            DbSnapshot.verify(paths.database(BackupPaths.USAGE_DB), usageVer, usageIdentity)
        } finally {
            runCatching { usageDb.close() }
            runCatching { knowledgeDb.close() }
            runCatching { memoryDb.close() }
            runCatching { mainDb.close() }
        }
    }

    @Test
    fun `restore state machine validates required databases before touching targets`(@TempDir root: File) {
        val paths = BackupPaths(
            File(root, "files").apply { mkdirs() },
            File(root, "databases").apply { mkdirs() },
            File(root, "shared_prefs").apply { mkdirs() },
        )
        val staging = File(root, "staging").apply { mkdirs() }
        File(staging, "db/mio.db").apply { parentFile!!.mkdirs(); writeText("new-mio") }

        val machine = RestoreStateMachine(paths)
        val ex = assertThrows(DataBackupException::class.java) {
            machine.validateStaging(staging, setOf(BackupPaths.MAIN_DB, BackupPaths.MEMORY_DB))
        }
        assertTrue(ex.message.orEmpty().contains("memory.db"))
        assertEquals(null, RestoreFiles.readState(paths))
    }

    private fun createPlainSqliteDb(file: File, userVersion: Int, marker: String) {
        val conn = BundledSQLiteDriver().open(file.path)
        try {
            conn.execSQL("PRAGMA journal_mode=DELETE")
            conn.execSQL("PRAGMA user_version = $userVersion")
            conn.execSQL("CREATE TABLE marker(v TEXT NOT NULL)")
            conn.prepare("INSERT INTO marker(v) VALUES (?)").use { stmt ->
                stmt.bindText(1, marker)
                stmt.step()
            }
        } finally {
            conn.close()
            File("${file.path}-wal").delete()
            File("${file.path}-shm").delete()
        }
    }

    private fun readMarker(file: File): String {
        val conn = BundledSQLiteDriver().open(file.path)
        return try {
            conn.prepare("SELECT v FROM marker LIMIT 1").use { stmt ->
                check(stmt.step())
                stmt.getText(0)
            }
        } finally {
            conn.close()
            File("${file.path}-wal").delete()
            File("${file.path}-shm").delete()
        }
    }
}
