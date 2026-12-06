package com.mine.mio.core.contentui.cache

import com.mine.mio.core.contentui.render.MarkdownArtifact

import com.mine.mio.core.contentui.document.BaselineKind
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.InlineNode
import com.mine.mio.core.contentui.document.InlineStyleSpec
import com.mine.mio.core.contentui.document.ListItemModel
import com.mine.mio.core.contentui.document.SourceSpan
import com.mine.mio.core.contentui.document.TableCellModel
import com.mine.mio.core.contentui.document.TableRowModel
import com.mine.mio.core.contentui.document.TextAlignKind
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.zip.CRC32

// Stores the AST-first DocumentBlock tree. Reading it does not tokenize Markdown or parse HTML again.
object FinalMarkdownCodec {
    // Parser semantics are part of the persisted artifact identity, even when the wire layout is unchanged.
    const val VERSION = 5 // Removed deprecated BodyPaging blockPrefixChars index.

    private const val BLK_PARAGRAPH = 1
    private const val BLK_HEADING = 2
    private const val BLK_CODE_FENCE = 3
    private const val BLK_LIST = 4
    private const val BLK_BLOCKQUOTE = 5
    private const val BLK_TABLE = 6
    private const val BLK_THEMATIC_BREAK = 7
    private const val BLK_MATH = 8
    private const val BLK_IMAGE = 9
    private const val BLK_DETAILS = 10
    private const val BLK_STYLED_CONTAINER = 11
    private const val BLK_SVG = 12

    private const val INL_TEXT = 1
    private const val INL_LINE_BREAK = 2
    private const val INL_STRONG = 3
    private const val INL_EMPHASIS = 4
    private const val INL_STRIKETHROUGH = 5
    private const val INL_CODE_SPAN = 6
    private const val INL_LINK = 7
    private const val INL_MATH = 8
    private const val INL_IMAGE = 9
    private const val INL_STYLED_SPAN = 10

    private const val MAX_NESTING_DEPTH = 64

    fun encode(artifact: MarkdownArtifact, limit: Long): ByteArray? = try {
        val bytes = LimitedBuffer(limit)
        val out = DataOutputStream(bytes)
        out.writeInt(VERSION)
        out.writeInt(artifact.formulas.size)
        artifact.formulas.forEach { out.writeString(it) }
        out.writeBlocks(artifact.blocks, 0)
        out.writeInt(bytes.checksum())
        bytes.toByteArray()
    } catch (_: IOException) {
        null
    }

