package com.mine.minechat.core.editor.doc

// 行起始偏移索引：单一 IntArray + 二分定位，编辑后增量维护。
// 刻意不用 List<Int>——装箱后每行一个 Integer 对象，30 万行会凭空吃掉十几 MB，
// 而大文档的可行上限正是被内存钉死的。
//
// 增量维护的证明依据：编辑 [start, start+removed) → insertedLen 之后，
//   ① 起点 <= start 的行原样不动（start 落在 fromLine 内）；
//   ② 起点在 (start, start+removed] 的行全部消失（区间被删掉）；
//   ③ 起点 > start+removed 的行全部保留，偏移统一加 delta = insertedLen - removed；
//   ④ 新增的行起点只可能落在新文本的 [start, start+inserted) 区间内，重扫这一小段即可。
// 因为 ③ 的最小起点 > start+removed ⇒ 平移后 > start+inserted ⇒ 与 ④ 的重扫区间不重叠，
// 两者可以直接拼接，不存在顺序依赖。
internal class LineIndex(capacity: Int = DEFAULT_CAPACITY) {

    private var starts = IntArray(if (capacity < 1) DEFAULT_CAPACITY else capacity)
    // 重扫区间暂存（复用，避免每次按键新建数组）
    private var scanned = IntArray(SCRATCH_INIT)

    // 行数（恒 >= 1：空文档也有一行）
    var size: Int = 1
        private set

    init {
        starts[0] = 0
    }

    // 第 line 行的起始偏移
    fun start(line: Int): Int = starts[line]

    // 偏移 → 行号：找最大的 line 使 start(line) <= offset
    fun lineOf(offset: Int): Int {
        var lo = 0
        var hi = size - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (starts[mid] <= offset) lo = mid else hi = mid - 1
        }
        return lo
    }

    // 全量重建（仅加载 / 整体替换时调用）
    fun rebuild(charAt: (Int) -> Char, length: Int) {
        var line = 1
        ensureCapacity(1)
        starts[0] = 0
        for (i in 0 until length) {
            if (charAt(i) != NL) continue
            ensureCapacity(line + 1)
            starts[line] = i + 1
            line++
        }
        size = line
    }

    // 单次编辑后的增量维护：文本已改完，charAt/length 反映「改完之后」的缓冲。
    fun applyEdit(start: Int, removedLen: Int, insertedLen: Int, charAt: (Int) -> Char, length: Int) {
        if (start < 0 || start > length) return
        val fromLine = lineOf(start.coerceAtMost(maxOf(0, length)))
        val endOld = start + removedLen
        val endNew = start + insertedLen
        val delta = insertedLen - removedLen

        // ② 找第一个「起点 > endOld」的保留行
        var tail = fromLine + 1
        while (tail < size && starts[tail] <= endOld) tail++

        // ④ 重扫新文本 [start, endNew) 内产生的行起点
        var newCount = 0
        var i = start
        while (i < endNew && i < length) {
            if (charAt(i) == NL) {
                val next = i + 1
                // 只在区间内产出行起点；next == endNew 也属区间内（新行恰从插入末尾开始）
                if (next <= endNew) pushScanned(newCount++, next)
            }
            i++
        }

        // 拼接：前半 [0, fromLine] 不动；中段 = 重扫结果；后半 = 保留行整体平移 delta
        val tailLen = size - tail
        val newSize = fromLine + 1 + newCount + tailLen
        ensureCapacity(newSize)
        val tailTarget = fromLine + 1 + newCount
        if (tailLen > 0) {
            if (tailTarget > tail) {
                for (k in tailLen - 1 downTo 0) starts[tailTarget + k] = starts[tail + k] + delta
            } else {
                for (k in 0 until tailLen) starts[tailTarget + k] = starts[tail + k] + delta
            }
        }
        for (k in 0 until newCount) starts[fromLine + 1 + k] = scanned[k]
        size = maxOf(1, newSize)
    }

    private fun pushScanned(at: Int, value: Int) {
        if (at >= scanned.size) {
            var cap = scanned.size
            while (cap <= at) cap = cap shl 1
            scanned = scanned.copyOf(cap)
        }
        scanned[at] = value
    }

    private fun ensureCapacity(need: Int) {
        if (need <= starts.size) return
        var cap = starts.size
        while (cap < need) cap = cap shl 1
        starts = starts.copyOf(cap)
    }

    private companion object {
        const val DEFAULT_CAPACITY = 256
        const val SCRATCH_INIT = 64
        const val NL = '\n'
    }
}
