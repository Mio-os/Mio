package com.mine.minechat.core.domain.repository

import kotlinx.coroutines.flow.StateFlow
import java.io.File
import com.mine.minechat.core.domain.attachment.ImageBytes

data class MediaSettings(
    val gateway: String = "",
    val cloudOutput: Boolean = false,
    val outboundEndpoint: String = "",
    val outboundModel: String = "",
    val r2Endpoint: String = "",
    val r2Bucket: String = "",
)

interface MediaRepository {
    val settings: StateFlow<MediaSettings>
    suspend fun connectR2(endpoint: String, bucket: String, accessKey: String, secret: String)
    suspend fun pair(gateway: String, code: String)
    suspend fun setCloudOutput(enabled: Boolean)
    suspend fun setOutbound(endpoint: String, model: String)
    suspend fun outboundImageUrl(reference: String): String
    suspend fun storeCloudImage(image: ImageBytes): String
    suspend fun previewUrl(reference: String): String
    suspend fun localCopy(reference: String): File?
    suspend fun saveLocal(reference: String): File
    suspend fun exportBase64(reference: String, destination: java.io.OutputStream)
}

const val MediaReferencePrefix = "minechat-media://v1/"
