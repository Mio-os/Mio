package com.mine.minechat.feature.pets.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File
import java.io.DataInputStream

internal data class PetModel(val manifest: File, val mouthParameters: List<String>)

internal fun inspectPetModel(manifest: File, root: File, verifyResources: Boolean = false): PetModel {
    require(manifest.isFile && manifest.length() in 1..MaxModelJsonBytes) { "模型描述文件无效" }
    val model = Json.parseToJsonElement(manifest.readText()) as? JsonObject ?: error("模型描述文件无效")
    require((model["Version"] as? JsonPrimitive)?.content == "3") { "请选择 Live2D Cubism 3 模型" }
    val references = model["FileReferences"] as? JsonObject ?: error("模型缺少 FileReferences")
    if (verifyResources) {
        val moc = resolveModelReference(root, manifest, references.text("Moc") ?: error("模型缺少 MOC3"))
        val signature = ByteArray(4)
        require(moc.length() >= signature.size && DataInputStream(moc.inputStream()).use {
            it.readFully(signature)
            signature.contentEquals(byteArrayOf(77, 79, 67, 51))
        }) {
            "模型 MOC3 文件无效"
        }
        val textures = references["Textures"] as? JsonArray ?: error("模型缺少贴图")
        require(textures.isNotEmpty()) { "模型缺少贴图" }
        textures.forEach { entry ->
            val name = (entry as? JsonPrimitive)?.contentOrNull ?: error("贴图路径无效")
            resolveModelReference(root, manifest, name)
        }
        listOf("Physics", "Pose", "UserData", "DisplayInfo").forEach { key ->
            references.text(key)?.takeIf(String::isNotBlank)?.let { resolveModelReference(root, manifest, it) }
        }
        val motions = (references["Motions"] as? JsonObject)?.values.orEmpty().flatMap {
            it as? JsonArray ?: error("模型动作清单无效")
        }
        val expressions = (references["Expressions"] as? JsonArray).orEmpty()
        (motions + expressions).forEach { entry ->
            val item = entry as? JsonObject ?: error("模型动作或表情无效")
            val path = item.text("File") ?: error("模型动作或表情缺少文件")
            resolveModelReference(root, manifest, path)
        }
    }
    val lips = (model["Groups"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.filter {
        it.text("Name") == "LipSync" && it.text("Target") == "Parameter"
    }.flatMap { group ->
        (group["Ids"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
    }
    return PetModel(manifest, lips.distinct())
}

internal fun resolveModelReference(root: File, manifest: File, path: String): File {
    require(path.isNotBlank() && !path.startsWith('/') && '\\' !in path && ':' !in path) { "模型引用路径无效" }
    val file = File(manifest.parentFile, path).canonicalFile
    require(file.toPath().startsWith(root.canonicalFile.toPath()) && file.isFile && file.length() > 0) {
        "模型资源缺失或不在导入包内 · $path"
    }
    return file
}

private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull
private const val MaxModelJsonBytes = 4L * 1024 * 1024