    fun decode(bytes: ByteArray): MarkdownArtifact? = try {
        if (bytes.size < Int.SIZE_BYTES) throw IOException("Missing Markdown checksum")
        val length = bytes.size - Int.SIZE_BYTES
        if (CRC32().apply { update(bytes, 0, length) }.value.toInt() !=
            DataInputStream(ByteArrayInputStream(bytes, length, Int.SIZE_BYTES)).readInt()
        ) throw IOException("Invalid Markdown checksum")
        val input = DataInputStream(ByteArrayInputStream(bytes, 0, length))
        if (input.readInt() != VERSION) throw IOException("Unsupported Markdown cache version")
        val formulas = List(input.readCount(Int.SIZE_BYTES)) { input.readString() }
        val blocks = input.readBlocks(0)
        if (input.available() != 0) {
            throw IOException("Trailing bytes in Markdown artifact")
        }
        MarkdownArtifact(formulas = formulas, blocks = blocks)
    } catch (_: IOException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun DataOutputStream.writeBlocks(blocks: List<DocumentBlock>, depth: Int) {
        if (depth > MAX_NESTING_DEPTH) throw IOException("Nesting depth exceeded")
        writeInt(blocks.size)
        for (block in blocks) {
            writeString(block.blockId)
            when (block) {
                is DocumentBlock.Paragraph -> {
                    writeByte(BLK_PARAGRAPH)
                    writeAlign(block.textAlign)
                    writeStyleSpec(block.style)
                    writeInlines(block.inlines, depth + 1)
                }
                is DocumentBlock.Heading -> {
                    writeByte(BLK_HEADING)
                    writeByte(block.level)
                    writeAlign(block.textAlign)
                    writeStyleSpec(block.style)
                    writeInlines(block.inlines, depth + 1)
                }
                is DocumentBlock.CodeFence -> {
                    writeByte(BLK_CODE_FENCE)
                    writeString(block.language)
                    writeString(block.code)
                    writeString(block.rawCode)
                    writeBoolean(block.closed)
                    writeInt(block.codeOrdinal)
                }
                is DocumentBlock.ListBlock -> {
                    writeByte(BLK_LIST)
                    writeBoolean(block.ordered)
                    writeInt(block.startNumber)
                    writeBoolean(block.tight)
                    writeInt(block.items.size)
                    for (item in block.items) {
                        writeString(item.blockId)
                        writeInt(item.ordinal ?: -1)
                        writeBlocks(item.blocks, depth + 1)
                    }
                }
                is DocumentBlock.Blockquote -> {
                    writeByte(BLK_BLOCKQUOTE)
                    writeBlocks(block.children, depth + 1)
                }
                is DocumentBlock.Table -> {
                    writeByte(BLK_TABLE)
                    writeInt(block.alignments.size)
                    block.alignments.forEach { writeAlign(it) }
                    writeInt(block.rows.size)
                    for (row in block.rows) {
                        writeBoolean(row.isHeader)
                        writeInt(row.cells.size)
                        for (cell in row.cells) {
                            writeAlign(cell.align)
                            writeBoolean(cell.isHeader)
                            writeInlines(cell.inlines, depth + 1)
                        }
                    }
                }
                is DocumentBlock.ThematicBreak -> writeByte(BLK_THEMATIC_BREAK)
                is DocumentBlock.MathBlock -> {
                    writeByte(BLK_MATH)
                    writeString(block.latex)
                    writeInt(block.formulaIndex)
                }
                is DocumentBlock.ImageBlock -> {
                    writeByte(BLK_IMAGE)
                    writeString(block.src)
                    writeString(block.alt)
                }
                is DocumentBlock.SvgBlock -> {
                    writeByte(BLK_SVG)
                    writeString(block.svgXml)
                    writeFloat(block.widthDp)
                    writeFloat(block.heightDp)
                }
                is DocumentBlock.Details -> {
                    writeByte(BLK_DETAILS)
                    writeBoolean(block.openByDefault)
                    writeInlines(block.summary, depth + 1)
                    writeBlocks(block.children, depth + 1)
                }
                is DocumentBlock.StyledContainer -> {
                    writeByte(BLK_STYLED_CONTAINER)
                    writeString(block.tagName)
                    writeAlign(block.textAlign)
                    writeStyleSpec(block.style)
                    writeBlocks(block.children, depth + 1)
                }
            }
        }
    }

    private fun DataInputStream.readBlocks(depth: Int): List<DocumentBlock> {
        if (depth > MAX_NESTING_DEPTH) throw IOException("Nesting depth exceeded")
        val count = readCount(1)
        return List(count) {
            val blockId = readString()
            when (readUnsignedByte()) {
                BLK_PARAGRAPH -> DocumentBlock.Paragraph(
                    blockId = blockId,
                    textAlign = readAlign(),
                    style = readStyleSpec(),
                    inlines = readInlines(depth + 1),
                )
                BLK_HEADING -> DocumentBlock.Heading(
                    blockId = blockId,
                    level = readUnsignedByte(),
                    textAlign = readAlign(),
                    style = readStyleSpec(),
                    inlines = readInlines(depth + 1),
                )
                BLK_CODE_FENCE -> DocumentBlock.CodeFence(
                    blockId = blockId,
                    language = readString(),
                    code = readString(),
                    rawCode = readString(),
                    closed = readBoolean(),
                    codeOrdinal = readInt(),
                )
                BLK_LIST -> {
                    val ordered = readBoolean()
                    val startNum = readInt()
                    val tight = readBoolean()
                    val itemCount = readCount(1)
                    val items = List(itemCount) {
                        val liId = readString()
                        val ord = readInt().takeIf { it >= 0 }
                        ListItemModel(liId, ord, readBlocks(depth + 1), SourceSpan.EMPTY)
                    }
                    DocumentBlock.ListBlock(blockId, ordered, startNum, tight, items)
                }
                BLK_BLOCKQUOTE -> DocumentBlock.Blockquote(blockId, readBlocks(depth + 1))
                BLK_TABLE -> {
                    val aligns = List(readCount(1)) { readAlign() }
                    val rows = List(readCount(1)) {
                        val isHeader = readBoolean()
                        val cells = List(readCount(1)) {
                            val cellAlign = readAlign()
                            val cellHeader = readBoolean()
                            TableCellModel(readInlines(depth + 1), cellAlign, cellHeader)
                        }
                        TableRowModel(cells, isHeader)
                    }
                    DocumentBlock.Table(blockId, aligns, rows)
                }
                BLK_THEMATIC_BREAK -> DocumentBlock.ThematicBreak(blockId)
                BLK_MATH -> DocumentBlock.MathBlock(blockId, readString(), readInt())
                BLK_IMAGE -> DocumentBlock.ImageBlock(blockId, readString(), readString())
                BLK_SVG -> DocumentBlock.SvgBlock(blockId, readString(), readFloat(), readFloat())
                BLK_DETAILS -> {
                    val open = readBoolean()
                    val summary = readInlines(depth + 1)
                    val children = readBlocks(depth + 1)
                    DocumentBlock.Details(blockId, summary, children, open)
                }
                BLK_STYLED_CONTAINER -> {
                    val tag = readString()
                    val align = readAlign()
                    val style = readStyleSpec()
                    val children = readBlocks(depth + 1)
                    DocumentBlock.StyledContainer(blockId, tag, style, align, children)
                }
                else -> throw IOException("Unsupported Markdown cache block")
            }
        }
    }

    private fun DataOutputStream.writeInlines(inlines: List<InlineNode>, depth: Int) {
        if (depth > MAX_NESTING_DEPTH) throw IOException("Inline nesting depth exceeded")
        writeInt(inlines.size)
        for (node in inlines) {
            when (node) {
                is InlineNode.Text -> { writeByte(INL_TEXT); writeString(node.value) }
                is InlineNode.LineBreak -> { writeByte(INL_LINE_BREAK); writeBoolean(node.hard) }
                is InlineNode.Strong -> { writeByte(INL_STRONG); writeInlines(node.children, depth + 1) }
                is InlineNode.Emphasis -> { writeByte(INL_EMPHASIS); writeInlines(node.children, depth + 1) }
                is InlineNode.Strikethrough -> { writeByte(INL_STRIKETHROUGH); writeInlines(node.children, depth + 1) }
                is InlineNode.CodeSpan -> { writeByte(INL_CODE_SPAN); writeString(node.code) }
                is InlineNode.Link -> { writeByte(INL_LINK); writeString(node.href); writeInlines(node.children, depth + 1) }
                is InlineNode.InlineMath -> { writeByte(INL_MATH); writeString(node.latex); writeInt(node.formulaIndex) }
                is InlineNode.InlineImage -> { writeByte(INL_IMAGE); writeString(node.src); writeString(node.alt) }
                is InlineNode.StyledSpan -> {
                    writeByte(INL_STYLED_SPAN)
                    writeStyleSpec(node.style)
                    writeInlines(node.children, depth + 1)
                }
            }
        }
    }

    private fun DataInputStream.readInlines(depth: Int): List<InlineNode> {
        if (depth > MAX_NESTING_DEPTH) throw IOException("Inline nesting depth exceeded")
        return List(readCount(1)) {
            when (readUnsignedByte()) {
                INL_TEXT -> InlineNode.Text(readString())
                INL_LINE_BREAK -> InlineNode.LineBreak(readBoolean())
                INL_STRONG -> InlineNode.Strong(readInlines(depth + 1))
                INL_EMPHASIS -> InlineNode.Emphasis(readInlines(depth + 1))
                INL_STRIKETHROUGH -> InlineNode.Strikethrough(readInlines(depth + 1))
                INL_CODE_SPAN -> InlineNode.CodeSpan(readString())
                INL_LINK -> InlineNode.Link(readString(), readInlines(depth + 1))
                INL_MATH -> InlineNode.InlineMath(readString(), readInt())
                INL_IMAGE -> InlineNode.InlineImage(readString(), readString())
                INL_STYLED_SPAN -> InlineNode.StyledSpan(readStyleSpec() ?: InlineStyleSpec(), readInlines(depth + 1))
                else -> throw IOException("Unsupported Markdown cache inline")
            }
        }
    }

    private fun DataOutputStream.writeAlign(align: TextAlignKind?) = writeByte(align?.ordinal ?: 0xFF)

    private fun DataInputStream.readAlign(): TextAlignKind? {
        val code = readUnsignedByte()
        if (code == 0xFF) return null
        return TextAlignKind.entries.getOrNull(code) ?: throw IOException("Invalid TextAlignKind $code")
    }

    private fun DataOutputStream.writeStyleSpec(style: InlineStyleSpec?) {
        if (style == null || style.isEmpty) {
            writeBoolean(false)
            return
        }
        writeBoolean(true)
        var mask = 0
        if (style.colorArgb != null) mask = mask or 1
        if (style.backgroundArgb != null) mask = mask or 2
        if (style.fontWeightBold != null) mask = mask or 4
        if (style.fontStyleItalic != null) mask = mask or 8
        if (style.underline) mask = mask or 16
        if (style.lineThrough) mask = mask or 32
        if (style.fontSizeEm != null) mask = mask or 64
        if (style.baselineShift != null) mask = mask or 128
        if (style.fontFamilyMonospace) mask = mask or 256
        if (style.markHighlight) mask = mask or 512
        writeShort(mask)
        style.colorArgb?.let(::writeLong)
        style.backgroundArgb?.let(::writeLong)
        style.fontWeightBold?.let(::writeBoolean)
        style.fontStyleItalic?.let(::writeBoolean)
        style.fontSizeEm?.let(::writeFloat)
        style.baselineShift?.let { writeByte(it.ordinal) }
    }

    private fun DataInputStream.readStyleSpec(): InlineStyleSpec? {
        if (!readBoolean()) return null
        val mask = readUnsignedShort()
        val color = if ((mask and 1) != 0) readLong() else null
        val bg = if ((mask and 2) != 0) readLong() else null
        val bold = if ((mask and 4) != 0) readBoolean() else null
        val italic = if ((mask and 8) != 0) readBoolean() else null
        val sizeEm = if ((mask and 64) != 0) readFloat() else null
        val baseline = if ((mask and 128) != 0) {
            val ord = readUnsignedByte()
            BaselineKind.entries.getOrNull(ord) ?: throw IOException("Invalid BaselineKind $ord")
        } else null
        return InlineStyleSpec(
            colorArgb = color,
            backgroundArgb = bg,
            fontWeightBold = bold,
            fontStyleItalic = italic,
            underline = (mask and 16) != 0,
            lineThrough = (mask and 32) != 0,
            fontSizeEm = sizeEm,
            baselineShift = baseline,
            fontFamilyMonospace = (mask and 256) != 0,
            markHighlight = (mask and 512) != 0,
        )
    }

    private fun DataInputStream.readCount(unit: Int): Int =
        readInt().also { if (it !in 0..available() / unit) throw IOException("Invalid Markdown cache length") }

    private fun DataInputStream.readString(): String =
        ByteArray(readCount(1)).also(::readFully).toString(Charsets.UTF_8)

    private fun DataOutputStream.writeString(value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        writeInt(bytes.size)
        write(bytes)
    }

    private class LimitedBuffer(private val limit: Long) : OutputStream() {
        private val bytes = ByteArrayOutputStream()
        private val crc = CRC32()

        override fun write(value: Int) {
            checkCapacity(1)
            bytes.write(value)
            crc.update(value)
        }

        override fun write(data: ByteArray, start: Int, count: Int) {
            checkCapacity(count)
            bytes.write(data, start, count)
            crc.update(data, start, count)
        }

        private fun checkCapacity(count: Int) {
            if (bytes.size().toLong() + count > limit) throw IOException("Markdown cache entry exceeds budget")
        }

        fun checksum(): Int = crc.value.toInt()
        fun toByteArray(): ByteArray = bytes.toByteArray()
    }
}
