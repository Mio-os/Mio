package com.mine.mio.feature.datadetails

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import androidx.test.core.app.ApplicationProvider
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.imageDecoderEnabled
import coil3.intercept.Interceptor
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.attachment.ImageBytes
import com.mine.mio.core.domain.repository.MediaImageInfo
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.repository.di.repositoryModule
import com.mine.mio.feature.datadetails.navigation.DataDetailsRoute
import com.mine.mio.feature.datadetails.navigation.GalleryImagePreviewRoute
import com.mine.mio.feature.datadetails.navigation.ImageGalleryRoute
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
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
@OptIn(DelicateCoilApi::class)
class ImageGalleryRestartLayoutTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val files = TemporaryFolder()

    private val requestStarted = CompletableDeferred<Unit>()
    private val finishRequest = CompletableDeferred<Unit>()
    private lateinit var imageLoader: ImageLoader

    @Before
    fun setUpImageLoader() {
        imageLoader = ImageLoader.Builder(ApplicationProvider.getApplicationContext<Context>())
            // Robolectric's native ImageDecoder cannot open files on Windows.
            .imageDecoderEnabled(false)
            .components {
                add(Interceptor { chain ->
                    requestStarted.complete(Unit)
                    finishRequest.await()
                    chain.proceed()
                })
            }
            .build()
        SingletonImageLoader.setUnsafe(imageLoader)
    }

    @After
    fun resetImageLoader() {
        SingletonImageLoader.reset()
        imageLoader.shutdown()
    }

    @Test
    fun exitingGalleryAndOpeningItAgainKeepsPortraitHeightOnItsFirstLayout() {
        withRepository { media ->
            runBlocking { importPortrait(media) }
            val stack = showDetails(media)
            val firstEntry = firstGalleryPlaceholder()
            compose.runOnIdle { stack.removeLastOrNull() }
            compose.waitForIdle()

            val secondEntry = firstGalleryPlaceholder()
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
            firstGalleryPlaceholder()
        }
    }

    @Test
    fun decodedThumbnailKeepsItsBoundsAndSharesThePreviewTitle() {
        withRepository { media ->
            val title = runBlocking { media.imageInfo(importPortrait(media)).title }
            val startLoading = CompletableDeferred<Unit>()
            val decoded = mutableListOf<GalleryImagePreviewSnapshot>()
            showDetails(media, loadInfo = {
                startLoading.await()
                media.imageInfo(it)
            }, onImageClick = { decoded.add(it) })
            val placeholder = firstGalleryPlaceholder()

            startLoading.complete(Unit)
            finishDecoding(placeholder)
            val loaded = compose.onNodeWithContentDescription(title, useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot
            assertEquals(placeholder, loaded)
            compose.onNode(hasClickAction() and hasText(title)).performClick()
            compose.runOnIdle { assertTrue(decoded.single().thumbnail != null) }
            compose.onNodeWithText(title).assertExists()
            val originalName = compose.onNodeWithText(PortraitName, useUnmergedTree = true)
            originalName.assertDoesNotExist()
            compose.onNodeWithText("图片详情").performClick()
            originalName.assertExists()
            compose.onNodeWithText("收起详情").performClick()
            originalName.assertDoesNotExist()
        }
    }

    @Test
    fun decodeFailureReplacesTheLoadingPlaceholderWithTheFallback() {
        withRepository { media ->
            runBlocking { importPortrait(media) }
            val startLoading = CompletableDeferred<Unit>()
            val invalidFile = files.newFile("invalid.png").apply { writeText("invalid image") }
            showDetails(media, loadInfo = {
                startLoading.await()
                media.imageInfo(it).copy(localFile = invalidFile)
            })
            val placeholder = firstGalleryPlaceholder()

            startLoading.complete(Unit)
            finishDecoding(placeholder)
            compose.onNodeWithContentDescription(
                context.getString(R.string.image_gallery_image_load_failed),
                useUnmergedTree = true,
            ).assertExists()
        }
    }

    private fun showDetails(
        repository: MediaRepository,
        loadInfo: suspend (String) -> MediaImageInfo = { awaitCancellation() },
        onImageClick: (GalleryImagePreviewSnapshot) -> Unit = {},
    ): MutableList<NavKey> {
        val stack = mutableStateListOf<NavKey>(DataDetailsRoute)
        val galleryRepository = object : MediaRepository by repository {
            override suspend fun imageInfo(reference: String): MediaImageInfo = loadInfo(reference)
        }
        compose.setContent {
            var preview by remember { mutableStateOf<GalleryImagePreviewSnapshot?>(null) }
            MioTheme {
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
                            val viewModel = remember { ImageGalleryViewModel(galleryRepository) }
                            ImageGalleryScreen({ stack.removeLastOrNull() }, {
                                onImageClick(it)
                                preview = it
                                stack.add(GalleryImagePreviewRoute(it.reference))
                            }, viewModel = viewModel)
                        }
                        entry<GalleryImagePreviewRoute> { route ->
                            GalleryImagePreviewScreen(route.reference, preview, { stack.removeLastOrNull() }, repository)
                        }
                    },
                )
            }
        }
        compose.waitForIdle()
        return stack
    }

    private val loadingPlaceholder
        get() = SemanticsMatcher.expectValue(
            SemanticsProperties.StateDescription,
            context.getString(R.string.image_gallery_image_loading),
        )

    private fun finishDecoding(placeholder: Rect) {
        compose.waitUntil(timeoutMillis = 10_000) { requestStarted.isCompleted }
        assertEquals(placeholder, compose.onNode(loadingPlaceholder, useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot)
        finishRequest.complete(Unit)
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodes(loadingPlaceholder, useUnmergedTree = true).fetchSemanticsNodes().isEmpty()
        }
    }

    private fun firstGalleryPlaceholder(): Rect {
        val title = context.getString(R.string.datadetails_image)
        val tile = hasClickAction() and hasText(title)
        compose.mainClock.autoAdvance = false
        val bounds = try {
            compose.onNodeWithText(OpenGallery).performClick()
            compose.waitUntil(timeoutMillis = 10_000) {
                compose.mainClock.advanceTimeByFrame()
                compose.onAllNodes(tile).fetchSemanticsNodes().any {
                    it.boundsInRoot.width > 0f && it.boundsInRoot.height > 0f
                }
            }
            compose.onNode(loadingPlaceholder, useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot
        } finally {
            compose.mainClock.autoAdvance = true
        }
        // 90x160 竖图原始宽高比 0.5625，被瀑布流卡片 MinTileAspect=0.65f 限高（高宽比 1 / 0.65 ≈ 1.5385，而非正方形 1.0）。
        assertEquals("First portrait placeholder must use clamped portrait dimensions: $bounds",
            1f / 0.65f, bounds.height / bounds.width, 0.02f)
        return bounds
    }

    private suspend fun importPortrait(media: MediaRepository): String {
        val bitmap = Bitmap.createBitmap(90, 160, Bitmap.Config.ARGB_8888)
        return try {
            media.importImage(ImageBytes { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }, PortraitName)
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
        const val PortraitName = "portrait.png"
    }
}
