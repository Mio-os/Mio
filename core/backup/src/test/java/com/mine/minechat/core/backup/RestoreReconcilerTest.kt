package com.mine.minechat.core.backup

import com.mine.minechat.core.model.RestorePhase
import com.mine.minechat.core.model.RestoreReport
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files

class RestoreReconcilerTest {

    private lateinit var root: File
    private lateinit var paths: BackupPaths

    @BeforeEach
    fun setUp() {
        root = Files.createTempDirectory("reconcile-test").toFile()
        val filesDir = File(root, "files").also { it.mkdirs() }
        val dbDir = File(root, "databases").also { it.mkdirs() }
        val prefsDir = File(root, "shared_prefs").also { it.mkdirs() }
        paths = BackupPaths(filesDir, dbDir, prefsDir)
    }

    @AfterEach
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun committedCleanupDropsSuccessReport() {
        RestoreFiles.writeState(
            paths,
            RestoreState(
                phase = RestorePhase.COMMITTED,
                ts = 1,
                stagingDir = File(root, "staging").absolutePath,
                rollbackDir = File(root, "rollback/1").absolutePath,
                journalPath = paths.journalFile.absolutePath,
                reportPath = paths.lastReportFile.absolutePath,
            ),
        )
        RestoreFiles.writeReport(
            paths,
            RestoreReport("success", "恢复完成，请重新打开应用", System.currentTimeMillis()),
        )

        assertNull(RestoreReconciler(paths).reconcile())
        assertFalse(paths.stateFile.exists())
        assertFalse(paths.lastReportFile.exists())
    }

    @Test
    fun staleSuccessReportClearedWithoutStateFile() {
        RestoreFiles.writeReport(
            paths,
            RestoreReport("success", "恢复完成，请重新打开应用", System.currentTimeMillis()),
        )

        assertNull(RestoreReconciler(paths).reconcile())
        assertFalse(paths.lastReportFile.exists())
    }

    @Test
    fun failureReportKeptWithoutStateFile() {
        RestoreFiles.writeReport(
            paths,
            RestoreReport("failed", "启动对账失败", System.currentTimeMillis()),
        )

        assertEquals("failed", RestoreReconciler(paths).reconcile()?.status)
        assertTrue(paths.lastReportFile.exists())
    }
}