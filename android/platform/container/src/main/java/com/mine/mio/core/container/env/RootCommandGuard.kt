package com.mine.mio.core.container.env

// Root（UID 0）单道防变砖护栏：仅拦截明显不可逆的毁机/擦分区命令，常规系统配置与文件运维一律放行。
// 遵循零冗余原则：只在 Root 执行入口设此一道硬护栏，不做假想风险的泛化拦截。
object RootCommandGuard {

    private val BLOCK_DEVICE_WRITE = Regex(
        """(?i)(?:^|[;&|(\s])(?:dd\b[^;&|\n]*\bof=/dev/(?:block/|sd[a-z]|mmcblk|nvme|dm-)|(?:mkfs(?:\.[a-z0-9]+)?|mke2fs|wipefs|blkdiscard|fdisk|gdisk|parted)\b[^;&|\n]*/dev/|>>?\s*/dev/(?:block/|sd[a-z]|mmcblk|nvme|dm-))""",
    )

    private val CRITICAL_ROOT_WIPE = Regex(
        """(?i)(?:^|[;&|(\s])rm\s+(?:-[a-zA-Z]*[rR][a-zA-Z]*\s+|--recursive\s+)*(?:-[a-zA-Z]+\s+)*(?:/(?:\s|$|[;&|])|/\*(?:\s|$|[;&|])|/(?:system|vendor|product|system_ext|odm|boot|recovery|data)(?:/\*)?(?:\s|$|[;&|]))""",
    )

    fun blockReason(command: String): String? {
        val trimmed = command.trim()
        if (trimmed.isEmpty()) return null
        if (BLOCK_DEVICE_WRITE.containsMatchIn(trimmed)) {
            return "Root 防变砖护栏已拦截：禁止直接写入或格式化底层块设备（/dev/block/* 等）。"
        }
        if (CRITICAL_ROOT_WIPE.containsMatchIn(trimmed)) {
            return "Root 防变砖护栏已拦截：禁止对根目录或核心系统/数据分区根目录执行递归删除。"
        }
        return null
    }
}
