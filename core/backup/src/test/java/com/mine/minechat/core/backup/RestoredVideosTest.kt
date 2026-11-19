package com.mine.minechat.core.backup

import android.database.sqlite.SQLiteDatabase
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], manifest = Config.NONE)
class RestoredVideosTest {
    @Test fun importRequiresExplicitTrackingAndPreservesFinishedWork() {
        val file = File(RuntimeEnvironment.getApplication().cacheDir, "video.db")
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL("CREATE TABLE video_task(id INTEGER PRIMARY KEY, phase TEXT, remoteId TEXT, detail TEXT, nextAt INTEGER)")
            val rows = listOf("PENDING" to "", "SUBMITTING" to "", "RUNNING" to "cgt-one",
                "DOWNLOADING" to "cgt-two", "PAUSED" to "", "DONE" to "cgt-three")
            rows.forEachIndexed { n, (phase, id) ->
                db.execSQL("INSERT INTO video_task VALUES(?,?,?,'',?)", arrayOf<Any?>(n, phase, id, if (phase == "DONE") null else 1))
            }
        }
        pauseRestoredVideos(file)
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            val phases = mutableListOf<String>()
            db.rawQuery("SELECT phase, nextAt FROM video_task ORDER BY id", null).use {
                while (it.moveToNext()) { phases += it.getString(0); assertTrue(it.isNull(1)) }
            }
            assertEquals(listOf("UNKNOWN", "UNKNOWN", "PAUSED", "PAUSED", "UNKNOWN", "DONE"), phases)
        }
    }
}
