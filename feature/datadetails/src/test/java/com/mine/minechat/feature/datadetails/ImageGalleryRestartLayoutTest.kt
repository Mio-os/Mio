package com.mine.minechat.feature.datadetails

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import androidx.test.core.app.ApplicationProvider
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.attachment.ImageBytes
import com.mine.minechat.core.domain.repository.MediaRepository
import com.mine.minechat.core.repository.di.repositoryModule
import com.mine.minechat.feature.datadetails.navigation.DataDetailsRoute
import com.mine.minechat.feature.datadetails.navigation.ImageGalleryRoute
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.rules.TemporaryFolder
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.koinApplication
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ImageGalleryRestartLayoutTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val files = TemporaryFolder()

    @Test
    fun exitingGalleryAndOpeningItAgainKeepsPortraitHeightOnItsFirstLayout() {
        withRepository { media ->
            runBlocking { importPortrait(media) }
            val stack = showDetails(media)
            val firstEntry = firstGalleryCard()
            compose.runOnIdle { stack.removeLastOrNull() }
            compose.waitForIdle()

            val secondEntry = firstGalleryCard()
            assertEquals(firstEntry.height, secondEntry.height, 1f)
        }
    }

    @Test
    fun freshRepositoryAndNavigationReadPersistedPortraitSizeBeforeImageLoading() {
        val reference = withRepository { media -> runBlocking { importPortrait(media) } }
        val coldContext = repositoryContext()
        // Copy only the persisted records so the fresh repository cannot measure the original.
        val catalog = "upload/media/.catalog"
        assertTrue(context.filesDir.resolve(catalog).copyRecursively(coldContext.filesDir.resolve(catalog)))

        withRepository(coldContext) { media ->
            assertEquals(null, runBlocking { media.localCopy(reference) })
            showDetails(media)
            firstGalleryCard()
        }
    }

    private fun showDetails(repository: MediaRepository): MutableList<NavKey> {
        val stack = mutableStateListOf<NavKey>(DataDetailsRoute)
        val blockedImageLoading = object : MediaRepository by repository {
            override suspend fun imageInfo(reference: String): Nothing = awaitCancellation()
        }
        compose.setContent {
            MineChatTheme {
                NavDisplay(
                    backStack = stack,
                    transitionSpec = { fadeIn() togetherWith fadeOut() },
                    popTransitionSpec = { fadeIn() togetherWith fadeOut() },
                    entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator()),
                    entryProvider = entryProvider {
                        entry<DataDetailsRoute> {
                            TextButton(onClick = { stack.add(ImageGalleryRoute) }) { Text(OpenGallery) }
                        }
                        entry<ImageGalleryRoute> {
                            val viewModel = remember { ImageGalleryViewModel(blockedImageLoading) }
                            ImageGalleryScreen({ stack.removeLastOrNull() }, {}, viewModel = viewModel)
                        }
                    },
                )
            }
        }
        compose.waitForIdle()
        return stack
    }

    private fun firstGalleryCard(): Rect {
        val title = context.getString(R.string.datadetails_image)
        val tile = hasClickAction() and hasText(title)
        var firstFrame: Rect? = null
        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithText(OpenGallery).performClick()
            compose.waitUntil(timeoutMillis = 10_000) {
                compose.mainClock.advanceTimeByFrame()
                firstFrame = compose.onAllNodes(tile).fetchSemanticsNodes()
                    .firstOrNull()?.boundsInRoot?.takeIf { it.width > 0f && it.height > 0f }
                firstFrame != null
            }
        } finally {
            compose.mainClock.autoAdvance = true
        }
        val bounds = requireNotNull(firstFrame)
        assertTrue("First portrait layout while metadata is blocked: $bounds", bounds.height > bounds.width * 1.8f)
        return bounds
    }

    private suspend fun importPortrait(media: MediaRepository): String {
        val bitmap = Bitmap.createBitmap(90, 160, Bitmap.Config.ARGB_8888)
        return try {
            media.importImage(ImageBytes { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }, "portrait.png")
        } finally {
            bitmap.recycle()
        }
    }

    private val context: Context by lazy { repositoryContext() }

    private fun repositoryContext(): Context {
        val root = files.newFolder()
        return object : ContextWrapper(ApplicationProvider.getApplicationContext<Context>()) {
            override fun getFilesDir() = root.resolve("files").apply { mkdirs() }
            override fun getNoBackupFilesDir() = root.resolve("no-backup").apply { mkdirs() }
        }
    }

    private fun <T> withRepository(appContext: Context = context, block: (MediaRepository) -> T): T {
        val application = koinApplication {
            androidContext(appContext)
            modules(repositoryModule)
        }
        return try {
            block(application.koin.get())
        } finally {
            application.close()
        }
    }

    private companion object {
        const val OpenGallery = "Open gallery"
    }
}
