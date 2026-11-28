package com.mine.mio.core.repository

import com.mine.mio.core.database.dao.ImageReferenceRow
import com.mine.mio.core.database.dao.MessagePartDao
import com.mine.mio.core.domain.repository.AttachmentRepository
import com.mine.mio.core.domain.repository.GalleryImageStorage
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.Base64

class GalleryImageStorageTest {
    @Test
    fun cloudOnlyEntriesCountAndSharedOriginalBytesCountOnceUntilLastEntryIsDeleted(@TempDir filesRoot: File) = runBlocking {
        val upload = filesRoot.resolve(AttachmentRepository.UploadDirName).apply { mkdirs() }
        val catalog = MediaImageCatalog(upload)
        val first = catalog.put(CatalogImage(aliases = setOf("mio-media://v1/storage/first"))).reference
        val second = catalog.put(CatalogImage(aliases = setOf("mio-media://v1/storage/second"))).reference
        val parts = object : MessagePartDao by FakeMessagePartDao(FakeMessageDao()) {
            override fun observeImageReferences() = flowOf(emptyList<ImageReferenceRow>())
        }
        val ownership = MediaImageOwnership(filesRoot, MediaOriginalFiles(upload), parts)
        val revisions = MutableStateFlow(0L)
        val stats = ownership.observeStorage(revisions)
        val changes = Channel<GalleryImageStorage>(Channel.UNLIMITED)
        val subscription = launch { stats.collect { changes.send(it) } }
        try {
            assertEquals(GalleryImageStorage(2, 0L), withTimeout(5_000) { changes.receive() })
            val original = upload.resolve("media/shared.gif").apply {
                parentFile!!.mkdirs()
                writeBytes(Base64.getDecoder().decode("R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7"))
            }
            val bytes = original.length()

            ownership.attachDownloaded(first, original)
            revisions.value++
            assertEquals(GalleryImageStorage(2, bytes), withTimeout(5_000) { changes.receive() })

            ownership.attachDownloaded(second, original)
            revisions.value++
            assertEquals(GalleryImageStorage(2, bytes), stats.first())

            ownership.delete(setOf(first))
            revisions.value++
            assertEquals(GalleryImageStorage(1, bytes), withTimeout(5_000) { changes.receive() })

            ownership.delete(setOf(second))
            revisions.value++
            assertEquals(GalleryImageStorage(0, 0L), withTimeout(5_000) { changes.receive() })
            assertFalse(original.exists())
        } finally {
            subscription.cancel()
        }
    }
}
