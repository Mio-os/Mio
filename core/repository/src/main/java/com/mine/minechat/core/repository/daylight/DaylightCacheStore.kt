package com.mine.minechat.core.repository.daylight

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

// 派生缓存模型：仅存脱敏后两位小数粗坐标与更新时间（丢了可自愈，不进主库/备份）。
@Serializable
internal data class CachedCoarseLocation(
    val latitude: Double,
    val longitude: Double,
    val updatedAtMillis: Long,
)

// cacheDir/daylight_cache.json 读写器：坏文件或系统清理一律当空，不抛异常。
internal class DaylightCacheStore(
    private val file: File,
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun read(): CachedCoarseLocation? {
        if (!file.exists()) return null
        return runCatching {
            val decoded = json.decodeFromString<CachedCoarseLocation>(file.readText())
            if (decoded.latitude in -90.0..90.0 && decoded.longitude in -180.0..180.0) decoded else null
        }.getOrNull()
    }

    fun write(location: CachedCoarseLocation) {
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(json.encodeToString(CachedCoarseLocation.serializer(), location))
            if (!tmp.renameTo(file)) {
                file.writeText(tmp.readText())
                tmp.delete()
            }
        }
    }

    fun clear() {
        runCatching { if (file.exists()) file.delete() }
    }
}
