package com.mine.minechat.core.repository

import com.mine.minechat.core.domain.attachment.ImageBytes
import com.mine.minechat.core.domain.attachment.filekind.FileClassifier
import com.mine.minechat.core.domain.attachment.filekind.FileMagic
import com.mine.minechat.core.network.media.MediaGatewayClient
import com.mine.minechat.core.network.media.R2Client
import com.mine.minechat.core.network.media.R2Signer
import java.io.File
import java.io.FilterOutputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.time.LocalDate
import java.time.ZoneOffset

internal class R2MediaStore(private val temporaryDirectory: File) {
    private val client = R2Client()

    fun verify(host: String, bucket: String, accessKey: String, secret: String) =
        client.checkBucket(host, bucket, accessKey, secret)

    fun putOriginal(signer: R2Signer, image: ImageBytes): String {
        // R2 requires a length before PUT. Stage privately to compute the hash and retain a stable body for the request.
        val temporary = File.createTempFile("r2-image-", ".tmp", temporaryDirectory)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            temporary.outputStream().use { destination ->
                val output = object : FilterOutputStream(DigestOutputStream(destination, digest)) {
                    private var bytes = 0L
                    private fun count(length: Int) {
                        bytes += length
                        check(bytes <= MediaGatewayClient.MaxImageBytes) { "图片体积超限" }
                    }

                    override fun write(value: Int) {
                        count(1)
                        out.write(value)
                    }

                    override fun write(buffer: ByteArray, offset: Int, length: Int) {
                        count(length)
                        out.write(buffer, offset, length)
                    }
                }
                image.writeTo(output)
            }
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            client.putIfAbsent(signer, originalKey(hash), temporary, imageMime(temporary))
            return hash
        } finally {
            temporary.delete()
        }
    }

    fun putOutbound(signer: R2Signer, hash: String, image: File): String {
        val date = LocalDate.now(ZoneOffset.UTC)
        val key = "minechat-media/r2/outbound/$date/$hash"
        client.putIfAbsent(signer, key, image, imageMime(image))
        return signer.sign("GET", key, 3600)
    }

    fun originalUrl(signer: R2Signer, hash: String, outbound: Boolean): String =
        signer.sign("GET", originalKey(hash), if (outbound) 3600 else 900)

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
