package com.mine.minechat.core.repository

import com.mine.minechat.core.domain.attachment.AttachmentPaths
import com.mine.minechat.core.domain.repository.LibraryImageReferencePrefix
import com.mine.minechat.core.domain.repository.MediaImageSize
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.charset.StandardCharsets.UTF_8
import java.util.UUID
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

internal data class CatalogImage(
    val id: String = UUID.randomUUID().toString(),
    val path: String? = null,
    val aliases: Set<String> = emptySet(),
    val name: String? = null,
    val time: Long? = null,
    val deleted: Boolean = false,
    val size: MediaImageSize? = null,
    val useImageIdForTitle: Boolean = false,
    val creation: com.mine.minechat.core.model.generation.ImageCreationSource? = null,
) {
    val reference: String get() = LibraryImageReferencePrefix + id
}

/** The catalog owns images independently of the messages that refer to them. */
internal class MediaImageCatalog(private val upload: File) {
    private val directory = File(upload, "media/.catalog")
    private val images = LinkedHashMap<String, CatalogImage>()
    private val aliases = HashMap<String, String>()
    private val paths = HashMap<String, String>()
    private var loaded = false

    @Synchronized
    fun find(reference: String): CatalogImage? {
        load()
        if (reference.startsWith(LibraryImageReferencePrefix)) return images[reference.removePrefix(LibraryImageReferencePrefix)]
        val key = alias(reference)
        return (aliases[key] ?: paths[key])?.let(images::get)
    }

    @Synchronized
    fun all(): List<CatalogImage> {
        load()
        return images.values.toList()
    }

    @Synchronized
    fun owner(file: File): CatalogImage? {
        load()
        return relative(file)?.let(paths::get)?.let(images::get)
    }

    @Synchronized
    fun put(image: CatalogImage): CatalogImage {
        load()
        if (images[image.id] == image) return image
        check(directory.isDirectory || directory.mkdirs() || directory.isDirectory)
        val json = JSONObject()
            .put("path", image.path)
            .put("aliases", JSONArray(image.aliases))
            .put("name", image.name)
            .put("time", image.time)
            .put("deleted", image.deleted)
            .put("width", image.size?.width)
            .put("height", image.size?.height)
        image.creation?.let { json.put("creation", JSONObject(kotlinx.serialization.json.Json.encodeToString(it))) }
        if (image.useImageIdForTitle) json.put("useImageIdForTitle", true)
        val target = File(directory, image.id)
        val temporary = File(directory, "${image.id}.new")
        try {
            FileOutputStream(temporary).use { stream ->
                stream.write(json.toString().toByteArray(UTF_8))
                stream.fd.sync()
            }
            Files.move(temporary.toPath(), target.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            temporary.delete()
        }
        index(image)
        return image
    }

    @Synchronized
    fun hasLiveOwner(path: String): Boolean {
        load()
        return images.values.any { it.path == path && !it.deleted }
    }

    fun file(image: CatalogImage): File? = image.path?.let { path ->
        File(upload, path).takeIf { relative(it) == path }
    }

    fun relative(file: File): String? = file.canonicalFile.relativeToOrNull(upload.canonicalFile)
        ?.invariantSeparatorsPath?.takeIf { !it.startsWith("../") && it != ".." && it.isNotBlank() }

    fun alias(reference: String): String {
        if (reference.startsWith("data:image/"))
            return "inline:" + mediaHex(MessageDigest.getInstance("SHA-256").digest(reference.toByteArray(UTF_8)))
        val path = AttachmentPaths.localPathOf(reference)
        return path?.let(::File)?.let(::relative) ?: reference
    }

    private fun load() {
        if (loaded) return
        for (name in directory.list().orEmpty()) {
            if (runCatching { UUID.fromString(name).toString() }.getOrNull() != name) continue
            val json = JSONObject(File(directory, name).readText(UTF_8))
            val keys = json.optJSONArray("aliases") ?: JSONArray()
            index(CatalogImage(
                id = name,
                path = json.optString("path").ifEmpty { null },
                aliases = (0 until keys.length()).map(keys::getString).toSet(),
                name = json.optString("name").ifEmpty { null },
                time = json.optLong("time").takeIf { it > 0 },
                deleted = json.optBoolean("deleted"),
                size = MediaImageSize.from(json.optInt("width"), json.optInt("height")),
                creation = json.optJSONObject("creation")?.let { kotlinx.serialization.json.Json.decodeFromString<com.mine.minechat.core.model.generation.ImageCreationSource>(it.toString()) },
                useImageIdForTitle = json.optBoolean("useImageIdForTitle"),
            ))
        }
        loaded = true
    }

    private fun index(image: CatalogImage) {
        val previous = images.put(image.id, image)
        previous?.path?.let { paths.remove(it, image.id) }
        image.aliases.forEach { aliases[it] = image.id }
        val path = image.path ?: return
        if (!image.deleted) paths[path] = image.id
        else if (paths[path] == null || images[paths[path]]?.deleted == true) {
            paths[path] = images.values.firstOrNull { it.path == path && !it.deleted }?.id ?: image.id
        }
    }
}
