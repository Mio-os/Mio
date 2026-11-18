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

data class MediaImageSize(val width: Int, val height: Int) {
    init { require(width > 0 && height > 0) }

    val aspectRatio: Float get() = width.toFloat() / height

    companion object {
        fun from(width: Int?, height: Int?): MediaImageSize? =
            if (width != null && width > 0 && height != null && height > 0) MediaImageSize(width, height) else null
    }
}

data class MediaImageEntry(
    val reference: String,
    val time: Long? = null,
    val size: MediaImageSize? = null,
    val creation: com.mine.minechat.core.model.generation.ImageCreationSource? = null,
)

data class GalleryImageStorage(val count: Int, val localBytes: Long)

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
    val deleted: Boolean = false,
    val originalFileName: String? = null,
) {
    val size: MediaImageSize? get() = MediaImageSize.from(width, height)
    val aspectRatio: Float? get() = size?.aspectRatio
}

enum class MediaImageTime { Created, Message, Modified }
class MediaOriginalMissing : IllegalStateException()
class MediaImageDeleted : IllegalStateException("图片已删除")
class MediaRelayNotConfigured : IllegalStateException("请先配置媒体存储")

data class StoredMediaImage(val reference: String, val file: File)

interface MediaRepository {
    val settings: StateFlow<MediaSettings>
    suspend fun connectR2(endpoint: String, bucket: String, accessKey: String, secret: String)
    suspend fun pair(gateway: String, code: String)
    suspend fun testConnection()
    suspend fun setCloudOutput(enabled: Boolean)
    suspend fun usesImageUrls(provider: Provider, modelKey: String, wireId: String): Boolean
    suspend fun setImageUrls(provider: Provider, modelKey: String, wireId: String, enabled: Boolean)
    suspend fun outboundImageUrl(reference: String): String
    suspend fun storeGeneratedImage(image: ImageBytes, description: String): StoredMediaImage
    suspend fun publishCreation(image: ImageBytes, source: com.mine.minechat.core.model.generation.ImageCreationSource): StoredMediaImage =
        storeGeneratedImage(image, source.prompt)
    suspend fun importImage(image: ImageBytes, name: String): String = error("图库不可用")
    suspend fun registerImage(reference: String): String = reference
    suspend fun retainExistingImages() = Unit
    suspend fun ownsLocalImage(file: File): Boolean = false
    fun observeImageDeleted(reference: String): Flow<Boolean> = kotlinx.coroutines.flow.flowOf(false)
    suspend fun isImageDeleted(reference: String): Boolean = false
    suspend fun deleteImages(references: Set<String>): Int = error("图库不可用")
    suspend fun countReferencingSessions(references: Set<String>): Int = 0
    suspend fun unreferencedImages(references: Set<String>): Set<String> = references
    fun images(): Flow<List<MediaImageEntry>>
    /** Reads recorded sizes for these references without loading their originals. */
    suspend fun savedImageSizes(references: Set<String>): Map<String, MediaImageSize> = emptyMap()
    suspend fun imageInfo(reference: String): MediaImageInfo
    fun imageLink(reference: String): Flow<MediaLink?>
    suspend fun refreshImageLink(reference: String): MediaLink
    suspend fun previewUrl(reference: String): String
    suspend fun localCopy(reference: String): File?
    suspend fun saveLocal(reference: String): File
    suspend fun restoreOriginal(reference: String, image: ImageBytes): File
    fun observeImageStorage(): Flow<GalleryImageStorage>
    suspend fun exportBase64(reference: String, destination: OutputStream)
}

const val LibraryImageReferencePrefix = "minechat-image://v1/"
const val MediaReferencePrefix = "minechat-media://v1/"
