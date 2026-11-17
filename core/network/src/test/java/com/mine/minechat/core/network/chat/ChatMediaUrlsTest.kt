package com.mine.minechat.core.network.chat

import com.mine.minechat.core.domain.attachment.ImageBytes
import com.mine.minechat.core.domain.repository.MediaImageEntry
import com.mine.minechat.core.domain.repository.MediaLink
import com.mine.minechat.core.domain.repository.MediaRepository
import com.mine.minechat.core.domain.repository.MediaSettings
import com.mine.minechat.core.model.ChatStreamRequest
import com.mine.minechat.core.model.PromptImage
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import java.io.File
import java.io.OutputStream
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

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
        val oldCloud = "minechat-media://v1/storage/asset"
        val external = "https://example.com/existing.png"
        val prepared = request("different-model", oldCloud, external).prepareMediaUrls(media)

        assertEquals(listOf(oldCloud, external), media.downloads)
        assertTrue(prepared.request.messages.single().images.all { it.url.startsWith("file:///") })
        assertTrue(media.uploads.isEmpty())
        assertFalse(prepared.signed)
    }

    private fun request(modelKey: String, vararg images: String) = ChatStreamRequest(
        messages = listOf(PromptMessage("user", emptyList(), images = images.map(::PromptImage))),
        modelId = "same-wire-id",
        provider = Provider("provider", "Provider", ProviderType.OpenAI),
        modelKey = modelKey,
    )

    private class RecordingMedia : MediaRepository {
        val uploads = mutableListOf<String>()
        val downloads = mutableListOf<String>()
        override val settings = MutableStateFlow(MediaSettings())
        override suspend fun usesImageUrls(provider: Provider, modelKey: String, wireId: String) = modelKey == "enabled"
        override suspend fun outboundImageUrl(reference: String): String = Signed.also { uploads.add(reference) }
        override suspend fun saveLocal(reference: String): File = File(System.getProperty("java.io.tmpdir"), "original.png")
            .also { downloads.add(reference) }
        override suspend fun connectR2(endpoint: String, bucket: String, accessKey: String, secret: String) = unused()
        override suspend fun pair(gateway: String, code: String) = unused()
        override suspend fun testConnection() = unused()
        override suspend fun setCloudOutput(enabled: Boolean) = unused()
        override suspend fun setImageUrls(provider: Provider, modelKey: String, wireId: String, enabled: Boolean) = unused()
        override suspend fun storeGeneratedImage(image: ImageBytes, description: String) = unused()
        override fun images() = emptyFlow<List<MediaImageEntry>>()
        override suspend fun imageInfo(reference: String) = unused()
        override fun imageLink(reference: String) = emptyFlow<MediaLink?>()
        override suspend fun refreshImageLink(reference: String) = unused()
        override suspend fun previewUrl(reference: String) = unused()
        override suspend fun localCopy(reference: String) = unused()
        override suspend fun restoreOriginal(reference: String, image: ImageBytes) = unused()
        override suspend fun exportBase64(reference: String, destination: OutputStream) = unused()
        override suspend fun base64Page(reference: String, page: Int) = unused()
        private fun unused(): Nothing = error("Unexpected media operation")
    }

    private companion object { const val Signed = "https://storage.example/signed.png" }
}
