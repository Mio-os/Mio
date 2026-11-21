package com.mine.minechat.feature.pets.model

import android.content.Context
import android.net.Uri
import com.mine.minechat.core.model.log.MineLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

internal class PetModelStore(context: Context) {
    private val resolver = context.contentResolver
    private val root = File(context.filesDir, "pet_models")

    suspend fun load(path: String?): PetModel? = withContext(Dispatchers.IO) {
        if (path == null) return@withContext null
        val manifest = File(root, path).canonicalFile
        check(manifest.toPath().startsWith(root.canonicalFile.toPath()))
        try {
            inspectPetModel(manifest, root)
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
            val input = resolver.openInputStream(uri) ?: error("无法读取 ZIP")
            val manifest = input.use { extractPetArchive(it, staging) }
            inspectPetModel(manifest, staging, verifyResources = true)
            val selected = manifest.relativeTo(staging).invariantSeparatorsPath
            check(staging.renameTo(File(root, id))) { "无法安装模型" }
            "$id/$selected"
        } finally {
            if (staging.exists()) staging.deleteRecursively()
        }
    }
}
