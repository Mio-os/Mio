package com.mine.minechat.core.network.imagegen.advanced

import com.fasterxml.jackson.core.JsonToken
import com.mine.minechat.core.domain.attachment.ImageBytes
import com.mine.minechat.core.network.imagegen.imageJsonFactory
import com.mine.minechat.core.network.imagegen.limitedImageOutput
import java.io.File
import java.io.InputStream

private val partPath = Regex("/candidates/0/content/parts/[0-9]+")
private val supported = setOf("image/png", "image/jpeg", "image/webp")

internal suspend fun <T> consumeGeminiImage(input: InputStream, cacheDir: File, deliver: suspend (ImageBytes) -> T): T {
    val scratch = File.createTempFile("gemini-image-", ".tmp", cacheDir)
    try {
        imageJsonFactory.createParser(input).use { parser ->
            var part: String? = null
            var selected = false
            var thought = false
            var received = false
            var mime: String? = null
            while (parser.nextToken() != null) {
                val path = parser.parsingContext.pathAsPointer().toString()
                if (parser.hasToken(JsonToken.START_OBJECT) && partPath.matches(path)) {
                    if (selected) { parser.skipChildren(); continue }
                    part = path; thought = false; received = false; mime = null
                } else if (part != null) {
                    when (path) {
                        "$part/thought" -> thought = parser.hasToken(JsonToken.VALUE_TRUE)
                        "$part/inlineData/mimeType" -> mime = parser.valueAsString
                        "$part/inlineData/data" -> if (parser.hasToken(JsonToken.VALUE_STRING)) {
                            received = scratch.outputStream().use { parser.readBinaryValue(limitedImageOutput(it)) > 0 }
                        }
                        part -> if (parser.hasToken(JsonToken.END_OBJECT)) {
                            selected = !thought && received && mime in supported
                            part = null
                        }
                    }
                }
            }
            check(selected) { "Gemini 未返回可展示的图片" }
        }
        return deliver(ImageBytes { output -> scratch.inputStream().use { it.copyTo(output) } })
    } finally { scratch.delete() }
}
