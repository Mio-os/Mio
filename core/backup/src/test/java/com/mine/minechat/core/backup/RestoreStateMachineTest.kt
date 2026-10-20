package com.mine.minechat.core.backup

import com.mine.minechat.core.domain.repository.DataBackupException
import com.mine.minechat.core.model.RestorePhase
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files

class RestoreStateMachineTest {

    private lateinit var root: File
    private lateinit var paths: BackupPaths
    private lateinit var staging: File

    @BeforeEach
    fun setUp() {
        root = Files.createTempDirectory("restore-test").toFile()
        val filesDir = File(root, "files").also { it.mkdirs() }
        val dbDir = File(root, "databases").also { it.mkdirs() }
        val prefsDir = File(root, "shared_prefs").also { it.mkdirs() }
        paths = BackupPaths(filesDir, dbDir, prefsDir)
        staging = File(root, "staging").also { it.mkdirs() }
        BackupPaths.DB_NAMES.forEach { name ->
            File(dbDir, name).writeText("old-$name")
            File(staging, "db/$name").also { it.parentFile?.mkdirs() }.writeText("new-$name")
        }
        File(filesDir, "datastore/old.preferences_pb").also { it.parentFile?.mkdirs() }.writeText("old-ds")
        File(staging, "datastore/new.preferences_pb").also { it.parentFile?.mkdirs() }.writeText("new-ds")
        File(prefsDir, "old.xml").writeText("old-prefs")
        File(staging, "shared_prefs/new.xml").also { it.parentFile?.mkdirs() }.writeText("new-prefs")
        File(filesDir, "upload/old.bin").also { it.parentFile?.mkdirs() }.writeText("old-upload")
        File(staging, "files/upload/new.bin").also { it.parentFile?.mkdirs() }.writeText("new-upload")
    }

    @AfterEach
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun applyReplacesEverythingAndCommits() {
        val result = RestoreStateMachine(paths).apply(staging)
        assertEquals(RestorePhase.COMMITTED, result.phase)
        assertEquals("new-minechat.db", paths.database(BackupPaths.MAIN_DB).readText())
        assertEquals("new-ds", File(paths.datastoreDir, "new.preferences_pb").readText())
        assertEquals("new-prefs", File(paths.sharedPrefsDir, "new.xml").readText())
        assertEquals("new-upload", File(paths.mediaDirs.getValue("upload"), "new.bin").readText())
        assertEquals(RestorePhase.COMMITTED, RestoreFiles.readState(paths)!!.phase)
    }

    @Test
    fun rollbackRestoresOldState() {
        RestoreStateMachine(paths).apply(staging)
        val report = RestoreStateMachine(paths).rollback()
        assertEquals("rolled_back", report.status)
        assertEquals("old-minechat.db", paths.database(BackupPaths.MAIN_DB).readText())
        assertEquals("old-ds", File(paths.datastoreDir, "old.preferences_pb").readText())
        assertEquals("old-prefs", File(paths.sharedPrefsDir, "old.xml").readText())
        assertEquals("old-upload", File(paths.mediaDirs.getValue("upload"), "old.bin").readText())
        assertFalse(paths.rollbackRoot.exists())
        assertEquals(null, RestoreFiles.readState(paths))
    }

    @Test
    fun secondApplyRejectedWhileStatePending() {
        RestoreStateMachine(paths).apply(staging)
        assertThrows(DataBackupException::class.java) {
            RestoreStateMachine(paths).apply(staging)
        }
    }

    @Test
    fun cleanupCommittedDropsRollbackButKeepsNewState() {
        RestoreStateMachine(paths).apply(staging)
        val report = RestoreStateMachine(paths).cleanupCommitted()
        assertEquals("success", report.status)
        assertEquals("new-minechat.db", paths.database(BackupPaths.MAIN_DB).readText())
        assertFalse(paths.rollbackRoot.exists())
        assertEquals(null, RestoreFiles.readState(paths))
    }

    @Test
    fun cleanupPreparedLeavesDataUntouched() {
        RestoreFiles.writeState(
            paths,
            RestoreState(
                phase = RestorePhase.PREPARED,
                ts = 1,
                stagingDir = staging.absolutePath,
                rollbackDir = File(root, "rollback").absolutePath,
                journalPath = paths.journalFile.absolutePath,
                reportPath = paths.lastReportFile.absolutePath,
            ),
        )
        val report = RestoreStateMachine(paths).cleanupPrepared()
        assertEquals("aborted", report.status)
        assertEquals("old-minechat.db", paths.database(BackupPaths.MAIN_DB).readText())
        assertTrue(!staging.exists())
    }
}