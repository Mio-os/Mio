package com.mine.minechat.feature.pets.model

import android.content.Context
import android.net.Uri
import com.mine.minechat.core.model.log.MineLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.util.UUID

internal class PetModelStore(
    private val root: File,
    private val openArchive: (Uri) -> InputStream?,
) {
    constructor(context: Context) : this(File(context.filesDir, "pet_models"), context.contentResolver::openInputStream)

    suspend fun installed(): List<PetModelEntry> = withContext(Dispatchers.IO) {
        val modelRoot = root.canonicalFile
        modelRoot.listFiles().orEmpty().filter { it.isDirectory && !it.name.startsWith('.') }.mapNotNull { dir ->
            val manifest = dir.walkTopDown().filter { file ->
                file.isFile && file.name.endsWith(".model3.json") &&
                    !file.relativeTo(dir).invariantSeparatorsPath.startsWith("__MACOSX/")
            }.singleOrNull() ?: return@mapNotNull null
            val path = manifest.relativeTo(modelRoot).invariantSeparatorsPath
            val model = loadInstalledModel(modelRoot, path) ?: return@mapNotNull null
            PetModelEntry(path, model.manifest.name.removeSuffix(".model3.json"))
        }.sortedWith(compareBy(PetModelEntry::name, PetModelEntry::path))
    }

    suspend fun load(path: String?): PetModel? = withContext(Dispatchers.IO) {
        path?.let { loadInstalledModel(root, it) }
    }

    suspend fun delete(entry: PetModelEntry) = withContext(Dispatchers.IO) {
        val directory = root.canonicalFile
        val target = File(directory, entry.id).canonicalFile
        require(target.parentFile == directory && target.isDirectory) { "模型目录无效" }
        check(target.deleteRecursively()) { "无法删除模型目录" }
    }

    private fun loadInstalledModel(root: File, path: String): PetModel? =
        try {
            val modelRoot = root.canonicalFile
            val manifest = File(modelRoot, path).canonicalFile
            require(manifest.toPath().startsWith(modelRoot.toPath())) { "桌宠模型路径超出导入目录" }
            inspectPetModel(manifest, modelRoot)
        } catch (e: Exception) {
            MineLog.w("Pets", "无法读取已导入的桌宠模型", e)
            null
        }

    suspend fun import(uri: Uri): String = withContext(Dispatchers.IO) {
        val id = UUID.randomUUID().toString()
        val staging = File(root, ".$id")
        check(staging.mkdirs()) { "无法创建模型目录" }
        try {
            val input = openArchive(uri) ?: error("无法读取 ZIP")
            val selected = input.use { extractPetArchive(it, staging) }
            inspectPetModel(File(staging, selected), staging, verifyResources = true)
            check(staging.renameTo(File(root, id))) { "无法安装模型" }
            "$id/$selected"
        } finally {
            if (staging.exists()) staging.deleteRecursively()
        }
    }
}

internal data class PetModelEntry(val path: String, val name: String) {
    val id get() = path.substringBefore('/')
}

internal fun List<PetModelEntry>.selectedModel(path: String?): PetModelEntry? =
    path?.let { saved -> firstOrNull { it.id == saved.substringBefore('/') } }
