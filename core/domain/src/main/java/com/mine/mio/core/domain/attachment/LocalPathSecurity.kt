package com.mine.mio.core.domain.attachment

import java.io.File
import java.net.URI
import java.nio.file.Path

// 跨模块单一路径安全真源：
// - 在任何磁盘解析（canonicalFile / toRealPath / isFile / isDirectory）前拦截 UNC、混合斜杠、设备路径、file:// 远端 authority 与 NTFS ADS 冒号；
// - 统一内部敏感资产文件黑名单（与 Rust routes/files.rs 及 RawAssetHeaders.kt 同源）；
// - 统一目录/条目名校验（拒绝非法字符、尾随点/空格与 Windows 保留设备名）。
object LocalPathSecurity {

    private val DENIED_INTERNAL_ASSET_FILENAMES = setOf(
        "r2_settings.json",
        "index.json",
        "web_auth.json",
        "state.json",
        "enabled.json",
        "ui_enabled.json",
        "server_settings.json",
        "comfy_jobs.json",
        "comfy_jobs_meta.json",
        "video_tasks.json",
        "server.json",
        "trusted_workspace_hooks.json",
        "creation_tasks.json",
        "voice_profiles.json",
        "image_profiles.json",
        "video_profiles.json",
        "media-credentials.json",
    )

    private val DENIED_INTERNAL_ASSET_SUFFIXES = listOf(
        ".db",
        ".db-wal",
        ".db-shm",
        ".db-journal",
        ".sqlite",
        ".sqlite3",
        ".key",
        ".pem",
        ".p12",
        ".jks",
        ".keystore",
        ".dpapi",
        ".tmp",
        ".env",
    )

    private val RESERVED_DEVICE_NAMES = setOf(
        "CON", "PRN", "AUX", "NUL",
        "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
        "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9",
    )

    private val FORBIDDEN_ENTRY_NAME_CHARS = setOf('/', '\\', ':', '*', '?', '"', '<', '>', '|', '\u0000')

    private fun isAsciiDriveLetter(ch: Char): Boolean = ch in 'A'..'Z' || ch in 'a'..'z'

    fun isWindowsDrivePath(raw: String): Boolean {
        val s = raw.trim()
        return s.length >= 2 && isAsciiDriveLetter(s[0]) && s[1] == ':' &&
            (s.length == 2 || s[2] == '/' || s[2] == '\\')
    }

    fun hasUncOrDevicePrefix(raw: String): Boolean {
        if ('\u0000' in raw) return true
        val s = raw.trim()
        if (s.isEmpty()) return false
        return startsWithUncOrMixedSlash(s)
    }

    fun hasUnsafeUncOrDevicePrefix(raw: String): Boolean {
        if ('\u0000' in raw) return true
        val s = raw.trim()
        if (s.isEmpty()) return false
        if (startsWithUncOrMixedSlash(s)) return true
        if (s.startsWith("file:", ignoreCase = true)) {
            return parseSafeFileUri(s) == null
        }
        return false
    }

    fun hasNtfsAdsColon(raw: String): Boolean {
        val s = raw.trim()
        if (s.isEmpty()) return false
        val body = when {
            s.length >= 3 && isAsciiDriveLetter(s[0]) && s[1] == ':' && (s[2] == '/' || s[2] == '\\') -> s.substring(2)
            s.length == 2 && isAsciiDriveLetter(s[0]) && s[1] == ':' -> ""
            s.length >= 4 && s[0] == '/' && isAsciiDriveLetter(s[1]) && s[2] == ':' && (s[3] == '/' || s[3] == '\\') -> s.substring(3)
            else -> s
        }
        return ':' in body
    }

    fun hasNtfsAdsColon(path: Path): Boolean {
        for (i in 0 until path.nameCount) {
            if (':' in path.getName(i).toString()) return true
        }
        return false
    }

    fun hasUncPathRoot(path: Path): Boolean {
        val rootStr = path.root?.toString() ?: return false
        return startsWithUncOrMixedSlash(rootStr)
    }

