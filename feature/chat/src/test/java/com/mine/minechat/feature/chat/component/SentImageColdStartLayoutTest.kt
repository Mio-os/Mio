package com.mine.minechat.feature.chat.component

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.attachment.ImageBytes
import com.mine.minechat.core.domain.repository.MediaImageInfo
import com.mine.minechat.core.domain.repository.MediaRepository
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.PreferenceSettings
import com.mine.minechat.core.domain.repository.SettingsRepository
import com.mine.minechat.core.repository.di.repositoryModule
import com.mine.minechat.feature.chat.ChatUiState
import com.mine.minechat.feature.chat.LruMap
import com.mine.minechat.feature.chat.R
import com.mine.minechat.feature.chat.message.MessageDisplayConfig
import com.mine.minechat.feature.chat.message.parts.richtext.FinalMarkdownCache
import com.mine.minechat.feature.chat.message.parts.richtext.FinalMarkdownDiskStore
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.RichContentHost
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.RichContentPreheat
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SentImageColdStartLayoutTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val files = TemporaryFolder()

    @Test fun firstVisibleFramesUseTheCatalogWithMarkdownEnabled() = verifyColdStart(markdown = true)

    @Test fun firstVisibleFramesUseTheCatalogWithMarkdownDisabled() = verifyColdStart(markdown = false)

    private fun verifyColdStart(markdown: Boolean) {
        val installation = repositoryContext()
        val photos = withRepository(installation) { media, _ ->
            runBlocking {
                listOf(
                    storePhoto(media, "portrait", 90, 160, IntSize(108, 192)),
                    storePhoto(media, "landscape", 160, 90, IntSize(192, 108)),
                    storePhoto(media, "panorama", 160, 40, IntSize(192, 48)),
                    storePhoto(media, "legacy-cloud", 40, 160, IntSize(48, 192), legacyCloud = true),
                ).associateBy { it.reference }
            }
        }
        val cold = repositoryContext()
        val catalog = "upload/media/.catalog"
        assertTrue(installation.filesDir.resolve(catalog).copyRecursively(cold.filesDir.resolve(catalog)))
        assertEquals(listOf(".catalog"), cold.filesDir.resolve("upload/media").list()?.toList())
        withRepository(cold) { media, settings ->
            val catalogReady = CompletableDeferred<Unit>()
            val imageInfoReady = CompletableDeferred<Unit>()
            val catalogReads = AtomicInteger()
            val imageLookups = ConcurrentHashMap.newKeySet<String>()
            val imageResponses = ConcurrentHashMap.newKeySet<String>()
            val delayed = object : MediaRepository by media {
                override suspend fun savedImageSizes(references: Set<String>) = run {
                    catalogReads.incrementAndGet()
                    catalogReady.await()
                    media.savedImageSizes(references)
                }

                override suspend fun imageInfo(reference: String): MediaImageInfo {
                    imageLookups.add(reference)
                    imageInfoReady.await()
                    return photos.getValue(reference).info.also { imageResponses.add(reference) }
                }
            }
            startKoin {
                modules(module {
                    single<MediaRepository> { delayed }
                    single { FinalMarkdownCache(FinalMarkdownDiskStore(cold.filesDir.resolve("markdown"))) }
                    single { RichContentPreheat(settings, RichContentHost(cold)) }
                })
            }
            try {
                val cache = LruMap<String, CachedContent>(1)
                var state by mutableStateOf(ChatUiState(sessionId = "cold", coldSessionRestore = true, sessionLoading = true))
                compose.setContent {
                    MineChatTheme {
                        ChatSessionSwitcher(
                            state, cache, MessageDisplayConfig(markdownEnabled = markdown, avatarSurge = false),
                            skin = null, skinReady = true, macroEvaluator = null, savedScroll = null,
                            onRegenerate = {}, onSwipeVersion = { _, _ -> }, onDeleteMessage = {}, onEditMessage = { _, _ -> },
                            onLoadPage = {}, onWarmPages = {}, onJumpToLatest = {}, innerPadding = PaddingValues(0.dp),
                        )
                    }
                }
                compose.mainClock.autoAdvance = false
                compose.runOnIdle {
                    state = state.copy(sessionLoading = false, messages = photos.keys.mapIndexed { index, ref ->
                        ChatMessage("user-$index", ChatRole.User, listOf(ChatMessagePart.Image(ref)))
                    })
                }
                compose.waitUntil(timeoutMillis = 10_000) {
                    frame()
                    catalogReads.get() > 0
                }
                assertEquals(emptyList<IntSize>(), visiblePhotos())
                assertTrue(imageLookups.isEmpty())
                compose.runOnIdle { catalogReady.complete(Unit) }
                var first = emptyList<IntSize>()
                compose.waitUntil(timeoutMillis = 10_000) {
                    frame()
                    first = visiblePhotos()
                    first.isNotEmpty()
                }

                val expected = photos.values.map { it.displaySize }
                assertEquals("First visible image bounds", expected, first)
                val blockedFrames = sampleFrames(8, expected)
                assertEquals(photos.keys, imageLookups)
                compose.runOnIdle { imageInfoReady.complete(Unit) }
                val loadedFrames = sampleFrames(30, expected)
                assertEquals(photos.keys, imageResponses)
                assertEquals(1, catalogReads.get())
                println("cold-sent-images markdown=$markdown first=$first blocked=$blockedFrames loaded=$loadedFrames")
            } finally {
                compose.mainClock.autoAdvance = true
                stopKoin()
            }
        }
    }

    private fun visiblePhotos(): List<IntSize> {
        val description = context.getString(R.string.chat_attachment_preview_image)
        return compose.onAllNodesWithContentDescription(description, useUnmergedTree = true).fetchSemanticsNodes()
            .filter { it.boundsInRoot.width > 0 && it.boundsInRoot.height > 0 }
            .sortedBy { it.positionInRoot.y }.map { it.size }
    }

    private fun frame() {
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }

    private fun sampleFrames(count: Int, expected: List<IntSize>): List<List<IntSize>> = List(count) { index ->
        frame()
        visiblePhotos().also { assertEquals("Visible frame $index", expected, it) }
    }.distinct()

    private suspend fun storePhoto(
        media: MediaRepository, name: String, width: Int, height: Int, displaySize: IntSize, legacyCloud: Boolean = false,
    ): Photo {
        val file = files.newFile("$name.png")
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally {
            bitmap.recycle()
        }
        val bytes = ImageBytes { output -> file.inputStream().use { it.copyTo(output) } }
        val reference = if (legacyCloud) {
            val hash = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
            val cloud = "minechat-media://v1/r2-${"a".repeat(64)}/$hash"
            media.restoreOriginal(media.registerImage(cloud), bytes)
            cloud
        } else media.importImage(bytes, file.name)
        return Photo(reference, MediaImageInfo(name, file, width = width, height = height), displaySize)
    }

    private val context by lazy { ApplicationProvider.getApplicationContext<Context>() }

    private fun repositoryContext(): Context {
        val root = files.newFolder()
        return object : ContextWrapper(context) {
            override fun getFilesDir(): File = root.resolve("files").apply { mkdirs() }
            override fun getNoBackupFilesDir(): File = root.resolve("no-backup").apply { mkdirs() }
        }
    }

    private fun <T> withRepository(appContext: Context, block: (MediaRepository, SettingsRepository) -> T): T {
        val app = koinApplication {
            androidContext(appContext)
            modules(repositoryModule)
        }
        return try {
            block(app.koin.get(), app.koin.get())
        } finally {
            app.close()
        }
    }

    private data class Photo(val reference: String, val info: MediaImageInfo, val displaySize: IntSize)
}
