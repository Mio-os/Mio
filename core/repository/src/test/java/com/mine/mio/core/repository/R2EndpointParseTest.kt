package com.mine.mio.core.repository

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class R2EndpointParseTest {
    private val host = "0123456789abcdef0123456789abcdef.r2.cloudflarestorage.com"

    @Test
    fun acceptsStandardBareTrailingSlashAndBucketPathEndpoints() {
        assertEquals(host, parseR2EndpointHost("https://$host", "my-bucket"))
        assertEquals(host, parseR2EndpointHost("https://$host/", "my-bucket"))
        assertEquals(host, parseR2EndpointHost("https://$host/my-bucket", "my-bucket"))
        assertEquals(host, parseR2EndpointHost("https://$host/my-bucket/", "my-bucket"))
        assertEquals(host, parseR2EndpointHost(host, "my-bucket"))
        assertEquals(host, parseR2EndpointHost("$host/my-bucket", "my-bucket"))
    }

    @Test
    fun rejectsHttpPortQueryAndMismatchedBucketPath() {
        assertThrows(IllegalArgumentException::class.java) { parseR2EndpointHost("http://$host", "my-bucket") }
        assertThrows(IllegalArgumentException::class.java) { parseR2EndpointHost("https://$host:8443", "my-bucket") }
        assertThrows(IllegalArgumentException::class.java) { parseR2EndpointHost("https://$host?foo=bar", "my-bucket") }
        assertThrows(IllegalArgumentException::class.java) { parseR2EndpointHost("https://$host/other-bucket", "my-bucket") }
        assertThrows(IllegalArgumentException::class.java) { parseR2EndpointHost("not a valid uri", "my-bucket") }
    }
}
