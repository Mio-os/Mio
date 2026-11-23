package com.mine.mio.core.network.media

import java.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class R2SignerTest {
    private val host = "0123456789abcdef0123456789abcdef.r2.cloudflarestorage.com"
    private val signer = R2Signer(host, "media-test", "test-id", "test-secret")
    private val instant = Instant.parse("2026-11-15T04:05:06Z")

    // Signatures generated independently with botocore S3SigV4QueryAuth using dummy credentials.
    @Test
    fun matchesReferenceSignaturesForGetPutAndBucketList() {
        val prefix = "minechat-media/r2/original/" // golden vector input for botocore reference signatures below
        val get = signer.sign("GET", prefix + "abc +.png", 60, now = instant)
        assertEquals("https://$host/media-test/${prefix}abc%20%2B.png", get.substringBefore('?'))
        assertEquals("b1404edec6e22299bf246aeac0b9bd983206d06308f763747f176d05f6ae8a6d", get.substringAfterLast('='))
        val put = signer.sign("PUT", prefix + "abc.png", 60,
            mapOf("content-type" to "image/png", "if-none-match" to "*"), now = instant)
        assertEquals("a7c3c4cc866e004933fac3d06292bf406b475d514e5d6f02a33d2bf0deb7c9b5", put.substringAfterLast('='))
        val list = signer.sign("GET", "", 60, query = mapOf("list-type" to "2", "max-keys" to "1"), now = instant)
        assertEquals("fe369cd7c1acaf180e9c4832732545f0db33cfbc5249fe54d0b7faef5f823c4f", list.substringAfterLast('='))
    }

    @Test
    fun refusesPublicHostsAndAcceptsRegionalS3Endpoint() {
        assertThrows(IllegalArgumentException::class.java) {
            R2Signer("public-bucket.r2.dev", "media-test", "test-id", "test-secret")
        }
        val regional = host.replace(".r2.", ".eu.r2.")
        val signed = R2Signer(regional, "media-test", "test-id", "test-secret")
            .sign("HEAD", "image.png", 60, now = instant)
        assertEquals("https://$regional/media-test/image.png", signed.substringBefore('?'))
    }
}