    // 解析本地路径或 file:/ / file:/// URI；任何 UNC、混合斜杠、远端 authority、设备前缀或 NTFS ADS 冒号在碰盘前一律返回 null。
    fun parseSafeLocalFile(raw: String): File? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || '\u0000' in trimmed) return null
        if (!trimmed.startsWith("file:", ignoreCase = true)) {
            if (startsWithUncOrMixedSlash(trimmed) || hasNtfsAdsColon(trimmed)) return null
            return File(trimmed)
        }
        val parsed = parseSafeFileUri(trimmed) ?: return null
        val file = parsed.uri?.let { runCatching { File(it) }.getOrNull() } ?: File(parsed.localPath)
        val pathStr = file.path
        if (startsWithUncOrMixedSlash(pathStr) || hasNtfsAdsColon(pathStr)) return null
        return file
    }

    // 仅解析 `file://` 本地 URI 为路径字符串（供 AttachmentPaths 复用）；拒绝远端 host、UNC/混合斜杠与 ADS 冒号。
    fun safeFileProtocolPath(raw: String): String? {
        if ('\u0000' in raw) return null
        if (!raw.startsWith(AttachmentPaths.FileProtocolPrefix, ignoreCase = true)) return null
        return parseSafeFileUri(raw)?.localPath
    }

    fun isDeniedInternalAssetFile(path: Path): Boolean {
        if (hasNtfsAdsColon(path)) return true
        val rawName = path.fileName?.toString() ?: return true
        return isDeniedInternalAssetName(rawName)
    }

    fun isDeniedInternalAssetName(rawName: String): Boolean {
        if ('\u0000' in rawName || ':' in rawName) return true
        val clean = rawName.trim().trimEnd('.', ' ').lowercase()
        if (clean.isEmpty()) return true
        if (clean in DENIED_INTERNAL_ASSET_FILENAMES) return true
        if (clean.startsWith(".env.")) return true
        return DENIED_INTERNAL_ASSET_SUFFIXES.any { clean.endsWith(it) }
    }

    fun isValidDirectoryEntryName(rawName: String): Boolean {
        if (rawName.isEmpty() || rawName.isBlank()) return false
        if (rawName.endsWith('.') || rawName.endsWith(' ')) return false
        val trimmed = rawName.trim()
        if (trimmed == "." || trimmed == "..") return false
        if (rawName.any { ch -> ch in FORBIDDEN_ENTRY_NAME_CHARS || ch.code < 0x20 || ch.code == 0x7F }) {
            return false
        }
        val base = trimmed.substringBefore('.').trimEnd(' ').uppercase()
        if (base in RESERVED_DEVICE_NAMES) return false
        return true
    }

    private data class SafeParsedFileUri(val uri: URI?, val localPath: String)

    private fun parseSafeFileUri(raw: String): SafeParsedFileUri? {
        if ('\u0000' in raw || !raw.startsWith("file:", ignoreCase = true)) return null
        val afterScheme = raw.substring("file:".length)
        if (afterScheme.isEmpty()) return null
        // 合法本地 file URI 允许：
        // - file:/<path>（单斜杠）
        // - file:///<path>（空 authority 三斜杠）
        // - file://<Drive>:/<path> 或 file://<Drive>:\<path>（历史 Windows `"file://${file.absolutePath}"` 形态，盘符不含网络主机）
        // 严禁 file://host/...、file:////...、file:/\...、file:\/...、file:\\...。
        val legacyWindowsDriveTail: String? = if (afterScheme.startsWith("//")) {
            val afterTwo = afterScheme.substring(2)
            when {
                afterScheme.startsWith("////") -> return null
                afterScheme.startsWith("///") -> {
                    if (startsWithUncOrMixedSlash(afterTwo) || startsWithUncOrMixedSlash(afterTwo.removePrefix("/"))) {
                        return null
                    }
                    null
                }
                isWindowsDrivePath(afterTwo) -> afterTwo
                else -> return null
            }
        } else if (afterScheme.startsWith("/")) {
            if (startsWithUncOrMixedSlash(afterScheme) || startsWithUncOrMixedSlash(afterScheme.removePrefix("/"))) {
                return null
            }
            null
        } else {
            return null
        }

        val uri = if (legacyWindowsDriveTail != null) null else runCatching { URI(raw) }.getOrNull()
        val decoded = when {
            legacyWindowsDriveTail != null -> legacyWindowsDriveTail
            uri != null -> {
                if (!uri.scheme.equals("file", ignoreCase = true)) return null
                if (!uri.rawAuthority.isNullOrEmpty()) return null
                val rawPath = uri.rawPath ?: return null
                if (startsWithUncOrMixedSlash(rawPath) || startsWithUncOrMixedSlash(rawPath.removePrefix("/"))) {
                    return null
                }
                uri.path ?: return null
            }
            else -> {
                // 仅在历史未转义空格等非法 URI 字符时回落裸剥 `file://` 前缀（需已通过上面的 /// 与非 authority 门控）
                if (!afterScheme.startsWith("///")) return null
                afterScheme.substring(2)
            }
        }

        if (decoded.isEmpty() || '\u0000' in decoded) return null
        if (startsWithUncOrMixedSlash(decoded) || startsWithUncOrMixedSlash(decoded.removePrefix("/"))) return null
        if (hasNtfsAdsColon(decoded)) return null
        return SafeParsedFileUri(uri = uri, localPath = decoded)
    }

    private fun startsWithUncOrMixedSlash(value: String): Boolean =
        value.startsWith("\\\\") ||
            value.startsWith("//") ||
            value.startsWith("\\/") ||
            value.startsWith("/\\")
}
