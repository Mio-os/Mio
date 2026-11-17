package com.mine.minechat.core.repository

import android.content.Context
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import com.mine.minechat.core.database.dao.ImageReferenceRow
import com.mine.minechat.core.database.dao.MessagePartDao
import com.mine.minechat.core.domain.repository.AttachmentRepository
import com.mine.minechat.core.domain.repository.GalleryImageStorage
import java.util.Base64
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GalleryImageStorageTest {
    @get:Rule val files = TemporaryFolder()

    @Test
    fun cloudOnlyEntriesCountAndSharedOriginalBytesCountOnceUntilLastEntryIsDeleted() = runBlocking {
        val context = object : ContextWrapper(ApplicationProvider.getApplicationContext<Context>()) {
            override fun getFilesDir() = files.root
        }
        val upload = files.root.resolve(AttachmentRepository.UploadDirName)
        val catalog = MediaImageCatalog(upload)
        val first = catalog.put(CatalogImage(aliases = setOf("minechat-media://v1/storage/first"))).reference
        val second = catalog.put(CatalogImage(aliases = setOf("minechat-media://v1/storage/second"))).reference
        val parts = object : MessagePartDao by FakeMessagePartDao(FakeMessageDao()) {
            override fun observeImageReferences() = flowOf(emptyList<ImageReferenceRow>())
        }
        val ownership = MediaImageOwnership(context, MediaOriginalFiles(upload), parts)
        val revisions = MutableStateFlow(0L)
        val stats = ownership.observeStorage(revisions)
        val changes = Channel<GalleryImageStorage>(Channel.UNLIMITED)
        val subscription = launch { stats.collect { changes.send(it) } }
        try {
            assertEquals(GalleryImageStorage(2, 0L), withTimeout(5_000) { changes.receive() })
            val original = upload.resolve("media/shared.gif").apply {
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
