package com.mine.mio.core.backup

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class RestoredVideosTest {
    @Test
    fun importRequiresExplicitTrackingAndPreservesFinishedWork(@TempDir dir: File) {
        val file = File(dir, "mio.db")
        val setup = BundledSQLiteDriver().open(file.path)
        try {
            setup.execSQL("CREATE TABLE video_task(id INTEGER PRIMARY KEY, phase TEXT, remote_id TEXT, detail TEXT, next_at INTEGER)")
            val rows = listOf(
                "PENDING" to "",
                "SUBMITTING" to "",
                "RUNNING" to "cgt-one",
                "DOWNLOADING" to "cgt-two",
                "PAUSED" to "",
                "DONE" to "cgt-three",
            )
            rows.forEachIndexed { n, (phase, id) ->
                setup.prepare("INSERT INTO video_task VALUES(?,?,?,'',?)").use { stmt ->
                    stmt.bindLong(1, n.toLong())
                    stmt.bindText(2, phase)
                    stmt.bindText(3, id)
                    if (phase == "DONE") stmt.bindNull(4) else stmt.bindLong(4, 1L)
                    stmt.step()
                }
            }
        } finally {
            setup.close()
        }

        pauseRestoredVideos(file)

        val verify = BundledSQLiteDriver().open(file.path)
        try {
            val phases = mutableListOf<String>()
            verify.prepare("SELECT phase, next_at FROM video_task ORDER BY id").use { stmt ->
                while (stmt.step()) {
                    phases += stmt.getText(0)
                    assertTrue(stmt.isNull(1))
                }
            }
            assertEquals(listOf("UNKNOWN", "UNKNOWN", "PAUSED", "PAUSED", "UNKNOWN", "DONE"), phases)
        } finally {
            verify.close()
        }
    }
}
