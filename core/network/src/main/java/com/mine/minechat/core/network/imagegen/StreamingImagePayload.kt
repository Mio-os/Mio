package com.mine.minechat.core.network.imagegen

import com.fasterxml.jackson.core.JsonFactory
import com.fasterxml.jackson.core.JsonToken
import com.fasterxml.jackson.core.StreamReadConstraints
import com.mine.minechat.core.domain.attachment.ImageBytes
import java.io.FilterOutputStream
import java.io.InputStream
import java.io.OutputStream

private const val MaxEncodedResponse = 30L * 1024 * 1024
internal const val MaxGeneratedImage = 20L * 1024 * 1024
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
                val size = parser.readBinaryValue(limitedImageOutput(output))
                check(size > 0) { "生图响应 Base64 为空" }
                while (parser.nextToken() != null) parser.skipChildren()
            })
            "/data/0/url" -> primaryUrl = parser.text.takeIf(String::isNotBlank)
            "/images/0/url" -> fallbackUrl = parser.text.takeIf(String::isNotBlank)
        }
    }
    consume(remote(primaryUrl ?: fallbackUrl ?: error("生图响应缺图片字段")))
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
