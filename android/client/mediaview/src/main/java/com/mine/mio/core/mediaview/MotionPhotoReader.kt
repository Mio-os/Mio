package com.mine.mio.core.mediaview

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.parsers.ParserConfigurationException
import org.w3c.dom.DOMException
import org.w3c.dom.Element
import org.xml.sax.EntityResolver
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler

private const val CameraNamespace = "http://ns.google.com/photos/1.0/camera/"
private const val OplusNamespace = "http://ns.oplus.com/photos/1.0/camera/"
private const val ContainerNamespace = "http://ns.google.com/photos/1.0/container/"
private const val ItemNamespace = "http://ns.google.com/photos/1.0/container/item/"
private const val RdfNamespace = "http://www.w3.org/1999/02/22-rdf-syntax-ns#"
private const val XIncludeNamespace = "http://www.w3.org/2001/XInclude"
private const val FileTypeBox = 0x66747970 // ftyp
private val XmpHeader = "http://ns.adobe.com/xap/1.0/\u0000".encodeToByteArray()

data class MotionPhotoVideo(val offset: Long, val length: Long)

fun readMotionPhotoVideo(file: File): MotionPhotoVideo? = try {
    RandomAccessFile(file, "r").use { it.readMotionPhotoVideo() }
} catch (_: IOException) {
    null
} catch (_: SAXException) {
    null
} catch (_: ParserConfigurationException) {
    null
} catch (_: DOMException) {
    null
}

private fun RandomAccessFile.readMotionPhotoVideo(): MotionPhotoVideo? {
    if (readUnsignedShort() != 0xFFD8) return null
    val fileSize = length()
    val header = ByteArray(XmpHeader.size)
    while (readUnsignedByte() == 0xFF) {
        var marker = readUnsignedByte()
        while (marker == 0xFF) marker = readUnsignedByte()
        when (marker) {
            0xDA, 0xD9 -> return null // SOS, EOI
            0x01, in 0xD0..0xD7 -> continue // Standalone markers
        }
        val size = readUnsignedShort() - 2
        val end = filePointer + size
        if (size < 0 || end > fileSize) return null
        if (marker == 0xE1 && size > header.size) {
            readFully(header)
            if (header.contentEquals(XmpHeader)) {
                val packet = ByteArray(size - header.size).also { readFully(it) }
                val video = parseMotionPhotoXmp(packet.decodeToString(), fileSize) ?: return null
                return video.takeIf { it.offset >= end && hasFileTypeBox(it) }
            }
        }
        seek(end)
    }
    return null
}

internal fun parseMotionPhotoXmp(
    packet: String,
    fileSize: Long,
    factoryProvider: () -> DocumentBuilderFactory = DocumentBuilderFactory::newInstance,
): MotionPhotoVideo? {
    if (packet.contains("<!DOCTYPE", ignoreCase = true) ||
        packet.contains("<!ENTITY", ignoreCase = true) ||
        packet.contains(XIncludeNamespace, ignoreCase = true)
    ) {
        return null
    }
    // Android 内置 Harmony DocumentBuilderFactoryImpl 未覆写 setXIncludeAware，调用必抛 UnsupportedOperationException；
    // 通过前置词法拦截 XInclude 命名空间 + 关闭实体展开 + 空 EntityResolver 兼顾安全与全版本 Android 兼容。
    val factory = factoryProvider().apply {
        isNamespaceAware = true
        isExpandEntityReferences = false
    }
    val xml = factory.newDocumentBuilder().apply {
        setErrorHandler(DefaultHandler())
        setEntityResolver(EntityResolver { _, _ -> InputSource(StringReader("")) })
    }.parse(InputSource(StringReader(packet.trimEnd('\u0000').removePrefix("\uFEFF"))))
    val descriptions = xml.getElementsByTagNameNS(RdfNamespace, "Description")
    fun attribute(namespace: String, name: String): String? = (0 until descriptions.length)
        .firstNotNullOfOrNull { (descriptions.item(it) as Element).attribute(namespace, name) }

    val motion = attribute(CameraNamespace, "MotionPhoto") ?: attribute(CameraNamespace, "MicroVideo")
    if (motion?.toIntOrNull() != 1) return null

    val directory = xml.getElementsByTagNameNS(ContainerNamespace, "Directory").item(0) as? Element
    val video = if (directory != null) {
        directory.videoItem(fileSize)
    } else {
        attribute(CameraNamespace, "MicroVideoOffset")?.toLongOrNull()
            ?.takeIf { it in 1..fileSize }
            ?.let { MotionPhotoVideo(fileSize - it, it) }
    } ?: return null

    val oplusLength = attribute(OplusNamespace, "VideoLength") ?: return video
    val length = oplusLength.toLongOrNull()?.takeIf { it in 1..video.length } ?: return null
    return video.copy(length = length)
}

private fun Element.videoItem(fileSize: Long): MotionPhotoVideo? {
    val items = getElementsByTagNameNS(ContainerNamespace, "Item")
    var end = fileSize
    var containsVideo = false
    for (index in items.length - 1 downTo 1) {
        val item = items.item(index) as Element
        val length = item.attribute(ItemNamespace, "Length")?.toLongOrNull() ?: return null
        if (length !in 0..end) return null
        val mime = item.attribute(ItemNamespace, "Mime")
        containsVideo = containsVideo || (item.attribute(ItemNamespace, "Semantic") == "MotionPhoto" &&
            (mime == "video/mp4" || mime == "video/quicktime"))
        val start = end - length
        if (containsVideo && length > 0) return MotionPhotoVideo(start, length)
        end = start
    }
    return null
}

private fun Element.attribute(namespace: String, name: String): String? =
    getAttributeNS(namespace, name).trim().ifEmpty { null }

private fun RandomAccessFile.hasFileTypeBox(video: MotionPhotoVideo): Boolean {
    if (video.length < 16) return false
    seek(video.offset)
    val size = readInt().toLong() and 0xFFFF_FFFFL
    return size in 16..video.length && readInt() == FileTypeBox
}
