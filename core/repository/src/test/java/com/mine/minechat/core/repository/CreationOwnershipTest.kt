package com.mine.minechat.core.repository

import com.mine.minechat.core.domain.attachment.ImageBytes
import com.mine.minechat.core.model.generation.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CreationOwnershipTest {
    @get:Rule val directory = TemporaryFolder()
    @Test fun invalidOutputPublishesNeitherWorkNorOriginal() = runBlocking {
        val fixture = MediaImageLibraryTest.Fixture(directory.newFolder()); val library = fixture.library()
        val source = ImageCreationSource(ImageCreationMode.ADVANCED, "profile", ImageCreationOrigin.LIBRARY, "cat")
        for (data in listOf(byteArrayOf(), "text".toByteArray(), byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10))) {
            val error = runCatching { library.storeGeneratedImage(ImageBytes { it.write(data) }, "cat", false, source) }.exceptionOrNull()
            assertNotNull(error); assertTrue(library.images().first().isEmpty()); assertFalse(fixture.upload.walk().any { it.isFile })
        }
    }
    @Test fun identicalBytesHaveIndependentWorkRecordsAfterRestore() = runBlocking {
        val fixture = MediaImageLibraryTest.Fixture(directory.newFolder())
        val library = fixture.library()
        val bytes = Base64.getDecoder().decode("R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7")
        val sources = ImageCreationMode.entries.flatMap { mode -> ImageCreationOrigin.entries.map { origin ->
            ImageCreationSource(mode, "same", origin, "$mode-$origin")
        } }
        val works = sources.map { library.storeGeneratedImage(ImageBytes { out -> out.write(bytes) }, it.prompt, false, it) }
        assertEquals(4, works.distinctBy { it.reference }.size); assertEquals(1, works.distinctBy { it.file }.size)
        val copy = MediaImageLibraryTest.Fixture(directory.newFolder()); fixture.upload.copyRecursively(copy.upload)
        val restored = copy.library(); assertEquals(sources.toSet(), restored.images().first().mapNotNull { it.creation }.toSet())
        assertTrue(restored.unreferenced(works.map { it.reference }.toSet()).isEmpty())
        for (work in works.dropLast(1)) restored.deleteImages(setOf(work.reference))
        assertArrayEquals(bytes, restored.saveLocal(works.last().reference).readBytes())
        assertEquals(sources.last().prompt, restored.imageInfo(works.last().reference).description)
    }
}
