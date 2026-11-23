package com.mine.mio.core.repository

import com.mine.mio.core.domain.repository.MediaLink
import com.mine.mio.core.domain.repository.MediaReferencePrefix
import com.mine.mio.core.network.media.MediaGatewayClient
import com.mine.mio.core.network.media.R2Signer
import java.io.File

internal data class MediaLease(
    val link: MediaLink,
    val hash: String,
    val size: Long? = null,
    val mime: String? = null,
)

internal class MediaCloudObjects(
    private val r2: R2MediaStore,
    private val r2Signer: (String) -> R2Signer,
) {
    fun putOriginal(storage: String, file: File, hash: String, @Suppress("UNUSED_PARAMETER") repair: Boolean = false): String {
        validateSize(file.length())
        requireR2(storage)
        r2.putOriginal(r2Signer(storage), hash, file)
        return "$MediaReferencePrefix$storage/$hash"
    }

    fun putOutbound(storage: String, file: File, hash: String, @Suppress("UNUSED_PARAMETER") repair: Boolean): MediaLink {
        validateSize(file.length())
        requireR2(storage)
        return r2.putOutbound(r2Signer(storage), hash, file)
    }

    fun lease(reference: String, outbound: Boolean = false, verify: Boolean = false): MediaLease {
        val (storage, asset) = cloudIds(reference)
        requireR2(storage)
        return MediaLease(r2.originalUrl(r2Signer(storage), asset, outbound, verify), asset)
    }

    private fun requireR2(storage: String) {
        require(storage.startsWith("r2-")) { "请先连接 Cloudflare R2" }
    }

    private fun validateSize(size: Long) =
        require(size in 1..MediaGatewayClient.MaxImageBytes) { "图片为空或体积超限" }
}

internal fun cloudIds(reference: String): Pair<String, String> {
    require(reference.startsWith(MediaReferencePrefix)) { "媒体引用无效" }
    val ids = reference.removePrefix(MediaReferencePrefix).split('/')
    require(ids.size == 2 && ids.all(::validMediaId)) { "媒体引用无效" }
    return ids[0] to ids[1]
}

internal fun validMediaId(value: String): Boolean = value.matches(Regex("[a-zA-Z0-9_-]{1,128}"))
