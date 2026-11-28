package com.mine.mio.core.repository

import com.mine.mio.core.domain.attachment.ImageBytes
import com.mine.mio.core.model.generation.ImageCreationMode
import com.mine.mio.core.model.generation.ImageCreationOrigin
import com.mine.mio.core.model.generation.ImageCreationSource
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.Base64

class CreationOwnershipTest {
    @Test
    fun invalidOutputPublishesNeitherWorkNorOriginal(@TempDir directory: File) = runBlocking {
        val fixture = MediaImageLibraryTest.Fixture(directory.resolve("one").apply { mkdirs() })
        val library = fixture.library()
        val source = ImageCreationSource(ImageCreationMode.ADVANCED, "profile", ImageCreationOrigin.LIBRARY, "cat")
        for (data in listOf(byteArrayOf(), "text".toByteArray(), byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10))) {
            val error = runCatching { library.storeGeneratedImage(ImageBytes { it.write(data) }, "cat", false, source) }.exceptionOrNull()
            assertNotNull(error)
            assertTrue(library.images().first().isEmpty())
            assertFalse(fixture.upload.walk().any { it.isFile })
        }
    }

    @Test
    fun identicalBytesHaveIndependentWorkRecordsAfterRestore(@TempDir directory: File) = runBlocking {
        val fixture = MediaImageLibraryTest.Fixture(directory.resolve("one").apply { mkdirs() })
        val library = fixture.library()
        val bytes = Base64.getDecoder().decode("R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7")
        val sources = ImageCreationMode.entries.flatMap { mode ->
            ImageCreationOrigin.entries.map { origin ->
                ImageCreationSource(mode, "same", origin, "$mode-$origin")
            }
        }
        val works = sources.map { library.storeGeneratedImage(ImageBytes { out -> out.write(bytes) }, it.prompt, false, it) }
        assertEquals(4, works.distinctBy { it.reference }.size)
        assertEquals(1, works.distinctBy { it.file }.size)
        val copy = MediaImageLibraryTest.Fixture(directory.resolve("two").apply { mkdirs() })
        fixture.upload.copyRecursively(copy.upload, overwrite = true)
        val restored = copy.library()
        assertEquals(sources.toSet(), restored.images().first().mapNotNull { it.creation }.toSet())
        assertTrue(restored.unreferenced(works.map { it.reference }.toSet()).isEmpty())
        for (work in works.dropLast(1)) restored.deleteImages(setOf(work.reference))
        assertArrayEquals(bytes, restored.saveLocal(works.last().reference).readBytes())
        assertEquals(sources.last().prompt, restored.imageInfo(works.last().reference).description)
    }
}
