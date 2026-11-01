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

    /**
     * APPLYING = 「新库已换上、COMMITTED 还没写」时进程被杀。启动对账必须逆序回滚到完整旧态，
     * 且这条路径由 [RestoreReconciler] 触发（不是直接调 rollback）——Room 开库前必须走完。
     */
    @Test
    fun applyingStateRollsBackThroughReconciler() {
        val staging = File(root, "staging").also { it.mkdirs() }
        BackupPaths.DB_NAMES.forEach { name ->
            paths.database(name).writeText("old-$name")
            File(staging, "db/$name").also { it.parentFile?.mkdirs() }.writeText("new-$name")
        }
        RestoreStateMachine(paths).apply(staging)
        // apply() 正常会写到 COMMITTED；改回 APPLYING 即模拟「写 COMMITTED 前被杀」。
        val committed = RestoreFiles.readState(paths)!!
        RestoreFiles.writeState(paths, committed.copy(phase = RestorePhase.APPLYING))

        val report = RestoreReconciler(paths).reconcile()

        assertEquals("rolled_back", report?.status)
        assertEquals("old-minechat.db", paths.database(BackupPaths.MAIN_DB).readText())
        assertNull(RestoreFiles.readState(paths))
        assertFalse(paths.rollbackRoot.exists())
        assertEquals("rolled_back", RestoreFiles.readReport(paths)?.status)
    }

    /** PREPARED = 还没动过任何活文件（状态已写、替换未开始）：只清暂存，数据必须原样。 */
    @Test
    fun preparedStateCleansStagingThroughReconciler() {
        val staging = File(root, "staging").also { it.mkdirs() }
        File(staging, "db/${BackupPaths.MAIN_DB}").also { it.parentFile?.mkdirs() }.writeText("staged")
        paths.database(BackupPaths.MAIN_DB).writeText("old-minechat.db")
        RestoreFiles.writeState(
            paths,
            RestoreState(
                phase = RestorePhase.PREPARED,
                ts = 1,
                stagingDir = staging.absolutePath,
                rollbackDir = File(root, "rollback/1").absolutePath,
                journalPath = paths.journalFile.absolutePath,
                reportPath = paths.lastReportFile.absolutePath,
            ),
        )

        val report = RestoreReconciler(paths).reconcile()

        assertEquals("aborted", report?.status)
        assertFalse(staging.exists())
        assertEquals("old-minechat.db", paths.database(BackupPaths.MAIN_DB).readText())
        assertNull(RestoreFiles.readState(paths))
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