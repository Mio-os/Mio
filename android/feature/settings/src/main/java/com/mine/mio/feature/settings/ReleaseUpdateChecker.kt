package com.mine.mio.feature.settings

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

internal const val MIO_WEBSITE_ORIGIN = "https://mio.minestars.cn"
internal const val MIO_RELEASES_URL = "$MIO_WEBSITE_ORIGIN/api/releases.json"
internal const val MIO_CHANGELOG_URL = "$MIO_WEBSITE_ORIGIN/changelog/"
internal const val MIO_GUIDE_URL = "$MIO_WEBSITE_ORIGIN/guide/"

@Serializable
internal data class ReleaseArtifactDto(
    val platform: String = "",
    val label: String = "",
    val arch: String = "",
    val version: String = "",
    val fileName: String = "",
    val objectKey: String = "",
    val sizeBytes: Long = 0L,
    val sha256: String = "",
    val publishedAt: String = "",
    val minSystem: String = "",
    val downloadPath: String = "",
)

@Serializable
internal data class ReleaseManifestDto(
    val schemaVersion: Int = 0,
    val updatedAt: String = "",
    val channel: String = "beta",
    val highlights: List<String> = emptyList(),
    val artifacts: Map<String, ReleaseArtifactDto> = emptyMap(),
)

internal data class ReleaseUpdateInfo(
    val currentVersion: String,
    val latestVersion: String,
    val fileName: String,
    val sizeBytes: Long,
    val sha256: String,
    val publishedDate: String,
    val highlights: List<String>,
    val downloadUrl: String,
)

internal sealed interface ReleaseCheckOutcome {
    data class UpdateAvailable(val info: ReleaseUpdateInfo) : ReleaseCheckOutcome
    data class UpToDate(val info: ReleaseUpdateInfo) : ReleaseCheckOutcome
    data class Failed(val message: String) : ReleaseCheckOutcome
}

private val releaseJson = Json { ignoreUnknownKeys = true }

private data class ParsedSemver(
    val major: Int,
    val minor: Int,
    val patch: Int,
    val prerelease: List<String>,
)

private fun parseSemver(raw: String): ParsedSemver {
    val cleaned = raw.trim().removePrefix("v").removePrefix("V").substringBefore("+")
    val hyphen = cleaned.indexOf('-')
    val coreStr = if (hyphen >= 0) cleaned.substring(0, hyphen) else cleaned
    val preStr = if (hyphen >= 0) cleaned.substring(hyphen + 1) else ""
    val parts = coreStr.split('.').map { it.toIntOrNull()?.coerceAtLeast(0) ?: 0 }
    val pre = if (preStr.isBlank()) emptyList() else preStr.split('.').filter { it.isNotEmpty() }
    return ParsedSemver(
        major = parts.getOrElse(0) { 0 },
        minor = parts.getOrElse(1) { 0 },
        patch = parts.getOrElse(2) { 0 },
        prerelease = pre,
    )
}

/**
 * 严格按 SemVer 2.0 规则比较版本号（支持预发布标签与纯数字段自然比较）：
 * 例如 `0.0.1-beta.1 < 0.0.1-beta.10 < 0.0.1 < 0.1.0`。
 */
internal fun compareSemver(a: String, b: String): Int {
    val pa = parseSemver(a)
    val pb = parseSemver(b)

    if (pa.major != pb.major) return pa.major.compareTo(pb.major)
    if (pa.minor != pb.minor) return pa.minor.compareTo(pb.minor)
    if (pa.patch != pb.patch) return pa.patch.compareTo(pb.patch)

    val aHasPre = pa.prerelease.isNotEmpty()
    val bHasPre = pb.prerelease.isNotEmpty()
    if (!aHasPre && !bHasPre) return 0
    if (!aHasPre) return 1
    if (!bHasPre) return -1

    val maxLen = maxOf(pa.prerelease.size, pb.prerelease.size)
    for (i in 0 until maxLen) {
        val segA = pa.prerelease.getOrNull(i) ?: return -1
        val segB = pb.prerelease.getOrNull(i) ?: return 1
        if (segA == segB) continue
        val numA = segA.toIntOrNull()
        val numB = segB.toIntOrNull()
        return when {
            numA != null && numB != null -> numA.compareTo(numB)
            numA != null -> -1
            numB != null -> 1
            else -> segA.compareTo(segB)
        }
    }
    return 0
}

internal fun formatReleaseSizeMb(bytes: Long): String {
    if (bytes <= 0L) return "暂无"
    val mb = bytes.toDouble() / (1024.0 * 1024.0)
    return String.format(Locale.US, "%.1f MB", mb)
}

internal fun formatReleaseIsoDate(iso: String): String {
    val trimmed = iso.trim()
    return if (trimmed.length >= 10 && trimmed[4] == '-' && trimmed[7] == '-') {
        trimmed.substring(0, 10)
    } else {
        "暂无"
    }
}

internal fun parseReleaseCheckResponse(
    rawJson: String,
    currentVersion: String,
    platform: String = "android",
): ReleaseCheckOutcome {
    val manifest = try {
        releaseJson.decodeFromString<ReleaseManifestDto>(rawJson)
    } catch (error: Exception) {
        return ReleaseCheckOutcome.Failed("版本清单解析失败：${error.message ?: "格式异常"}")
    }
    if (manifest.schemaVersion != 1) {
        return ReleaseCheckOutcome.Failed("版本清单协议不兼容（schemaVersion=${manifest.schemaVersion}）")
    }
    val artifact = manifest.artifacts[platform]
        ?: return ReleaseCheckOutcome.Failed("官网暂未发布 $platform 平台安装包")
    if (artifact.version.isBlank() || artifact.downloadPath.isBlank()) {
        return ReleaseCheckOutcome.Failed("版本清单缺少必要下载字段")
    }

    val downloadUrl = if (artifact.downloadPath.startsWith("http://") || artifact.downloadPath.startsWith("https://")) {
        artifact.downloadPath
    } else {
        "$MIO_WEBSITE_ORIGIN/download/latest/$platform"
    }

    val info = ReleaseUpdateInfo(
        currentVersion = currentVersion,
        latestVersion = artifact.version,
        fileName = artifact.fileName,
        sizeBytes = artifact.sizeBytes,
        sha256 = artifact.sha256,
        publishedDate = formatReleaseIsoDate(manifest.updatedAt.ifBlank { artifact.publishedAt }),
        highlights = manifest.highlights,
        downloadUrl = downloadUrl,
    )
    return if (compareSemver(artifact.version, currentVersion) > 0) {
        ReleaseCheckOutcome.UpdateAvailable(info)
    } else {
        ReleaseCheckOutcome.UpToDate(info)
    }
}

internal suspend fun checkMioReleaseUpdate(
    currentVersion: String,
    platform: String = "android",
    endpoint: String = MIO_RELEASES_URL,
): ReleaseCheckOutcome = withContext(Dispatchers.IO) {
    var conn: HttpURLConnection? = null
    try {
        conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8_000
            readTimeout = 10_000
            useCaches = false
            setRequestProperty("Accept", "application/json")
        }
        val status = conn.responseCode
        if (status !in 200..299) {
            return@withContext ReleaseCheckOutcome.Failed("更新服务返回异常状态（HTTP $status）")
        }
        val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        parseReleaseCheckResponse(body, currentVersion, platform)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        ReleaseCheckOutcome.Failed("无法连接更新服务：${e.message ?: "请检查网络后重试"}")
    } finally {
        conn?.disconnect()
    }
}
