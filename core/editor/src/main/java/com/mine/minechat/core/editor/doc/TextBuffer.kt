package com.mine.minechat.core.editor.doc

// 文本存储：间隙缓冲（gap buffer）。一个 CharArray + 中间的"空洞"，插入/删除都发生在洞上。
// 为什么不用 String：编辑一次 String 就要整份复制（10MB 文档 = 每次按键 20MB 分配），
// 这是 BasicTextField 之外我们自己必须换掉的第一样东西。
// 为什么不用 List<String> 存行：20 万行就是 20 万个 String 对象头，白吃几 MB。
internal class TextBuffer(initial: String) {

    private var chars: CharArray
    // 洞 = [gapStart, gapEnd)，逻辑下标 < gapStart 直读，>= gapStart 偏移 gapEnd - gapStart
    private var gapStart: Int
    private var gapEnd: Int

    // 逻辑长度（不含洞）
    var length: Int
        private set

    init {
        val n = initial.length
        chars = CharArray(n + SLACK)
        initial.toCharArray().copyInto(chars, 0, 0, n)
        gapStart = n
        gapEnd = chars.size
        length = n
    }

    // 逻辑下标取字符
    fun charAt(index: Int): Char = chars[if (index < gapStart) index else gapEnd + (index - gapStart)]

    // 片段取出（用于渲染单行 / 保存整篇）
    fun substring(start: Int, end: Int): String {
        if (start < 0 || end > length || start > end) {
            throw IndexOutOfBoundsException("片段越界：[${start}, ${end}) / 长度 $length")
        }
        val n = end - start
        if (n == 0) return ""
        val out = CharArray(n)
        copyOut(start, out, 0, n)
        return String(out)
    }

    // 把逻辑片段拷进目标数组（供逐行渲染复用，不产生中间 String 之外的垃圾）
    fun copyOut(start: Int, dest: CharArray, destOffset: Int, count: Int) {
        val gapLen = gapEnd - gapStart
        val headLen = minOf(count, maxOf(0, gapStart - start))
        if (headLen > 0) System.arraycopy(chars, start, dest, destOffset, headLen)
        val tailCount = count - headLen
        if (tailCount > 0) {
            // 起点落在洞之后：逻辑 (start + headLen) 对应物理 (start + headLen + gapLen)
            System.arraycopy(chars, start + headLen + gapLen, dest, destOffset + headLen, tailCount)
        }
    }

    // 插入：先把洞挪到 offset，再往洞里写
    fun insert(offset: Int, text: CharSequence) {
        if (offset < 0 || offset > length) throw IndexOutOfBoundsException("插入越界：$offset / $length")
        val n = text.length
        if (n == 0) return
        moveGap(offset)
        ensureGap(n)
        for (i in 0 until n) chars[gapStart + i] = text[i]
        gapStart += n
        length += n
    }

    // 删除：洞挪到 offset，直接吞掉后面 len 个字符（不移数据）
    fun delete(offset: Int, len: Int) {
        if (offset < 0 || len < 0 || offset + len > length) {
            throw IndexOutOfBoundsException("删除越界：[${offset}, ${offset + len}) / $length")
        }
        if (len == 0) return
        moveGap(offset)
        gapEnd = minOf(chars.size, gapEnd + len)
        length -= len
    }

    // 从逻辑下标 from 起找第一个 ch，返回逻辑下标；找不到返回 -1。
    // 行索引增量重建靠它扫换行，避免整篇物化。
    fun indexOf(ch: Char, from: Int): Int {
        if (from < 0) return -1
        val gapLen = gapEnd - gapStart
        var i = from
        while (i < gapStart) {
            if (chars[i] == ch) return i
            i++
        }
        var j = if (i < gapStart) gapStart else gapEnd + (i - gapStart)
        while (j < chars.size) {
            // 物理下标 j 对应逻辑下标 j - gapLen
            if (chars[j] == ch) return j - gapLen
            j++
        }
        return -1
    }

    // 整篇物化（只在保存 / 外部读取时调用，不要在渲染热路径用）
    fun text(): String {
        val out = CharArray(length)
        copyOut(0, out, 0, length)
        return String(out)
    }

    // 洞挪到 offset：左移或右移，移动量 = 两段之间的距离
    private fun moveGap(offset: Int) {
        when {
            offset < gapStart -> {
                val move = gapStart - offset
                System.arraycopy(chars, offset, chars, gapEnd - move, move)
                gapStart -= move
                gapEnd -= move
            }

            offset > gapStart -> {
                val move = offset - gapStart
                System.arraycopy(chars, gapEnd, chars, gapStart, move)
                gapStart += move
                gapEnd += move
            }
        }
    }

    // 洞不够大就重建，保证重建后的洞 >= need。
    // 判据必须是「新容量 - 逻辑长度 >= need」，不是「新容量 - 旧洞长 >= need」——
    // 后者在逻辑长度很大时会误判为够大，导致写入越过洞尾覆盖真实数据（曾丢字符，随机对拍抓到）。
    private fun ensureGap(need: Int) {
        val gapLen = gapEnd - gapStart
        if (gapLen >= need) return
        // 需要 cap - length >= need
        var cap = chars.size
        val required = length + need
        while (cap < required) cap = cap shl 1
        val next = CharArray(cap)
        System.arraycopy(chars, 0, next, 0, gapStart)
        val tailLen = length - gapStart
        System.arraycopy(chars, gapEnd, next, cap - tailLen, tailLen)
        chars = next
        gapEnd = cap - tailLen
        // gapStart 不变
    }

    private companion object {
        // 初始留白：小文件不至于一插入就重建
        const val SLACK = 64
    }
}
