package com.mine.mio.core.session

import com.mine.mio.core.domain.context.ContextCollapseSpan
import com.mine.mio.core.domain.context.ContextViewState
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class FileContextViewStoreTest {

    @Test
    fun `persists updates across reloads, increments revision, and clears cleanly`(@TempDir tempDir: File) = runBlocking {
        val store1 = FileContextViewStore(tempDir)
        assertEquals(ContextViewState.EMPTY, store1.get("s1"))

        val updated = store1.update("s1") { cur ->
            cur.copy(
                hiddenIds = setOf("m2"),
                collapsedSpans = listOf(ContextCollapseSpan("c1", "m3", "m4", "summary")),
                pinnedIds = setOf("m1"),
            )
        }
        assertEquals(1L, updated.revision)

        // 冷重开实例应完整还原磁盘状态
        val store2 = FileContextViewStore(tempDir)
        val loaded = store2.get("s1")
        assertEquals(updated, loaded)

        store2.clear("s1")
        assertEquals(ContextViewState.EMPTY, store2.get("s1"))
        assertFalse(File(tempDir, "s1.json").exists())
        assertTrue(FileContextViewStore(tempDir).get("s1").isEmpty)
    }
}
