package com.mine.minechat.core.editor.limit

// 容量策略：把"能编辑 / 只能读 / 只能外部打开"做成纯函数，便于 JVM 单测钉死。
//
// 为什么不用固定数字：可用堆因设备而异（192MB / 256MB / 512MB）。
// 固定 64MB 在低端机必 OOM，固定 8MB 在高端机又浪费。所以按可用堆动态算，再上下钳制。
object EditorLimits {

    // 文档内存系数：UTF-16 每字符 2 字节（×2）+ 行索引/临时对象余量（×1.1）≈ 2.2
    private const val MEMORY_FACTOR = 2.2

    // 文档最多占可用堆的比例：其余留给 Compose、图片、AI 会话
    private const val HEAP_SHARE = 0.35

    // 产品口径上限：再往上收益不抵成本（保存要 2 倍磁盘、搜索要全量扫描）
    const val MAX_EDITABLE_BYTES = 64L * 1024 * 1024

    // 下限：再低会出现"5MB 文件都打不开"，体验反而更差
    const val MIN_EDITABLE_BYTES = 8L * 1024 * 1024

    // 只读档上限：视口窗口读盘，不整份常驻，所以可以远大于可编辑档
    const val MAX_READONLY_BYTES = 200L * 1024 * 1024

    // 自动换行关闭阈值：大文件开换行会让滚动定位漂移且排版变贵
    const val WRAP_OFF_BYTES = 512L * 1024

    // 可编辑上限（字节）
    fun editableBytes(maxHeapBytes: Long): Long {
        val byHeap = (maxHeapBytes * HEAP_SHARE / MEMORY_FACTOR).toLong()
        return byHeap.coerceIn(MIN_EDITABLE_BYTES, MAX_EDITABLE_BYTES)
    }

    // 打开策略判定（纯函数，单测直钉）
    fun policyFor(fileBytes: Long, maxHeapBytes: Long): OpenPolicy = when {
        fileBytes <= editableBytes(maxHeapBytes) -> OpenPolicy.Editable
        fileBytes <= MAX_READONLY_BYTES -> OpenPolicy.ReadOnly
        else -> OpenPolicy.ExternalOnly
    }

    // 是否默认关自动换行
    fun wrapOffByDefault(fileBytes: Long): Boolean = fileBytes > WRAP_OFF_BYTES
}

// 打开策略三档（降级顺序：可编辑 → 只读 → 外部打开）
enum class OpenPolicy {
    // 全功能编辑
    Editable,

    // 只读查看（视口窗口读盘，不整份常驻）+ 可查找定位
    ReadOnly,

    // 交系统 ACTION_VIEW，复用现有 pendingOpenFile 机制
    ExternalOnly,
}
