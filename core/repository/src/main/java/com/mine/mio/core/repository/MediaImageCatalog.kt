package com.mine.mio.core.repository

import com.mine.mio.core.domain.attachment.AttachmentPaths
import com.mine.mio.core.domain.attachment.LocalPathSecurity
import com.mine.mio.core.domain.repository.LibraryImageReferencePrefix
import com.mine.mio.core.domain.repository.MediaImageSize
import com.mine.mio.core.model.generation.ImageCreationSource
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest
import java.util.UUID

internal data class CatalogImage(
    val id: String = UUID.randomUUID().toString(),
    val path: String? = null,
    val aliases: Set<String> = emptySet(),
    val name: String? = null,
    val time: Long? = null,
    val deleted: Boolean = false,
    val size: MediaImageSize? = null,
    val useImageIdForTitle: Boolean = false,
    val creation: ImageCreationSource? = null,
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
        val json = buildJsonObject {
            image.path?.let { put("path", it) }
            putJsonArray("aliases") { image.aliases.forEach { add(JsonPrimitive(it)) } }
            image.name?.let { put("name", it) }
            image.time?.let { put("time", it) }
            put("deleted", image.deleted)
            image.size?.let {
                put("width", it.width)
                put("height", it.height)
            }
            image.creation?.let { put("creation", Json.encodeToJsonElement(it)) }
            if (image.useImageIdForTitle) put("useImageIdForTitle", true)
        }
        val target = File(directory, image.id)
        val temporary = File(directory, "${image.id}.new")
        try {
            FileOutputStream(temporary).use { stream ->
                stream.write(json.toString().toByteArray(UTF_8))
                stream.fd.sync()
            }
            try {
                Files.move(temporary.toPath(), target.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            } catch (_: Exception) {
                Files.move(temporary.toPath(), target.toPath(), REPLACE_EXISTING)
            }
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

    fun relative(file: File): String? {
        if (LocalPathSecurity.hasUnsafeUncOrDevicePrefix(file.path) || LocalPathSecurity.hasNtfsAdsColon(file.path)) {
            return null
        }
        val uploadResolved = runCatching { upload.toPath().toRealPath().toFile() }
            .getOrElse { upload.canonicalFile }
        val fileResolved = runCatching { file.toPath().toRealPath().toFile() }
            .getOrElse { file.canonicalFile }
        return fileResolved.relativeToOrNull(uploadResolved)
            ?.invariantSeparatorsPath?.takeIf { !it.startsWith("../") && it != ".." && it.isNotBlank() }
    }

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
            val json = Json.parseToJsonElement(File(directory, name).readText(UTF_8)).jsonObject
            val keys = (json["aliases"] as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
            index(CatalogImage(
                id = name,
                path = json["path"]?.jsonPrimitive?.contentOrNull?.ifEmpty { null },
                aliases = keys.toSet(),
                name = json["name"]?.jsonPrimitive?.contentOrNull?.ifEmpty { null },
                time = json["time"]?.jsonPrimitive?.longOrNull?.takeIf { it > 0 },
                deleted = json["deleted"]?.jsonPrimitive?.booleanOrNull ?: false,
                size = MediaImageSize.from(
                    json["width"]?.jsonPrimitive?.intOrNull ?: 0,
                    json["height"]?.jsonPrimitive?.intOrNull ?: 0,
                ),
                creation = (json["creation"] as? JsonObject)?.let {
                    Json.decodeFromString<ImageCreationSource>(it.toString())
                },
                useImageIdForTitle = json["useImageIdForTitle"]?.jsonPrimitive?.booleanOrNull ?: false,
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
