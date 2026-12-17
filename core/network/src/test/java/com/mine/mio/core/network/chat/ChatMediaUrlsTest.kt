package com.mine.mio.core.network.chat

import com.mine.mio.core.domain.attachment.ImageBytes
import com.mine.mio.core.domain.repository.MediaImageEntry
import com.mine.mio.core.domain.repository.LibraryImageReferencePrefix
import com.mine.mio.core.domain.repository.MediaImageDeleted
import com.mine.mio.core.domain.repository.MediaRelayNotConfigured
import com.mine.mio.core.domain.repository.MediaLink
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.domain.repository.MediaSettings
import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.PromptImage
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import java.io.File
import java.io.OutputStream
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.Test
import okio.Buffer

class ChatMediaUrlsTest {
    @Test
    fun optedInModelUsesExistingHttpsAndSignsOnlyEachUnresolvedImageOnce() = runBlocking {
        val media = RecordingMedia()
        val external = "https://example.com/existing.png"
        val local = "file:///media/original.png"
        val prepared = request("enabled", external, local, local).prepareMediaUrls(media)

        assertEquals(listOf(external, Signed, Signed), prepared.request.messages.single().images.map { it.url })
        assertEquals(listOf(local), media.uploads)
        assertTrue(prepared.signed)
    }

    @Test
    fun modelWithSameWireNameCanRemainInlineAndResolveOldCloudImages() = runBlocking {
        val media = RecordingMedia()
        val oldCloud = "mio-media://v1/storage/asset"
        val external = "https://example.com/existing.png"
        val prepared = request("different-model", oldCloud, external).prepareMediaUrls(media)

        assertEquals(listOf(oldCloud, external), media.downloads)
        assertTrue(prepared.request.messages.single().images.all { it.url.startsWith("file:///") })
        assertTrue(media.uploads.isEmpty())
        assertFalse(prepared.signed)
    }

    @Test fun missingRelayFallsBackForOldFile() = missingRelayFallback("file:///media/photo.png")
    @Test fun missingRelayFallsBackForGalleryAsset() = missingRelayFallback("mio-image://v1/photo")
    @Test fun missingRelayFallsBackForPickerUri() = missingRelayFallback("content://picker/photo")

    private fun missingRelayFallback(source: String) = runBlocking {
        val media = RecordingMedia(relayFailure = MediaRelayNotConfigured())
        val prepared = request("enabled", source, source).prepareMediaUrls(media)
        assertTrue(prepared.request.messages.single().images.all { it.url.startsWith("file:///") })
        assertEquals(listOf(source), media.uploads)
        assertEquals(listOf(source), media.downloads)
        assertFalse(prepared.signed)
    }

    @Test
    fun publicLinkAndInlineFallbackCanCoexistInSameRequest() = runBlocking {
        val media = RecordingMedia(relayFailure = MediaRelayNotConfigured())
        val external = "https://example.com/existing.png"
        val local = LibraryImageReferencePrefix + "photo"
        val prepared = request("enabled", external, local).prepareMediaUrls(media)
        val images = prepared.request.messages.single().images
        assertEquals(external, images.first().url)
        assertTrue(images.last().url.startsWith("file:///"))
        assertTrue(prepared.signed)
    }

    @Test
    fun configuredRelayErrorIsNotTreatedAsMissingConfiguration() {
        val expected = IllegalStateException("upload failed")
        val media = RecordingMedia(relayFailure = expected)
        val error = assertThrows<IllegalStateException> {
            runBlocking { request("enabled", LibraryImageReferencePrefix + "photo").prepareMediaUrls(media) }
        }
        assertEquals(expected, error)
        assertTrue(media.downloads.isEmpty())
    }

    @Test
    fun historicDeletedImageIsOmittedButSelectingADeliberatelyDeletedImageFails() {
        val removed = LibraryImageReferencePrefix + "removed"
        val media = RecordingMedia(deleted = setOf(removed))
        val current = request("enabled", "https://example.com/existing.png")
        val historic = PromptMessage("user", listOf("old text"), images = listOf(PromptImage(removed)))
        runBlocking {
            val prepared = current.copy(messages = listOf(historic) + current.messages).prepareMediaUrls(media)
            assertEquals(historic.copy(images = emptyList()), prepared.request.messages.first())
        }
        assertThrows<MediaImageDeleted> {
            runBlocking { request("enabled", removed).prepareMediaUrls(media) }
        }
        assertTrue(media.uploads.isEmpty())
    }

    @Test
    fun deletedImageOnlyHistoryKeepsANonemptyUserTurn() = runBlocking {
        val removed = LibraryImageReferencePrefix + "removed"
        val current = request("enabled", "https://example.com/existing.png")
        val history = PromptMessage("user", emptyList(), images = listOf(PromptImage(removed)))
        val media = RecordingMedia(deleted = setOf(removed))
        val prepared = current.copy(messages = listOf(history) + current.messages).prepareMediaUrls(media)
        assertEquals(listOf("图片已删除"), prepared.request.messages.first().texts)
        assertTrue(prepared.request.messages.first().images.isEmpty())
    }

