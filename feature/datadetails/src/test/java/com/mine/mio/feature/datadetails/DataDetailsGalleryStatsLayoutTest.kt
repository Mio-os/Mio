package com.mine.mio.feature.datadetails

import android.content.Context
import android.content.ContextWrapper
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import androidx.test.core.app.ApplicationProvider
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.attachment.ImageBytes
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.StorageStatsRepository
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.repository.di.repositoryModule
import com.mine.mio.feature.datadetails.navigation.DataDetailsRoute
import com.mine.mio.feature.datadetails.navigation.ImageGalleryRoute
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.koinApplication
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-xhdpi")
class DataDetailsGalleryStatsLayoutTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val files = TemporaryFolder()

    @Test
    fun detailsTrackGalleryImportsAndDeletionsWhileItsRouteStaysInTheBackStack() {
        val context = testContext()
        val application = koinApplication {
            androidContext(context)
            modules(repositoryModule)
        }
        try {
            val media = application.koin.get<MediaRepository>()
            val messages = application.koin.get<MessageRepository>()
            val imageBytes = runBlocking {
                val first = importImage(media, 1).first
                val others = listOf(importImage(media, 2).second, importImage(media, 3).second)
                application.koin.get<AssistantRepository>().upsert(Assistant("stats-assistant", "统计助手", ""))
                application.koin.get<SessionRepository>().upsert(ChatSession(SessionId, "统计会话", "stats-assistant"))
                messages.appendUser(SessionId, "stats-message", List(7) { ChatMessagePart.Image(first) })
                requireNotNull(media.localCopy(first)).length() + others.sum()
            }
            val stack = mutableStateListOf<NavKey>(DataDetailsRoute)
            showDetailsAndGallery(application.koin.get(), media, stack)
            assertImageRow(3, imageBytes)

            openGallery()
            val (addedName, addedBytes) = runBlocking {
                val (reference, bytes) = importImage(media, 4)
                media.imageInfo(reference).title to bytes
            }
            waitForText(addedName)
            compose.runOnIdle { stack.removeLastOrNull() }
            assertImageRow(4, imageBytes + addedBytes)

            openGallery()
            val imageNames = runBlocking { media.images().first().map { media.imageInfo(it.reference).title } }
            val first = imageNames.first()
            waitForText(first)
            compose.onNodeWithText(first).performTouchInput { longClick() }
            for (name in imageNames.drop(1)) {
                waitForText(name)
                compose.onNodeWithText(name).performClick()
            }
            compose.onNodeWithContentDescription("删除 4 张图片").performClick()
            waitForText("删除")
            compose.onNodeWithText("删除").performClick()
            waitForText("暂无图片")
            compose.runOnIdle { stack.removeLastOrNull() }
            assertImageRow(0, 0L)
            assertEquals(7, runBlocking {
                messages.getTimeline(SessionId).messages.flatMap { it.parts }.count { it is ChatMessagePart.Image }
            })

            val freshBytes = runBlocking { importImage(media, 5).second }
            assertImageRow(1, freshBytes)
        } finally {
            application.close()
        }
    }

    private fun showDetailsAndGallery(
        storage: StorageStatsRepository,
        media: MediaRepository,
        stack: MutableList<NavKey>,
    ) {
        val detailsViewModel = DataDetailsViewModel(storage, noopStorageCleaner())
        // Exercise real metadata and mutations without a thumbnail decoder holding open files on Windows.
        val galleryMedia = object : MediaRepository by media {
            override suspend fun imageInfo(reference: String) = media.imageInfo(reference).copy(localFile = null)
            override suspend fun previewUrl(reference: String) = "file:///compose-test/no-thumbnail.gif"
        }
        compose.setContent {
            MioTheme {
                NavDisplay(
                    backStack = stack,
                    entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator()),
                    entryProvider = entryProvider {
                        entry<DataDetailsRoute> {
                            DataDetailsScreen(detailsViewModel, onImagesClick = { stack.add(ImageGalleryRoute) })
                        }
                        entry<ImageGalleryRoute> {
                            val galleryViewModel = remember { ImageGalleryViewModel(galleryMedia) }
                            ImageGalleryScreen({ stack.removeLastOrNull() }, {}, galleryViewModel)
                        }
                    },
                )
            }
        }
    }

    private val imageRow = hasClickAction() and hasText("图片")

    private fun openGallery() {
        compose.onNode(imageRow).performClick()
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodes(hasContentDescription("导入图片")).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun assertImageRow(count: Int, bytes: Long) {
        val expected = imageRow and hasText("共 $count 个图片") and hasText(formatBytes(bytes))
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(expected).fetchSemanticsNodes().size == 1 }
    }

    private fun waitForText(value: String) {
        compose.waitUntil(timeoutMillis = 10_000) { compose.onAllNodes(hasText(value)).fetchSemanticsNodes().isNotEmpty() }
    }

    private suspend fun importImage(media: MediaRepository, number: Int): Pair<String, Long> {
        val bytes = Gif + ByteArray(number)
        val reference = media.importImage(ImageBytes { it.write(bytes) }, "image-$number.gif")
        return reference to requireNotNull(media.localCopy(reference)).length()
    }

    private fun testContext(): Context {
        val root = files.newFolder()
        return object : ContextWrapper(ApplicationProvider.getApplicationContext<Context>()) {
            override fun getFilesDir() = root.resolve("files").apply { mkdirs() }
            override fun getNoBackupFilesDir() = root.resolve("no-backup").apply { mkdirs() }
        }
    }

    private companion object {
        const val SessionId = "stats-session"
        val Gif: ByteArray = Base64.getDecoder().decode("R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7")
    }
}
