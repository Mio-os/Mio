package com.mine.mio.core.mediaview

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Path
import javax.xml.parsers.DocumentBuilder
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class MotionPhotoReaderTest {
    @TempDir
    lateinit var dir: Path

    private val mp4 = ByteBuffer.allocate(24)
        .putInt(24).put("ftypisom".encodeToByteArray()).putInt(0)
        .put("isomavc1".encodeToByteArray()).array()

    @Test
    fun `locates video between gain map and another directory item`() {
        val gainMap = ByteArray(13)
        val tail = ByteArray(11)
        val directory = directory(
            item("GainMap", "image/jpeg", gainMap.size),
            item("MotionPhoto", "video/mp4", mp4.size),
            item("Metadata", "application/octet-stream", tail.size),
        )
        val (file, jpegSize) = photo(xmp(directory = directory), gainMap + mp4 + tail)

        assertEquals(MotionPhotoVideo(jpegSize + gainMap.size, mp4.size.toLong()), readMotionPhotoVideo(file))
    }

    @Test
    fun `locates a legacy microvideo by its offset from the end`() {
        val (file, jpegSize) = photo(xmp(camera = "g:MicroVideo=\"1\" g:MicroVideoOffset=\"${mp4.size}\""))

        assertEquals(MotionPhotoVideo(jpegSize, mp4.size.toLong()), readMotionPhotoVideo(file))
    }

    @Test
    fun `clips the OPPO vendor trailer using the declared video length`() {
        val trailer = ByteArray(75)
        val dir = directory(item("MotionPhoto", "video/mp4", mp4.size + trailer.size))
        val xml = xmp(camera = "g:MotionPhoto=\"1\" op:VideoLength=\"${mp4.size}\"", directory = dir)
        val (file, jpegSize) = photo(xml, mp4 + trailer)

        assertEquals(MotionPhotoVideo(jpegSize, mp4.size.toLong()), readMotionPhotoVideo(file))
    }

    @Test
    fun `uses a static cover for a plain JPEG`() {
        val (file) = photo(null, byteArrayOf())
        assertNull(readMotionPhotoVideo(file))
    }

    @Test
    fun `respects an explicit off flag even when the embedded video is present`() {
        val flags = "g:MotionPhoto=\"0\" g:MicroVideo=\"1\" g:MicroVideoOffset=\"${mp4.size}\""
        val (file) = photo(xmp(camera = flags))
        assertNull(readMotionPhotoVideo(file))
    }

    @Test
    fun `uses a static cover when the XMP still points to a stripped video`() {
        val (file) = photo(xmp(directory = directory(item("MotionPhoto", "video/mp4", mp4.size))), byteArrayOf())
        assertNull(readMotionPhotoVideo(file))
    }

    @Test
    fun `rejects a vendor length beyond the containing item`() {
        val xml = xmp(
            camera = "g:MotionPhoto=\"1\" op:VideoLength=\"${mp4.size + 1}\"",
            directory = directory(item("MotionPhoto", "video/mp4", mp4.size)),
        )
        val (file) = photo(xml)
        assertNull(readMotionPhotoVideo(file))
    }

    @Test
    fun `rejects lowercase doctype and entity declarations in XMP`() {
        val doctypeXmp = "<!doctype foo [<!ENTITY xxe SYSTEM \"file:///etc/passwd\">]>${xmp()}"
        val (file) = photo(doctypeXmp)
        assertNull(readMotionPhotoVideo(file))
    }

    @Test
    fun `rejects xinclude namespace declarations in XMP`() {
        val xincludeXmp = xmp(
            directory = """<xi:include xmlns:xi="http://www.w3.org/2001/XInclude" href="file:///etc/passwd"/>""",
        )
        val (file) = photo(xincludeXmp)
        assertNull(readMotionPhotoVideo(file))
    }

    @Test
    fun `does not call setXIncludeAware so Android Harmony XML parser never crashes`() {
        val androidCompatFactory = object : DocumentBuilderFactory() {
            private val delegate = DocumentBuilderFactory.newInstance()
            override fun setXIncludeAware(state: Boolean) {
                throw UnsupportedOperationException("This parser does not support specification \"Unknown\" version \"0.0\"")
            }
            override fun newDocumentBuilder(): DocumentBuilder {
                delegate.isNamespaceAware = isNamespaceAware
                delegate.isExpandEntityReferences = isExpandEntityReferences
                return delegate.newDocumentBuilder()
            }
            override fun setAttribute(name: String, value: Any?) = delegate.setAttribute(name, value)
            override fun getAttribute(name: String): Any? = delegate.getAttribute(name)
            override fun setFeature(name: String, value: Boolean) = delegate.setFeature(name, value)
            override fun getFeature(name: String): Boolean = delegate.getFeature(name)
        }
        val packet = xmp(camera = "g:MicroVideo=\"1\" g:MicroVideoOffset=\"${mp4.size}\"")
        val parsed = parseMotionPhotoXmp(packet, fileSize = 1024L, factoryProvider = { androidCompatFactory })
        assertEquals(MotionPhotoVideo(1024L - mp4.size, mp4.size.toLong()), parsed)
    }

    private fun photo(xml: String?, trailer: ByteArray = mp4): Pair<File, Long> {
        val buffer = ByteArrayOutputStream()
        DataOutputStream(buffer).use { jpeg ->
            jpeg.writeShort(0xFFD8)
            if (xml != null) {
                val exif = "Exif\u0000\u0000".encodeToByteArray()
                jpeg.writeShort(0xFFE1)
                jpeg.writeShort(exif.size + 2)
                jpeg.write(exif)
                val xmp = "http://ns.adobe.com/xap/1.0/\u0000$xml".encodeToByteArray()
                jpeg.writeShort(0xFFE1)
                jpeg.writeShort(xmp.size + 2)
                jpeg.write(xmp)
            }
            jpeg.writeShort(0xFFD9)
        }
        val cover = buffer.toByteArray()
        val file = dir.resolve("background.jpg").toFile().apply { writeBytes(cover + trailer) }
        return file to cover.size.toLong()
    }

    private fun xmp(camera: String = "g:MotionPhoto=\"1\"", directory: String = "") = """
        <x:xmpmeta xmlns:x="adobe:ns:meta/">
          <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
            <rdf:Description xmlns:g="http://ns.google.com/photos/1.0/camera/"
                             xmlns:op="http://ns.oplus.com/photos/1.0/camera/"
                             xmlns:c="http://ns.google.com/photos/1.0/container/"
                             xmlns:i="http://ns.google.com/photos/1.0/container/item/" $camera>
              $directory
            </rdf:Description>
          </rdf:RDF>
        </x:xmpmeta>
    """.trimIndent()

    private fun directory(vararg items: String) = """
        <c:Directory><rdf:Seq>
          ${item("Primary", "image/jpeg", 0)}
          ${items.joinToString("\n")}
        </rdf:Seq></c:Directory>
    """.trimIndent()

    private fun item(semantic: String, mime: String, length: Int) =
        """<rdf:li rdf:parseType="Resource"><c:Item i:Semantic="$semantic" i:Mime="$mime" i:Length="$length"/></rdf:li>"""
}
