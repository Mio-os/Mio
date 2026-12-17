package com.mine.mio.core.network.imagegen

import com.fasterxml.jackson.core.JsonFactory
import com.fasterxml.jackson.core.JsonToken
import com.fasterxml.jackson.core.StreamReadConstraints
import com.mine.mio.core.domain.attachment.ImageBytes
import com.mine.mio.core.domain.attachment.filekind.FileKind
import com.mine.mio.core.domain.attachment.filekind.FileMagic
import java.io.FilterOutputStream
import java.io.InputStream
import java.io.OutputStream

private const val MaxEncodedResponse = 30L * 1024 * 1024
private const val ImageMagicHeadLimit = 32
internal const val MaxGeneratedImage = 20L * 1024 * 1024
internal const val CorruptImageErrorMessage = "上游返回的图片数据损坏或格式不受支持"
private val SupportedGeneratedImageMimes = setOf(
    "image/png", "image/jpeg", "image/gif", "image/webp", "image/bmp", "image/avif", "image/heic",
)
private val ValidBmpDibSizes = setOf(12L, 40L, 52L, 56L, 108L, 124L)

internal val imageJsonFactory = JsonFactory.builder()
    .streamReadConstraints(StreamReadConstraints.builder()
        .maxDocumentLength(MaxEncodedResponse)
        .maxNestingDepth(40)
        .maxStringLength(8192)
        .build())
    .build()

internal suspend fun <T> consumeGeneratedImage(
    input: InputStream,
    remote: (String) -> ImageBytes,
    consume: suspend (ImageBytes) -> T,
): T = imageJsonFactory.createParser(input).use { parser ->
    var primaryUrl: String? = null
    var fallbackUrl: String? = null
    while (parser.nextToken() != null) {
        if (!parser.hasToken(JsonToken.VALUE_STRING)) continue
        when (parser.parsingContext.pathAsPointer().toString()) {
            "/data/0/b64_json" -> return@use consume(ImageBytes { output ->
                val validated = ValidatingImageOutputStream(limitedImageOutput(output))
                val size = parser.readBinaryValue(validated)
                check(size > 0) { "生图响应 Base64 为空" }
                validated.finish()
                while (parser.nextToken() != null) parser.skipChildren()
            })
            "/data/0/url" -> primaryUrl = parser.text.takeIf(String::isNotBlank)
            "/images/0/url" -> fallbackUrl = parser.text.takeIf(String::isNotBlank)
        }
    }
    consume(remote(primaryUrl ?: fallbackUrl ?: error("生图响应缺图片字段")))
}

// 严格按图片文件魔数校验字节头（对齐 Rust sniff_valid_image_mime）：支持 PNG / JPEG / GIF / WebP / BMP / AVIF / HEIC。
internal fun sniffValidGeneratedImageMime(head: ByteArray): String? {
    FileMagic.sniff(head)?.takeIf { it.kind == FileKind.Image && it.mime in SupportedGeneratedImageMimes }?.let {
        return it.mime
    }
    if (isValidBmpHeader(head)) return "image/bmp"
    return null
}

internal fun requireValidGeneratedImageBytes(head: ByteArray): String =
    sniffValidGeneratedImageMime(head) ?: error(CorruptImageErrorMessage)

private fun isValidBmpHeader(bytes: ByteArray): Boolean {
    if (bytes.size < 26 || bytes[0] != 'B'.code.toByte() || bytes[1] != 'M'.code.toByte()) return false
    val declaredSize = readLeUInt32(bytes, 2)
    val pixelOffset = readLeUInt32(bytes, 10)
    val dibSize = readLeUInt32(bytes, 14)
    return declaredSize >= 26L && pixelOffset >= 26L && dibSize in ValidBmpDibSizes
}

private fun readLeUInt32(bytes: ByteArray, offset: Int): Long =
    (bytes[offset].toLong() and 0xFF) or
        ((bytes[offset + 1].toLong() and 0xFF) shl 8) or
        ((bytes[offset + 2].toLong() and 0xFF) shl 16) or
        ((bytes[offset + 3].toLong() and 0xFF) shl 24)

// 流式魔数守卫：先缓存前 32 字节核验合法图片头，未通过即失败关闭抛错且零脏字节落盘，通过后直通流式写出。
internal class ValidatingImageOutputStream(output: OutputStream) : FilterOutputStream(output) {
    private val head = ByteArray(ImageMagicHeadLimit)
    private var headLen = 0
    private var validated = false

    override fun write(value: Int) {
        if (validated) {
            out.write(value)
            return
        }
        head[headLen++] = value.toByte()
        if (headLen == ImageMagicHeadLimit) validateAndFlushHead()
    }

    override fun write(bytes: ByteArray, offset: Int, length: Int) {
        if (length <= 0) return
        if (validated) {
            out.write(bytes, offset, length)
            return
        }
        val need = (ImageMagicHeadLimit - headLen).coerceAtMost(length)
        System.arraycopy(bytes, offset, head, headLen, need)
        headLen += need
        if (headLen == ImageMagicHeadLimit) {
            validateAndFlushHead()
            val rest = length - need
            if (rest > 0) out.write(bytes, offset + need, rest)
        }
    }

    fun finish() {
        if (!validated) validateAndFlushHead()
        out.flush()
    }

    private fun validateAndFlushHead() {
        requireValidGeneratedImageBytes(head.copyOf(headLen))
        validated = true
        if (headLen > 0) out.write(head, 0, headLen)
    }
}

internal fun limitedImageOutput(output: OutputStream): OutputStream = object : FilterOutputStream(output) {
    private var total = 0L
    private fun count(size: Int) {
        total += size
        check(total <= MaxGeneratedImage) { "生成图片体积超过 20 MiB" }
    }

    override fun write(value: Int) {
        count(1)
        out.write(value)
    }

    override fun write(bytes: ByteArray, offset: Int, length: Int) {
        count(length)
        out.write(bytes, offset, length)
    }
}
