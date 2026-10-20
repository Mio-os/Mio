package com.mine.minechat.core.memory.store

private const val MAX_NAME_LENGTH = 40

/**
 * 记忆文件名规范化（3 级 × 2 栏四元组：name 是平名字，没有路径文法）。
 * name = 中文主题词或简短英文词（即显示标题）；不合法时返回 null（调用方转 Rejected 可读文本）。
 * 禁止：路径分隔符、控制字符、非法标点、空白段、点开头；长度 ≤ 40。
 */
internal fun normalizeMemoryName(raw: String): String? {
    val name = raw.trim()
    if (name.isEmpty() || name.length > MAX_NAME_LENGTH) return null
    if (name.any { it.isISOControl() || it == '\\' || it == '/' }) return null
    if (name.startsWith(".") || name != name.trim()) return null
    if (name.any { it in "*?\"<>|" }) return null
    return name
}
