package com.mine.minechat.feature.datadetails

import android.content.Context
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import androidx.navigation3.ui.NavDisplay
import androidx.test.core.app.ApplicationProvider
import coil3.ColorImage
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.decode.DataSource
import coil3.intercept.Interceptor
import coil3.request.SuccessResult
import com.mine.minechat.core.designsystem.component.LocalNavAnimatedVisibilityScope
import com.mine.minechat.core.designsystem.component.LocalSharedTransitionScope
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.repository.MediaImageEntry
import com.mine.minechat.core.domain.repository.MediaImageInfo
import com.mine.minechat.core.domain.repository.MediaImageSize
import com.mine.minechat.core.domain.repository.MediaRepository
import com.mine.minechat.feature.datadetails.navigation.GalleryImagePreviewRoute
import com.mine.minechat.feature.datadetails.navigation.ImageGalleryRoute
import kotlinx.coroutines.flow.flowOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(DelicateCoilApi::class)
class ImageGalleryTransitionDrawingTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var loader: ImageLoader

    @Before fun setUp() {
        loader = ImageLoader.Builder(ApplicationProvider.getApplicationContext<Context>())
            .components {
                add(Interceptor { chain ->
                    SuccessResult(
                        image = ColorImage(Color.Red.toArgb(), PhotoSize.width, PhotoSize.height),
                        request = chain.request,
                        dataSource = DataSource.MEMORY,
                    )
                })
            }.build()
        SingletonImageLoader.setUnsafe(loader)
    }

    @After fun tearDown() {
        SingletonImageLoader.reset()
        loader.shutdown()
    }

    @Test fun titleTravelsAndPanelStaysAboveThePhotoWithoutJumpingAtHandoff() {
        val backStack = mutableStateListOf<NavKey>(ImageGalleryRoute)
        val repository = object : MediaRepository by GalleryMedia() {
            override fun images() = flowOf(listOf(MediaImageEntry(Reference, size = PhotoSize)))
            override suspend fun imageInfo(reference: String) =
                MediaImageInfo(Title, null, width = PhotoSize.width, height = PhotoSize.height)
            override suspend fun previewUrl(reference: String) = "file:///fixture/portrait.png"
        }
        lateinit var shared: SharedTransitionScope
        var snapshot by mutableStateOf<GalleryImagePreviewSnapshot?>(null)
        val viewModel = ImageGalleryViewModel(repository)
        compose.setContent {
            MineChatTheme {
                SharedTransitionLayout {
                    shared = this
                    CompositionLocalProvider(LocalSharedTransitionScope provides this) {
                        NavDisplay(
                            backStack = backStack,
                            entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator()),
                            transitionSpec = { fadeIn() togetherWith fadeOut() },
                            popTransitionSpec = { fadeIn() togetherWith fadeOut() },
                            entryProvider = entryProvider {
                                entry<ImageGalleryRoute> {
                                    CompositionLocalProvider(
                                        LocalNavAnimatedVisibilityScope provides LocalNavAnimatedContentScope.current,
                                    ) {
                                        ImageGalleryScreen({}, {
                                            snapshot = it
                                            backStack.add(GalleryImagePreviewRoute(it.reference))
                                        }, viewModel)
                                    }
                                }
                                entry<GalleryImagePreviewRoute> { route ->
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
        compose.waitUntil(timeoutMillis = 10_000) { titlePositions().isNotEmpty() }
        val galleryY = titlePositions().single()
        val restingCorner = requireNotNull(topLeftCornerInset(compose.onRoot().captureToImage().toPixelMap()))
        assertTrue("Resting gallery card top-left corner should be rounded: $restingCorner", restingCorner >= 5)
        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithText(Title).performClick()
            val opening = captureFrames(shared)
            val previewY = titlePositions().single()
            val resting = opening.last().panelRed
            assertTrue("Full portrait should be red above its darkened panel", opening.last().photoRed > .95f)
            assertTrue("Panel should darken the photo at rest: $resting", resting in .05f..0.55f)
            val sharedOpening = opening.filter { it.shared && it.photoRed > .95f && it.panelRed > .05f }
            assertTrue("Opening frames over the panel: $opening", sharedOpening.size >= 2)
            assertTrue("The flying photo must not completely cover the panel: $sharedOpening",
                sharedOpening.none { it.panelRed > .94f })
            assertEquals("Panel brightness across the overlay handoff", resting, sharedOpening.last().panelRed, .08f)
            val openingCorners = opening.filter { it.shared }.mapNotNull { it.cornerInset }
            assertTrue("Opening transition should interpolate top corners from rounded to sharp: $openingCorners (rest=$restingCorner)",
                openingCorners.size >= 3 &&
                    openingCorners.first() >= restingCorner - 2 &&
                    openingCorners.any { it in 2..(restingCorner - 2) } &&
                    openingCorners.last() <= 1)

            compose.runOnIdle { backStack.removeLastOrNull() }
            val closing = captureFrames(shared)
            val sharedClosing = closing.filter { it.shared && it.photoRed > .95f && it.panelRed > .05f }
            assertTrue("Closing frames over the panel: $closing", sharedClosing.size >= 2)
            assertEquals("Panel brightness when return starts", resting, sharedClosing.first().panelRed, .16f)
            assertTrue("Panel should fade out over the flying photo: $sharedClosing",
                sharedClosing.any { it.panelRed in (resting + .07f)..0.94f })
            assertTrue("Panel should be gone after return", closing.last().panelRed < .05f)
            val closingCorners = closing.filter { it.shared }.mapNotNull { it.cornerInset }
            assertTrue(
                "Closing transition should interpolate top corners back to rounded before handoff: $closingCorners (rest=$restingCorner)",
                closingCorners.size >= 3 &&
                    closingCorners.first() <= 2 &&
                    closingCorners.any { it in 2..(restingCorner - 2) } &&
                    closingCorners.last() >= restingCorner - 2,
            )

            assertTitleMoved(opening, galleryY, previewY)
            assertTitleMoved(closing, galleryY, previewY)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    private fun titlePositions() = compose.onAllNodes(hasText(Title), useUnmergedTree = true)
        .fetchSemanticsNodes().map { it.boundsInRoot.center.y }

    private fun captureFrames(scope: SharedTransitionScope): List<Frame> = List(32) {
        compose.mainClock.advanceTimeBy(32)
        compose.waitForIdle()
        val shared = compose.runOnIdle { scope.isTransitionActive }
        val pixels = compose.onRoot().captureToImage().toPixelMap()
        // At this x, y=.90 is inside the resting panel and away from its text. y=.68 is above it.
        val x = (pixels.width * .70f).toInt()
        fun redAt(fraction: Float): Float {
            val color = pixels[x, (pixels.height * fraction).toInt()]
            return (color.red - color.green).coerceAtLeast(0f)
        }
        Frame(shared, redAt(.68f), redAt(.90f), titlePositions(), topLeftCornerInset(pixels))
    }

    private fun topLeftCornerInset(pixels: androidx.compose.ui.graphics.PixelMap): Int? {
        fun isPhotoRed(px: Int, py: Int): Boolean {
            if (px !in 0 until pixels.width || py !in 0 until pixels.height) return false
            val c = pixels[px, py]
            return c.red - c.green > 0.6f
        }
        var top = -1
        for (y in 0 until pixels.height) {
            if ((0 until pixels.width step 2).any { x -> isPhotoRed(x, y) }) {
                top = y
                break
            }
        }
        if (top < 0) return null
        val probeY = (top + 40).coerceAtMost(pixels.height - 1)
        val left = (0 until pixels.width).firstOrNull { x -> isPhotoRed(x, probeY) } ?: return null
        return (0..24).firstOrNull { d -> isPhotoRed(left + d, top + d) } ?: 25
    }

    private fun assertTitleMoved(frames: List<Frame>, galleryY: Float, previewY: Float) {
        assertTrue("Test positions must differ: $galleryY, $previewY", abs(galleryY - previewY) > 20f)
        val between = (minOf(galleryY, previewY) + 5f)..(maxOf(galleryY, previewY) - 5f)
        assertTrue("At least one shared frame should place the title between its endpoints: $frames",
            frames.any { frame -> frame.shared && frame.titles.any { it in between } })
    }

    private data class Frame(
        val shared: Boolean,
        val photoRed: Float,
        val panelRed: Float,
        val titles: List<Float>,
        val cornerInset: Int?,
    )

    private companion object {
        const val Reference = "minechat-image://v1/fixture"
        const val Title = "image_7f2c9a41b6d8.png"
        val PhotoSize = MediaImageSize(90, 235)
    }
}
