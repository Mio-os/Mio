package com.mine.minechat.feature.datadetails

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.attachment.writeMediaBase64
import com.mine.minechat.core.domain.repository.MediaImageInfo
import com.mine.minechat.core.domain.repository.MediaLink
import com.mine.minechat.core.domain.repository.MediaRepository
import com.mine.minechat.core.domain.repository.MediaSettings
import com.mine.minechat.core.mediaview.MediaImagePreviewContent
import java.io.File
import java.io.OutputStream
import java.time.Instant
import java.util.Base64
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w320dp-h700dp-xhdpi")
class MediaPreviewPanelLayoutTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val files = TemporaryFolder()

    @Test fun narrowPreviewKeepsThreeRowsAndShowsOnlyTheHashPrefixInDetails() {
        val repository = PreviewMedia(originalFile())
        showPreview(repository)
        compose.onNodeWithText("未生成").assertIsDisplayed()
        compose.onNodeWithText("生成").assertIsDisplayed()
        assertActionRow("图片详情")
        compose.onNodeWithText("查看 Base64").assertDoesNotExist()
        compose.onNodeWithText("SHA-256").assertDoesNotExist()

        compose.runOnIdle { repository.links.value = MediaLink(Url, Instant.ofEpochMilli(1)) }
        compose.onNodeWithText("已过期").assertIsDisplayed()
        compose.onNodeWithText("刷新").assertIsDisplayed()
        compose.runOnIdle { repository.links.value = MediaLink(Url) }
        compose.onNodeWithText("已有链接").assertIsDisplayed()
        compose.onNodeWithText("复制").assertIsDisplayed()

        compose.onNodeWithText("图片详情").performClick()
        assertActionRow("收起详情")
        compose.onNodeWithText("原文件名").assertIsDisplayed()
        compose.onNodeWithText("photo.gif").assertIsDisplayed()
        compose.onNodeWithText("SHA-256").assertIsDisplayed()
        compose.onNodeWithText("a3f8c192…").assertIsDisplayed()
        assertTrue(center("SHA-256").y > center("导出 Base64").y)
        compose.onNodeWithText(Hash, substring = true).assertDoesNotExist()
        compose.onNodeWithText(Url, substring = true).assertDoesNotExist()
        compose.onNodeWithText("收起详情").performClick()
        compose.onNodeWithText("SHA-256").assertDoesNotExist()
        assertActionRow("图片详情")
    }

    @Test fun exportRequestsADocumentAndSavesDecodableBase64() {
        val original = originalFile()
        val destination = files.newFile("export.b64")
        val registry = SaveRequestRegistry(ApplicationProvider.getApplicationContext())
        showPreview(PreviewMedia(original), registry)

        compose.onNodeWithText("导出 Base64").performClick()
        compose.waitUntil(timeoutMillis = 5_000) { registry.request.isCompleted }
        val (code, intent) = runBlocking { registry.request.await() }
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, intent.action)
        assertEquals("text/plain", intent.type)
        assertEquals("photo.b64", intent.getStringExtra(Intent.EXTRA_TITLE))

        compose.runOnIdle { registry.dispatchResult(code, Uri.fromFile(destination)) }
        val expectedLength = Base64.getEncoder().encode(original.readBytes()).size.toLong()
        compose.waitUntil(timeoutMillis = 5_000) { destination.length() == expectedLength }
        assertArrayEquals(original.readBytes(), Base64.getDecoder().decode(destination.readBytes()))
    }

    private fun showPreview(repository: PreviewMedia, registry: SaveRequestRegistry? = null) {
        compose.setContent {
            MineChatTheme {
                if (registry == null) {
                    MediaImagePreviewContent(repository, Title, {}, Modifier.fillMaxSize())
                } else {
                    CompositionLocalProvider(LocalActivityResultRegistryOwner provides registry) {
                        MediaImagePreviewContent(repository, Title, {}, Modifier.fillMaxSize())
                    }
                }
            }
        }
        compose.onNodeWithText(Title).assertIsDisplayed()
    }

    private fun assertActionRow(detailsLabel: String) {
        val details = center(detailsLabel)
        val download = center("下载图片")
        val export = center("导出 Base64")
        assertTrue(center(Title).y < center("公网 URL").y && center("公网 URL").y < details.y)
        assertEquals(details.y, download.y, 1f)
        assertEquals(details.y, export.y, 1f)
        assertTrue(details.x < download.x && download.x < export.x)
    }

    private fun center(label: String) = compose.onNodeWithText(label).fetchSemanticsNode().boundsInRoot.center

    private fun originalFile() = files.newFile("photo.gif").apply {
        writeBytes(Base64.getDecoder().decode("R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7"))
    }

    private class PreviewMedia(private val original: File) : MediaRepository by GalleryMedia() {
        override val settings = MutableStateFlow(MediaSettings(gateway = "https://relay.example"))
        val links = MutableStateFlow<MediaLink?>(null)
        override fun imageLink(reference: String) = links
        override suspend fun imageInfo(reference: String) = MediaImageInfo(
            Title, original, sha256 = Hash, mime = "image/gif", width = 1, height = 1, originalFileName = original.name,
        )
        override suspend fun saveLocal(reference: String) = original
        override suspend fun exportBase64(reference: String, destination: OutputStream) {
            original.inputStream().use { writeMediaBase64(it, destination) }
        }
    }

    private class SaveRequestRegistry(private val context: Context) : ActivityResultRegistry(), ActivityResultRegistryOwner {
        override val activityResultRegistry: ActivityResultRegistry get() = this
        val request = CompletableDeferred<Pair<Int, Intent>>()
        override fun <I, O> onLaunch(
            requestCode: Int,
            contract: ActivityResultContract<I, O>,
            input: I,
            options: ActivityOptionsCompat?,
        ) {
            request.complete(requestCode to contract.createIntent(context, input))
        }
    }

    private companion object {
        const val Title = "image_7f2c9a41b6d8.gif"
        const val Hash = "a3f8c1920123456789abcdef0123456789abcdef0123456789abcdef0123456789"
        const val Url = "https://cdn.example/photo.gif?signature=private"
    }
}
