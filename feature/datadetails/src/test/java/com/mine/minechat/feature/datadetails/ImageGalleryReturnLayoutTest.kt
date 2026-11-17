package com.mine.minechat.feature.datadetails

import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import androidx.navigation3.ui.NavDisplay
import androidx.test.platform.app.InstrumentationRegistry
import com.mine.minechat.core.designsystem.component.LocalNavAnimatedVisibilityScope
import com.mine.minechat.core.designsystem.component.LocalSharedTransitionScope
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.attachment.ImageBytes
import com.mine.minechat.core.domain.repository.MediaImageEntry
import com.mine.minechat.core.domain.repository.MediaImageInfo
import com.mine.minechat.core.domain.repository.MediaLink
import com.mine.minechat.core.domain.repository.MediaRepository
import com.mine.minechat.core.domain.repository.MediaSettings
import com.mine.minechat.core.model.Provider
import com.mine.minechat.feature.datadetails.navigation.GalleryImagePreviewRoute
import com.mine.minechat.feature.datadetails.navigation.ImageGalleryRoute
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ImageGalleryReturnLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun portraitTileKeepsItsHeightWhileAnotherImageReturnsFromPreview() {
        val repository = GalleryMedia()
        val viewModel = ImageGalleryViewModel(repository)
        val galleryDisposals = AtomicInteger()
        val backStack = mutableStateListOf<NavKey>(ImageGalleryRoute)
        var snapshot by mutableStateOf<GalleryImagePreviewSnapshot?>(null)
        compose.setContent {
            MineChatTheme {
                SharedTransitionLayout {
                    CompositionLocalProvider(LocalSharedTransitionScope provides this) {
                        NavDisplay(
                            backStack = backStack,
                            entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator()),
                            entryProvider = entryProvider {
                                entry<ImageGalleryRoute> {
                                    DisposableEffect(Unit) { onDispose { galleryDisposals.incrementAndGet() } }
                                    CompositionLocalProvider(
                                        LocalNavAnimatedVisibilityScope provides LocalNavAnimatedContentScope.current,
                                    ) {
                                        ImageGalleryScreen(
                                            onBack = { backStack.removeLastOrNull() },
                                            onImageClick = {
                                                snapshot = it
                                                backStack.add(GalleryImagePreviewRoute(it.reference))
                                            },
                                            viewModel = viewModel,
                                        )
                                    }
                                }
                                entry<GalleryImagePreviewRoute>(
                                    metadata = NavDisplay.transitionSpec { fadeIn() togetherWith fadeOut() } +
                                        NavDisplay.popTransitionSpec { fadeIn() togetherWith fadeOut() },
                                ) { route ->
                                    CompositionLocalProvider(
                                        LocalNavAnimatedVisibilityScope provides LocalNavAnimatedContentScope.current,
                                    ) {
                                        GalleryImagePreviewScreen(
                                            route.reference, snapshot, { backStack.removeLastOrNull() }, repository,
                                        )
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }

        compose.waitUntil(timeoutMillis = 5_000) {
            val portrait = rightTileBounds() ?: return@waitUntil false
            portrait.height > portrait.width * 1.8f
        }
        val original = requireNotNull(rightTileBounds())
        compose.onNodeWithText(SquareName).performClick()
        compose.waitForIdle()
        assertEquals("Gallery leaves composition in full-screen preview", 1, galleryDisposals.get())

        compose.runOnIdle { backStack.removeLastOrNull() }
        compose.waitForIdle()
        assertTrue("Remounted portrait must request metadata again", repository.portraitLookups.get() >= 2)
        val reloading = requireNotNull(rightTileBounds())
        repository.finishReload.complete(Unit)
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodes(hasClickAction() and hasText(PortraitName)).fetchSemanticsNodes().isNotEmpty()
        }
        val loaded = requireNotNull(rightTileBounds())

        assertEquals("Portrait card after metadata reload", original.height, loaded.height, 1f)
        assertEquals("Portrait card while metadata is unavailable on return", original.height, reloading.height, 1f)
    }

    private fun rightTileBounds(): Rect? {
        val placeholder = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.datadetails_image)
        val tiles = hasClickAction() and (hasText(SquareName) or hasText(PortraitName) or hasText(placeholder))
        return compose.onAllNodes(tiles).fetchSemanticsNodes().maxByOrNull { it.boundsInRoot.left }?.boundsInRoot
    }
}

private const val SquareName = "square.jpg"
private const val PortraitName = "portrait.jpg"
private const val SquareReference = "file:///compose-test/square.jpg"
private const val PortraitReference = "file:///compose-test/portrait.jpg"

private class GalleryMedia : MediaRepository {
    override val settings = MutableStateFlow(MediaSettings())
    val portraitLookups = AtomicInteger()
    val finishReload = CompletableDeferred<Unit>()

    override fun images() = flowOf(listOf(MediaImageEntry(SquareReference), MediaImageEntry(PortraitReference)))
    override fun imageLink(reference: String) = flowOf<MediaLink?>(null)

    override suspend fun imageInfo(reference: String): MediaImageInfo = when (reference) {
        SquareReference -> MediaImageInfo(SquareName, localFile = null, width = 90, height = 90)
        PortraitReference -> {
            if (portraitLookups.incrementAndGet() > 1) finishReload.await()
            MediaImageInfo(PortraitName, localFile = null, width = 90, height = 160)
        }
        else -> error("Unexpected image reference")
    }

    override suspend fun connectR2(endpoint: String, bucket: String, accessKey: String, secret: String) = unused()
    override suspend fun pair(gateway: String, code: String) = unused()
    override suspend fun testConnection() = unused()
    override suspend fun setCloudOutput(enabled: Boolean) = unused()
    override suspend fun usesImageUrls(provider: Provider, modelKey: String, wireId: String) = unused()
    override suspend fun setImageUrls(provider: Provider, modelKey: String, wireId: String, enabled: Boolean) = unused()
    override suspend fun outboundImageUrl(reference: String) = unused()
    override suspend fun storeGeneratedImage(image: ImageBytes, description: String) = unused()
    override suspend fun refreshImageLink(reference: String) = unused()
    override suspend fun previewUrl(reference: String) = unused()
    override suspend fun localCopy(reference: String) = unused()
    override suspend fun saveLocal(reference: String) = unused()
    override suspend fun restoreOriginal(reference: String, image: ImageBytes) = unused()
    override suspend fun exportBase64(reference: String, destination: OutputStream) = unused()
    override suspend fun base64Page(reference: String, page: Int) = unused()

    private fun unused(): Nothing = error("Unexpected media operation")
}
