package com.mine.minechat.core.repository

import com.mine.minechat.core.domain.attachment.filekind.FileClassifier
import com.mine.minechat.core.domain.attachment.filekind.FileMagic
import com.mine.minechat.core.domain.repository.MediaLink
import com.mine.minechat.core.network.media.MediaGatewayError
import com.mine.minechat.core.network.media.R2Client
import com.mine.minechat.core.network.media.R2Signer
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

internal class R2MediaStore {
    private val client = R2Client()

    fun verify(signer: R2Signer) = client.checkBucket(signer)

    fun putOriginal(signer: R2Signer, hash: String, image: File) =
        client.putIfAbsent(signer, originalKey(hash), image, imageMime(image))

    fun putOutbound(signer: R2Signer, hash: String, image: File): MediaLink {
        val date = LocalDate.now(ZoneOffset.UTC)
        val key = "minechat-media/r2/outbound/$date/$hash"
        client.putIfAbsent(signer, key, image, imageMime(image))
        return sign(signer, key, 3600)
    }

    fun originalUrl(signer: R2Signer, hash: String, outbound: Boolean, verify: Boolean): MediaLink {
        val key = originalKey(hash)
        if (verify && !client.exists(signer, key)) throw MediaGatewayError(404)
        return sign(signer, key, if (outbound) 3600 else 900)
    }

    private fun sign(signer: R2Signer, key: String, duration: Int): MediaLink {
        val now = Instant.ofEpochSecond(Instant.now().epochSecond)
        return MediaLink(signer.sign("GET", key, duration, now = now), now.plusSeconds(duration.toLong()))
    }

    private fun originalKey(hash: String): String {
        require(hash.matches(Regex("[a-f0-9]{64}"))) { "R2 媒体引用无效" }
        return "minechat-media/r2/original/$hash"
    }

    private fun imageMime(file: File): String {
        val mime = FileMagic.sniff(FileClassifier.readHead(file, 32))?.mime
        check(mime in setOf("image/png", "image/jpeg", "image/gif", "image/webp")) { "无法识别图片格式" }
        return requireNotNull(mime)
    }
}
