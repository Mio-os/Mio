package com.mine.minechat.core.memory.store

private const val MAX_PATH_LENGTH = 128

/**
 * 记忆虚拟路径规范化（方案 D2：path 是标识符不是磁盘路径——接口像文件，存储是数据库行）。
 * 模型或用户给出的路径不合法时返回 null（调用方转 Rejected 可读文本）。
 */
internal fun normalizeMemoryPath(raw: String): String? {
    val path = raw.trim().let { if (it.startsWith("/")) it else "/$it" }
    if (path.length > MAX_PATH_LENGTH || !path.endsWith(".md")) return null
    if (path.any { it.isISOControl() || it == '\\' }) return null
    val segments = path.removePrefix("/").split("/")
    if (segments.any { it.isBlank() || it != it.trim() || it.startsWith(".") }) return null
    return path
}

/** 从路径文件名推界面标题（frontend-tooling → Frontend Tooling；CJK 原样）。 */
internal fun memoryTitleOfName(name: String): String =
    name.split('-', '_', ' ')
        .filter { it.isNotEmpty() }
        .joinToString(" ") { word -> word.replaceFirstChar { it.titlecase() } }
