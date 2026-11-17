package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.domain.attachment.ImageBytes
import com.mine.minechat.core.model.Provider
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.io.OutputStream
import java.time.Instant

data class MediaSettings(
    val gateway: String = "",
    val cloudOutput: Boolean = false,
    val r2Endpoint: String = "",
    val r2Bucket: String = "",
) {
    val connected: Boolean get() = gateway.isNotBlank() || r2Bucket.isNotBlank()
}

data class MediaImageEntry(val reference: String, val time: Long? = null)

data class MediaLink(val url: String, val expiresAt: Instant? = null) {
    fun isCurrent(now: Instant = Instant.now()): Boolean = expiresAt?.isAfter(now) != false
    override fun toString(): String = "MediaLink(expiresAt=$expiresAt)"
}

data class MediaImageInfo(
    val title: String,
    val localFile: File?,
    val sha256: String? = null,
    val mime: String? = null,
    val sizeBytes: Long? = null,
    val width: Int? = null,
    val height: Int? = null,
    val time: Long? = null,
    val timeKind: MediaImageTime? = null,
    val description: String? = null,
    val hasCloudObject: Boolean = false,
    val sourceUrl: String? = null,
) {
    val aspectRatio: Float? get() = if (width != null && height != null) width.toFloat() / height else null
}

enum class MediaImageTime { Created, Message, Modified }
class MediaOriginalMissing : IllegalStateException()

interface MediaRepository {
    val settings: StateFlow<MediaSettings>
    suspend fun connectR2(endpoint: String, bucket: String, accessKey: String, secret: String)
    suspend fun pair(gateway: String, code: String)
    suspend fun testConnection()
    suspend fun setCloudOutput(enabled: Boolean)
    suspend fun usesImageUrls(provider: Provider, modelKey: String, wireId: String): Boolean
    suspend fun setImageUrls(provider: Provider, modelKey: String, wireId: String, enabled: Boolean)
    suspend fun outboundImageUrl(reference: String): String
    suspend fun storeGeneratedImage(image: ImageBytes, description: String): File
    fun images(): Flow<List<MediaImageEntry>>
    suspend fun imageInfo(reference: String): MediaImageInfo
    fun imageLink(reference: String): Flow<MediaLink?>
    suspend fun refreshImageLink(reference: String): MediaLink
    suspend fun previewUrl(reference: String): String
    suspend fun localCopy(reference: String): File?
    suspend fun saveLocal(reference: String): File
    suspend fun restoreOriginal(reference: String, image: ImageBytes): File
    suspend fun exportBase64(reference: String, destination: OutputStream)
    suspend fun base64Page(reference: String, page: Int): String
}

const val MediaReferencePrefix = "minechat-media://v1/"
const val MediaBase64PageBytes = 3 * 512
