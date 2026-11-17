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
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.assertIsDisplayed
import com.mine.minechat.core.mediaview.MediaImagePreviewContent
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flowOf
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
import com.mine.minechat.core.domain.repository.GalleryImageStorage
import com.mine.minechat.core.domain.repository.MediaImageEntry
import com.mine.minechat.core.domain.repository.MediaImageInfo
import com.mine.minechat.core.domain.repository.MediaImageSize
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

        var firstFrame: Rect? = null
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnIdle { backStack.removeLastOrNull() }
            compose.waitUntil(timeoutMillis = 5_000) {
                compose.mainClock.advanceTimeByFrame()
                firstFrame = rightTileBounds()?.takeIf { it.width > 0f && it.height > 0f }
                firstFrame != null
            }
        } finally {
            compose.mainClock.autoAdvance = true
        }
        val reloading = requireNotNull(firstFrame)
        compose.waitForIdle()
        assertTrue("Remounted portrait must request metadata again", repository.portraitLookups.get() >= 2)
        repository.finishReload.complete(Unit)
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodes(hasClickAction() and hasText(PortraitName)).fetchSemanticsNodes().isNotEmpty()
        }
        val loaded = requireNotNull(rightTileBounds())

        assertEquals("Portrait card after metadata reload", original.height, loaded.height, 1f)
        assertEquals("Portrait card while metadata is unavailable on return", original.height, reloading.height, 1f)
    }

    @Test
    fun toolbarExposesImportAndDeletionConfirmationCanBeCancelled() {
        val repository = GalleryMedia()
        showGallery(repository)
        compose.onNodeWithContentDescription("导入图片").assertIsDisplayed()
        compose.onNodeWithText("选择").performClick()
        compose.onNodeWithText(SquareName).performClick()
        compose.onNodeWithContentDescription("删除 1 张图片").performClick()
        compose.onNodeWithText("删除 1 张图片").assertIsDisplayed()
        compose.onNode(hasText("取消") and hasAnyAncestor(isDialog())).performClick()
        compose.onNodeWithText(SquareName).assertIsDisplayed()
        assertTrue(repository.removed.value.isEmpty())
    }

    @Test
    fun deletingAllSelectedPicturesKeepsGalleryStillUntilConfirmationCloses() {
        val countGate = CompletableDeferred<Unit>()
        val repository = GalleryMedia(countGate)
        showGallery(repository)
        compose.onNodeWithText("选择").performClick()
        compose.onNodeWithText(SquareName).performClick()
        compose.onNodeWithText(PortraitName).performClick()
        val portrait = compose.onNodeWithText(PortraitName)
        val before = portrait.fetchSemanticsNode().boundsInRoot
        compose.onNodeWithContentDescription("删除 2 张图片").performClick()
        compose.waitUntil(timeoutMillis = 5_000) { repository.countStarted.isCompleted }
        val whileCounting = portrait.fetchSemanticsNode().boundsInRoot

        countGate.complete(Unit)
        compose.onNodeWithText("删除 2 张图片").assertIsDisplayed()
        val withDialog = portrait.fetchSemanticsNode().boundsInRoot
        compose.onNode(hasText("取消") and hasAnyAncestor(isDialog())).performClick()
        assertEquals(before, portrait.fetchSemanticsNode().boundsInRoot)
        assertEquals("The progress indicator must not move the gallery", before, whileCounting)
        assertEquals(before, withDialog)
        assertTrue(repository.removed.value.isEmpty())
    }

    @Test
    fun batchCleanupSelectsOnlyUnusedPictureAndPreservesReferencedTile() {
        val repository = GalleryMedia()
        showGallery(repository)
        compose.onNodeWithText("选择").performClick()
        compose.onNodeWithText("选未引用").performClick()
        compose.onNodeWithContentDescription("删除 1 张图片").performClick()
        compose.onNodeWithText("删除").performClick()
        compose.waitUntil(timeoutMillis = 5_000) { PortraitReference in repository.removed.value }
        compose.onNodeWithText(PortraitName).assertDoesNotExist()
        compose.onNodeWithText(SquareName).assertIsDisplayed()
        assertEquals(setOf(PortraitReference), repository.removed.value)
    }

    @Test
    fun fullScreenPreviewChangesToDeletedPlaceholderAndHidesExportActions() {
        val repository = GalleryMedia()
        compose.setContent {
            MineChatTheme { MediaImagePreviewContent(repository, SquareReference, {}) }
        }
        compose.waitForIdle()
        compose.runOnIdle { repository.removed.value = setOf(SquareReference) }
        compose.onNodeWithText("图片已删除").assertIsDisplayed()
        compose.onNodeWithText("导出 Base64").assertDoesNotExist()
    }

    private fun showGallery(repository: GalleryMedia) {
        repository.finishReload.complete(Unit)
        val viewModel = ImageGalleryViewModel(repository)
        compose.setContent { MineChatTheme { ImageGalleryScreen({}, {}, viewModel) } }
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodes(hasText(SquareName)).fetchSemanticsNodes().isNotEmpty()
        }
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

internal class GalleryMedia(private val countGate: CompletableDeferred<Unit>? = null) : MediaRepository {
    val countStarted = CompletableDeferred<Unit>()
    override val settings = MutableStateFlow(MediaSettings())
    val portraitLookups = AtomicInteger()
    val finishReload = CompletableDeferred<Unit>()
    val removed = MutableStateFlow(emptySet<String>())

    override fun images() = removed.map { excluded ->
        listOf(
            MediaImageEntry(SquareReference, size = MediaImageSize(90, 90)),
            MediaImageEntry(PortraitReference, size = MediaImageSize(90, 160)),
        ).filterNot { it.reference in excluded }
    }
    override fun observeImageDeleted(reference: String) = removed.map { reference in it }
    override suspend fun deleteImages(references: Set<String>): Int {
        removed.value += references
        return references.size
    }
    override suspend fun countReferencingSessions(references: Set<String>): Int {
        countStarted.complete(Unit)
        countGate?.await()
        return if (SquareReference in references) 2 else 0
    }
    override suspend fun unreferencedImages(references: Set<String>) = references - SquareReference
    override fun imageLink(reference: String) = flowOf<MediaLink?>(null)
    override fun observeImageStorage() = removed.map { GalleryImageStorage(2 - it.size, 0L) }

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
    override suspend fun previewUrl(reference: String) = reference
    override suspend fun localCopy(reference: String) = unused()
    override suspend fun saveLocal(reference: String) = unused()
    override suspend fun restoreOriginal(reference: String, image: ImageBytes) = unused()
    override suspend fun exportBase64(reference: String, destination: OutputStream) = unused()
    override suspend fun base64Page(reference: String, page: Int) = unused()

    private fun unused(): Nothing = error("Unexpected media operation")
}
