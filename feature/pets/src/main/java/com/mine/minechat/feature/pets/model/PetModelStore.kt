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

    suspend fun load(path: String?): PetModel? = withContext(Dispatchers.IO) {
        if (path == null) return@withContext null
        try {
            val modelRoot = root.canonicalFile
            val manifest = File(modelRoot, path).canonicalFile
            require(manifest.toPath().startsWith(modelRoot.toPath())) { "桌宠模型路径超出导入目录" }
            inspectPetModel(manifest, modelRoot)
        } catch (e: Exception) {
            MineLog.w("Pets", "无法读取已导入的桌宠模型", e)
            null
        }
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
