package com.mine.minechat.core.repository

import android.util.AtomicFile
import com.mine.minechat.core.domain.repository.MediaLink
import java.io.File
import java.io.FileNotFoundException
import java.time.Instant
import org.json.JSONObject

/** Share links stay in private device storage and outside the media backup. */
internal class MediaShareLinks(private val directory: File) {
    fun find(reference: String): MediaLink? = synchronized(this) {
        val value = try {
            JSONObject(record(reference).readFully().toString(Charsets.UTF_8))
        } catch (_: FileNotFoundException) {
            return@synchronized null
        }
        MediaLink(value.getString("url"), Instant.parse(value.getString("expiresAt")))
    }

    fun store(reference: String, link: MediaLink) = synchronized(this) {
        val target = record(reference)
        val stream = target.startWrite()
        try {
            val value = JSONObject().put("url", link.url).put("expiresAt", requireNotNull(link.expiresAt).toString())
            stream.write(value.toString().toByteArray())
            target.finishWrite(stream)
        } catch (failure: Exception) {
            target.failWrite(stream)
            throw failure
        }
    }

    private fun record(reference: String): AtomicFile {
        val (storage, id) = cloudIds(reference)
        return AtomicFile(File(directory, "$storage-$id.json"))
    }
}
