package com.mine.minechat.feature.chat.message.parts.richtext

import org.jsoup.nodes.Attribute
import org.jsoup.nodes.CDataNode
import org.jsoup.nodes.Comment
import org.jsoup.nodes.DataNode
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.parser.ParseSettings
import org.jsoup.parser.Tag
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.zip.CRC32

// Stores the sanitized block tree. Reading it does not tokenize Markdown or parse HTML again.
internal object FinalMarkdownCodec {
    const val VERSION = 1
    private const val ELEMENT = 1
    private const val TEXT = 2
    private const val CDATA = 3
    private const val DATA = 4
    private const val COMMENT = 5

    fun encode(artifact: MarkdownArtifact, limit: Long): ByteArray? = try {
        val bytes = LimitedBuffer(limit)
        val out = DataOutputStream(bytes)
        out.writeInt(VERSION)
        out.writeInt(artifact.formulas.size)
        artifact.formulas.forEach { out.writeString(it) }
        out.writeInt(artifact.blockPrefixChars.size)
        artifact.blockPrefixChars.forEach(out::writeInt)
        out.writeInt(artifact.blocks.size)
        val pending = ArrayDeque<Node>()
        artifact.blocks.asReversed().forEach(pending::addLast)
        while (pending.isNotEmpty()) {
            when (val node = pending.removeLast()) {
                is Element -> {
                    out.writeByte(ELEMENT)
                    out.writeString(node.tagName())
                    out.writeString(node.tag().namespace())
                    val attributes = node.attributes().asList()
                    out.writeInt(attributes.size)
                    for (attribute in attributes) {
                        out.writeString(attribute.key)
                        out.writeBoolean(attribute.hasDeclaredValue())
                        if (attribute.hasDeclaredValue()) out.writeString(attribute.value)
                    }
                    out.writeInt(node.childNodeSize())
                    node.childNodes().asReversed().forEach(pending::addLast)
                }
                is CDataNode -> out.writeLeaf(CDATA, node.wholeText)
                is TextNode -> out.writeLeaf(TEXT, node.wholeText)
                is DataNode -> out.writeLeaf(DATA, node.wholeData)
                is Comment -> out.writeLeaf(COMMENT, node.data)
                else -> throw IOException("Unsupported cached DOM node")
            }
        }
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
        val prefix = IntArray(input.readCount(Int.SIZE_BYTES)) { input.readInt() }
        val document = Document.createShell("")
        val rootCount = input.readCount(1)
        val pending = ArrayDeque<Children>()
        pending.addLast(Children(document.body(), rootCount))
        while (pending.isNotEmpty()) {
            val parent = pending.last()
            if (parent.remaining == 0) {
                pending.removeLast()
                continue
            }
            parent.remaining--
            val node = when (input.readUnsignedByte()) {
                ELEMENT -> {
                    val element = Element(Tag.valueOf(input.readString(), input.readString(), ParseSettings.preserveCase), "")
                    repeat(input.readCount(Int.SIZE_BYTES + 1)) {
                        val name = input.readString()
                        val value = if (input.readBoolean()) input.readString() else null
                        element.attributes().put(Attribute(name, value))
                    }
                    pending.addLast(Children(element, input.readCount(1)))
                    element
                }
                TEXT -> TextNode(input.readString())
                CDATA -> CDataNode(input.readString())
                DATA -> DataNode(input.readString())
                COMMENT -> Comment(input.readString())
                else -> throw IOException("Unsupported Markdown cache node")
            }
            parent.element.appendChild(node)
        }
        if (input.available() != 0 || prefix.isNotEmpty() && prefix.size != rootCount + 1) {
            throw IOException("Invalid Markdown block index")
        }
        MarkdownArtifact(formulas, document, savedPrefix = prefix)
    } catch (_: IOException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private class Children(val element: Element, var remaining: Int)

    private fun DataInputStream.readCount(unit: Int): Int =
        readInt().also { if (it !in 0..available() / unit) throw IOException("Invalid Markdown cache length") }

    private fun DataInputStream.readString(): String =
        ByteArray(readCount(1)).also(::readFully).toString(Charsets.UTF_8)

    private fun DataOutputStream.writeString(value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        writeInt(bytes.size)
        write(bytes)
    }

    private fun DataOutputStream.writeLeaf(kind: Int, value: String) {
        writeByte(kind)
        writeString(value)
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
