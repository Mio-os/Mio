package com.mine.mio.core.contentui.document

/** Checkpoints store only coordinates and edits, never UI layout objects. */
internal class SelectionMapPreparation {
    data class Checkpoint(val s2: Int, val s3: Int, val emitted: Boolean, val edits: Int)
    var blocks: List<DocumentBlock> = emptyList()
    var checkpoints: List<Checkpoint> = emptyList()
    var edits: List<IntervalEdit> = emptyList()
    fun reusablePrefix(next: List<DocumentBlock>): Int {
        var count = 0
        while (count < minOf(blocks.size, next.size) && blocks[count] === next[count]) count++
        return count
    }
}
