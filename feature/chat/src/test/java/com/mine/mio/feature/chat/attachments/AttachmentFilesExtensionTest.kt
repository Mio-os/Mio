package com.mine.mio.feature.chat.attachments

import org.junit.Assert.assertEquals
import org.junit.Test

class AttachmentFilesExtensionTest {

    @Test
    fun extensionFor_sanitizesTraversalAndSpecialChars() {
        assertEquals("png", extensionFor("image/png", "photo.PNG"))
        assertEquals("pdf", extensionFor("application/pdf", "report.pdf"))
        assertEquals("png", extensionFor("image/png", "evil./../a"))
        assertEquals("bin", extensionFor("application/octet-stream", "foo.a/b"))
        assertEquals("bin", extensionFor("application/octet-stream", "foo.a\\b"))
        assertEquals("bin", extensionFor("application/octet-stream", "foo.a:b"))
        assertEquals("bin", extensionFor("application/octet-stream", "foo.toolongext"))
    }
}
