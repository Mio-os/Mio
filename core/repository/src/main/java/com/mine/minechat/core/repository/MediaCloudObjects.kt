package com.mine.minechat.core.repository

import com.mine.minechat.core.domain.repository.MediaLink
import com.mine.minechat.core.domain.repository.MediaReferencePrefix
import com.mine.minechat.core.network.media.MediaGatewayClient
import com.mine.minechat.core.network.media.MediaGatewayClient.Companion.field
import com.mine.minechat.core.network.media.MediaGatewayError
import com.mine.minechat.core.network.media.R2Signer
import java.io.File
import java.time.Instant
import java.util.UUID
import kotlinx.serialization.json.JsonObject

internal data class MediaLease(
    val link: MediaLink,
    val hash: String,
    val size: Long? = null,
    val mime: String? = null,
)

internal class MediaCloudObjects(
    private val client: MediaGatewayClient,
    private val r2: R2MediaStore,
    private val r2Signer: (String) -> R2Signer,
    private val connection: (String) -> Pair<String, String>,
) {
    fun putOriginal(storage: String, file: File, hash: String, repair: Boolean = false): String {
        validateSize(file.length())
        if (storage.startsWith("r2-")) {
            r2.putOriginal(r2Signer(storage), hash, file)
            return "$MediaReferencePrefix$storage/$hash"
        }
        val (gateway, token) = connection(storage)
        val id = upload(gateway, token, file, hash, "original", repair).field("assetId")
        val reference = "$MediaReferencePrefix$storage/$id"
        client.bind(gateway, token, id, reference)
        return reference
    }

    fun putOutbound(storage: String, file: File, hash: String, repair: Boolean): MediaLink {
        validateSize(file.length())
        if (storage.startsWith("r2-")) return r2.putOutbound(r2Signer(storage), hash, file)
        val (gateway, token) = connection(storage)
        fun lease(forceUpload: Boolean): MediaLink {
            val id = upload(gateway, token, file, hash, "outbound", forceUpload).field("assetId")
            return client.lease(gateway, token, id, "outbound").toLease().link.also {
                if (!client.objectAvailable(it.url)) throw MediaGatewayError(404)
            }
        }
        return if (repair) lease(true) else repairMissing({ lease(false) }, { lease(true) })
    }

    fun lease(reference: String, outbound: Boolean = false, verify: Boolean = false): MediaLease {
        val (storage, asset) = cloudIds(reference)
        if (storage.startsWith("r2-")) {
            return MediaLease(r2.originalUrl(r2Signer(storage), asset, outbound, verify), asset)
        }
        val (gateway, token) = connection(storage)
        val lease = client.lease(gateway, token, asset, if (outbound) "outbound" else "preview").toLease()
        if (verify && !client.objectAvailable(lease.link.url)) throw MediaGatewayError(404)
        return lease
    }

    private fun upload(
        gateway: String, token: String, file: File, hash: String, purpose: String, repair: Boolean,
    ): JsonObject {
        val size = file.length()
        // A repair streams the original even if a ready row still points to the missing object.
        val reservation = client.reserve(gateway, token, UUID.randomUUID().toString(),
            hash.takeUnless { repair }, size, purpose)
        val asset = if (reservation.field("assetId").isNotEmpty()) reservation
        else client.upload(gateway, token, reservation.field("uploadId"), file)
        check(asset.field("sha256") == hash && asset.field("size").toLongOrNull() == size) { "网关媒体校验失败" }
        return asset
    }

    private fun validateSize(size: Long) =
        require(size in 1..MediaGatewayClient.MaxImageBytes) { "图片为空或体积超限" }

    private fun JsonObject.toLease(): MediaLease {
        val url = field("url")
        val hash = field("sha256")
        val size = field("size").toLongOrNull()
        check(url.startsWith("https://") && hash.matches(Regex("[a-f0-9]{64}")) &&
            size != null && size in 1..MediaGatewayClient.MaxImageBytes) { "网关返回了无效的媒体信息" }
        return MediaLease(MediaLink(url, Instant.parse(field("expiresAt"))), hash, size, field("mime"))
    }
}

internal fun cloudIds(reference: String): Pair<String, String> {
    require(reference.startsWith(MediaReferencePrefix)) { "媒体引用无效" }
    val ids = reference.removePrefix(MediaReferencePrefix).split('/')
    require(ids.size == 2 && ids.all(::validMediaId)) { "媒体引用无效" }
    return ids[0] to ids[1]
}

internal fun validMediaId(value: String): Boolean = value.matches(Regex("[a-zA-Z0-9_-]{1,128}"))