    @Test
    fun fallbackProducesRealDataUrlForBothOpenAiFormats() = runBlocking {
        val file = java.nio.file.Files.createTempFile("gallery-send", ".gif").toFile()
        try {
            file.writeBytes(java.util.Base64.getDecoder().decode(
                "R0lGODlhAQABAAAAACwAAAAAAQABAAA=",
            ))
            val source = LibraryImageReferencePrefix + "photo"
            val media = RecordingMedia(relayFailure = MediaRelayNotConfigured(), localFile = file)
            val prepared = request("enabled", source).prepareMediaUrls(media)
            val encoded = imageUrls(prepared.request.messages.single()).single()
            assertTrue(encoded.startsWith("data:image/gif;base64,"))
            assertTrue(java.util.Base64.getDecoder().decode(encoded.substringAfter(',')).contentEquals(file.readBytes()))
            for (format in listOf(OpenAiStreamFormat, OpenAiResponsesStreamFormat)) {
                val body = Buffer().apply { requireNotNull(format.buildRequest(prepared.request).body).writeTo(this) }
                assertTrue(body.readUtf8().contains(encoded))
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun signedMediaContentEndpointUnwrapsSafeRefAndRejectsTraversalPayloads() = runBlocking {
        val file = java.nio.file.Files.createTempFile("signed-media", ".gif").toFile()
        try {
            file.writeBytes(java.util.Base64.getDecoder().decode("R0lGODlhAQABAAAAACwAAAAAAQABAAA="))
            val media = RecordingMedia(localFile = file)
            // 正例：/api/v1/media/content?ref=...&sig=... 解包为 mio-image://v1/photo 并正常编码
            val signedPath = "/api/v1/media/content?ref=mio-image%3A%2F%2Fv1%2Fphoto&sig=open"
            val prepared = request("different-model", signedPath).prepareMediaUrls(media)
            assertEquals(listOf("mio-image://v1/photo"), media.downloads)
            assertTrue(prepared.request.messages.single().images.single().url.startsWith("file:///"))

            // 反例：路径穿越、缺失 ref 与非法前缀全部拦截，严禁进入 MediaRepository 或读盘
            val attackMedia = RecordingMedia(localFile = file)
            val attacks = listOf(
                "/api/v1/media/content?ref=..%2F..%2Fsecret.txt&sig=open",
                "/api/v1/media/content?ref=mio-image%3A%2F%2Fv1%2F..%2Fsecret.txt",
                "/api/v1/media/content?sig=open",
                "mio-image://v1/../../secret.txt",
            )
            val attackReq = ChatStreamRequest(
                messages = listOf(
                    PromptMessage("user", listOf("安全文本"), images = attacks.map(::PromptImage)),
                ),
                modelId = "same-wire-id",
                provider = Provider("provider", "Provider", ProviderType.OpenAI),
                modelKey = "different-model",
            )
            val cleaned = attackReq.prepareMediaUrls(attackMedia)
            assertTrue(cleaned.request.messages.single().images.isEmpty())
            assertEquals(listOf("安全文本"), cleaned.request.messages.single().texts)
            assertTrue(attackMedia.downloads.isEmpty())
            assertTrue(attackMedia.uploads.isEmpty())

            // 反例：file:// 含 `..` 穿越片段时 ImageEncoder 必须拒收
            assertEquals(null, ImageEncoder.encode("file:///tmp/sub/../secret.gif"))
        } finally {
            file.delete()
        }
    }

    private fun request(modelKey: String, vararg images: String) = ChatStreamRequest(
        messages = listOf(PromptMessage("user", emptyList(), images = images.map(::PromptImage))),
        modelId = "same-wire-id",
        provider = Provider("provider", "Provider", ProviderType.OpenAI),
        modelKey = modelKey,
    )

    private class RecordingMedia(
        private val relayFailure: Exception? = null,
        private val deleted: Set<String> = emptySet(),
        private val localFile: File = File(System.getProperty("java.io.tmpdir"), "original.png"),
    ) : MediaRepository {
        val uploads = mutableListOf<String>()
        val downloads = mutableListOf<String>()
        override val settings = MutableStateFlow(MediaSettings())
        override suspend fun usesImageUrls(provider: Provider, modelKey: String, wireId: String) = modelKey == "enabled"
        override suspend fun outboundImageUrl(reference: String): String {
            uploads += reference
            relayFailure?.let { throw it }
            return Signed
        }
        override suspend fun isImageDeleted(reference: String) = reference in deleted
        override suspend fun saveLocal(reference: String): File = localFile.also { downloads.add(reference) }
        override suspend fun connectR2(endpoint: String, bucket: String, accessKey: String, secret: String) = unused()
        override suspend fun testConnection() = unused()
        override suspend fun setCloudOutput(enabled: Boolean) = unused()
        override suspend fun setImageUrls(provider: Provider, modelKey: String, wireId: String, enabled: Boolean) = unused()
        override suspend fun storeGeneratedImage(image: ImageBytes, description: String) = unused()
        override fun images() = emptyFlow<List<MediaImageEntry>>()
        override suspend fun imageInfo(reference: String) = unused()
        override fun imageLink(reference: String) = emptyFlow<MediaLink?>()
        override fun observeImageStorage() = unused()
        override suspend fun refreshImageLink(reference: String) = unused()
        override suspend fun previewUrl(reference: String) = unused()
        override suspend fun localCopy(reference: String) = unused()
        override suspend fun restoreOriginal(reference: String, image: ImageBytes) = unused()
        override suspend fun exportBase64(reference: String, destination: OutputStream) = unused()
        private fun unused(): Nothing = error("Unexpected media operation")
    }

    private companion object { const val Signed = "https://storage.example/signed.png" }
}
