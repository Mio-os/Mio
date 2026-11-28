package com.mine.mio.core.repository

import com.mine.mio.core.domain.repository.MediaLink
import com.mine.mio.core.repository.util.AtomicFileIo
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.time.Instant

/** Share links stay in private device storage and outside the media backup. */
internal class MediaShareLinks(private val directory: File) {
    fun find(reference: String): MediaLink? = synchronized(this) {
        val raw = AtomicFileIo.readTextOrNull(recordFile(reference)) ?: return@synchronized null
        val value = Json.parseToJsonElement(raw).jsonObject
        MediaLink(
            value.getValue("url").jsonPrimitive.content,
            Instant.parse(value.getValue("expiresAt").jsonPrimitive.content),
        )
    }

    fun store(reference: String, link: MediaLink) = synchronized(this) {
        val value = buildJsonObject {
            put("url", link.url)
            put("expiresAt", requireNotNull(link.expiresAt).toString())
        }
        AtomicFileIo.writeText(recordFile(reference), value.toString())
    }

    private fun recordFile(reference: String): File {
        val (storage, id) = cloudIds(reference)
        return File(directory, "$storage-$id.json")
    }
}
