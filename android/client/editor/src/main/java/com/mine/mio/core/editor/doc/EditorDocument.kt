package com.mine.mio.core.editor.doc

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

// 编辑器文档模型：间隙缓冲文本 + 行索引 + 全局撤销栈。
// 全文唯一内容真相源；UI 只读它，只经 replace()/replaceBlock() 改它。
//
// 为什么这里要自己实现而不直接用 String/List<String>：
//   ① String 不可变 ⇒ 每次按键全量复制，10MB 文档一次就是几十 MB 分配；
//   ② List<String> 存行 ⇒ 每行一个对象头，30 万行白吃十几 MB；
//   ③ 撤销若存全文快照 ⇒ 十几步就 OOM，必须存操作增量。
// 唯一构造入口在本类内；外部（含测试）走 of()
class EditorDocument private constructor(
    initial: String,
    // 每块渲染多少行（分块虚拟化粒度）
    val blockLines: Int,
) {

    // 一次撤销单位：正向是「删掉 removed、插入 inserted」；逆向反之。
    // 只存这次编辑真正涉及的那段文本，不存全文。
    private class UndoEntry(val start: Int, val removed: String, val inserted: String)

    private val buffer = TextBuffer(initial)
    private val lines = LineIndex()
    private val undoStack = ArrayDeque<UndoEntry>()
    private val redoStack = ArrayDeque<UndoEntry>()

    // 修订号（Compose Snapshot 状态）：内容每变一次 +1，供 UI / 块数 / 状态栏与着色自动感知重组
    var revision: Long by mutableLongStateOf(0L)
        private set

    // 是否有未保存修改
    var dirty: Boolean by mutableStateOf(false)
        private set

    init {
        lines.rebuild({ buffer.charAt(it) }, buffer.length)
    }

    val length: Int get() = buffer.length
    val lineCount: Int get() = lines.size
    val blockCount: Int get() = if (lines.size == 0) 0 else (lines.size + blockLines - 1) / blockLines
    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    // 第 line 行文本（不含换行符）
    fun lineText(line: Int): String {
        val from = lines.start(line)
        val to = if (line + 1 < lines.size) lines.start(line + 1) - 1 else buffer.length
        return if (to <= from) "" else buffer.substring(from, to)
    }

    // 第 block 块覆盖的行区间
    fun blockRange(block: Int): IntRange {
        val from = block * blockLines
        if (from >= lines.size) return IntRange.EMPTY
        val to = minOf(lines.size, from + blockLines) - 1
        return from..to
    }

    // 第 block 块首字符在全文中的偏移（越界回退至文末）
    fun blockStartOffset(block: Int): Int {
        val firstLine = block * blockLines
        if (firstLine < 0) return 0
        if (firstLine >= lines.size) return buffer.length
        return lines.start(firstLine)
    }

    // 全文字符偏移 → (所属块号, 块内局部偏移)：用于跨块回车/粘贴时无损移交焦点与光标
    fun blockAndLocalOffset(charOffset: Int): Pair<Int, Int> {
        val clamped = charOffset.coerceIn(0, buffer.length)
        val line = lines.lineOf(clamped)
        val targetBlock = line / blockLines
        val localOffset = (clamped - blockStartOffset(targetBlock)).coerceAtLeast(0)
        return targetBlock to localOffset
    }

    // 行区间 → 含换行的文本（块内编辑框的初始值）
    fun textOfLines(fromLine: Int, toLine: Int): String {
        if (toLine < fromLine || fromLine < 0 || toLine >= lines.size) return ""
        val from = lines.start(fromLine)
        val to = if (toLine + 1 < lines.size) lines.start(toLine + 1) else buffer.length
        return if (to <= from) "" else buffer.substring(from, to)
    }

    // 整篇物化：保存 / 外部读取专用，渲染热路径禁用
    fun text(): String = buffer.text()

    // 单次替换，进一次撤销栈
    fun replace(start: Int, removed: Int, inserted: String) {
        if (removed <= 0 && inserted.isEmpty()) return
        val safeStart = start.coerceIn(0, buffer.length)
        val safeRemoved = removed.coerceIn(0, buffer.length - safeStart)
        val removedText = if (safeRemoved == 0) "" else buffer.substring(safeStart, safeStart + safeRemoved)
        mutate(safeStart, removedText, inserted)
        // 撤销栈必须有界：每块回灌都是"整块文本"，一路编辑几小时会把它撑成全文的几十倍。
        // 超上限就丢最老的一条（正向的编辑已被后续编辑覆盖，丢它不影响最近的可撤销性）。
        while (undoStack.size >= UNDO_LIMIT) undoStack.removeFirst()
        undoStack.addLast(UndoEntry(safeStart, removedText, inserted))
        redoStack.clear()
    }

    // 整块替换：把 [fromLine, toLine] 这段文本整体替换成 newBlockText（块内编辑回灌的唯一入口）。
    // 行数可能变（用户敲了回车），所以不做逐行 diff——整段替换语义最清楚。
    //
    // ⚠ 绝不做 trimEnd('\n')+'\n' 之类的"归一化"：那会
    //   ① 把用户在块尾敲的多个空行悄悄吞成一个（输入被吃）；
    //   ② 让"全选块内容再删除"永远删不掉最后一行的换行（表现为删不干净、光标被弹回）。
    // 块边界该不该合并由用户输入决定——用户删掉块尾换行就表示要把下一行接上来，
    // 这是合法编辑，重新分块由 blockRange 下次计算自然收敛。
    fun replaceBlock(fromLine: Int, toLine: Int, newBlockText: String) {
        if (toLine < fromLine || fromLine < 0 || fromLine >= lines.size) return
        val start = lines.start(fromLine)
        val end = if (toLine + 1 < lines.size) lines.start(toLine + 1) else buffer.length
        replace(start, end - start, newBlockText)
    }

    fun undo() {
        val entry = undoStack.removeLastOrNull() ?: return
        // 逆向：先删掉正向插入的，再写回正向删除的
        mutate(entry.start, entry.inserted, entry.removed)
        redoStack.addLast(entry)
    }

    fun redo() {
        val entry = redoStack.removeLastOrNull() ?: return
        mutate(entry.start, entry.removed, entry.inserted)
        undoStack.addLast(entry)
    }

    fun markSaved() {
        dirty = false
    }

    // 唯一的物理写入口：保证 buffer / lines / revision / dirty 四者一致
    private fun mutate(start: Int, deleteText: String, insertText: String) {
        if (deleteText.isNotEmpty()) buffer.delete(start, deleteText.length)
        if (insertText.isNotEmpty()) buffer.insert(start, insertText)
        lines.applyEdit(start, deleteText.length, insertText.length, { buffer.charAt(it) }, buffer.length)
        revision++
        dirty = true
    }

    companion object {
        // 唯一对外构造入口：从原始文本建文档（行索引一次性建好）
        fun of(text: String, blockLines: Int = DEFAULT_BLOCK_LINES): EditorDocument =
            EditorDocument(text, blockLines)

        // 每块行数：手机上略多于一屏，兼顾块数与可见区安全
        const val DEFAULT_BLOCK_LINES = 40

        // 撤销栈深度上限：整块回灌下每条约等于一块文本量，200 条足够覆盖一次连续编辑
        const val UNDO_LIMIT = 200
    }
}
