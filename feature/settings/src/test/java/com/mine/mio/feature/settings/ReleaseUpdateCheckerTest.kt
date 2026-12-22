package com.mine.mio.feature.settings

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ReleaseUpdateCheckerTest {

    private val sampleManifestJson = """
        {
          "schemaVersion": 1,
          "updatedAt": "2026-12-22T08:00:00Z",
          "channel": "beta",
          "highlights": ["全平台唯一 Rust 真核", "历史版本自动归档"],
          "artifacts": {
            "android": {
              "platform": "android",
              "label": "Android 客户端",
              "arch": "ARM64 (arm64-v8a)",
              "version": "0.0.2",
              "fileName": "Mio-0.0.2-arm64.apk",
              "objectKey": "android/0.0.2/aaaaaaaa/Mio-0.0.2-arm64.apk",
              "sizeBytes": 20971520,
              "sha256": "${"a".repeat(64)}",
              "publishedAt": "2026-12-22T08:00:00Z",
              "minSystem": "Android 8.0+",
              "downloadPath": "/download/files/android/0.0.2/aaaaaaaa/Mio-0.0.2-arm64.apk"
            }
          }
        }
    """.trimIndent()

    @Test
    fun `compareSemver handles prerelease tags and numeric segments`() {
        assertTrue(compareSemver("0.0.2", "0.0.1-beta.1") > 0)
        assertTrue(compareSemver("0.0.1", "0.0.1-beta.1") > 0)
        assertTrue(compareSemver("0.0.1-beta.10", "0.0.1-beta.2") > 0)
        assertTrue(compareSemver("0.0.1-rc.1", "0.0.1-beta.9") > 0)
        assertEquals(0, compareSemver("v0.0.2", "0.0.2"))
        assertTrue(compareSemver("0.1.0", "0.0.99") > 0)
    }

    @Test
    fun `parseReleaseCheckResponse detects available update and up-to-date states`() {
        val available = parseReleaseCheckResponse(sampleManifestJson, "0.0.1-beta.1", "android")
        val availableState = assertInstanceOf(ReleaseCheckOutcome.UpdateAvailable::class.java, available)
        assertEquals("0.0.2", availableState.info.latestVersion)
        assertEquals("2026-12-22", availableState.info.publishedDate)
        assertEquals("20.0 MB", formatReleaseSizeMb(availableState.info.sizeBytes))
        assertEquals("$MIO_WEBSITE_ORIGIN/download/latest/android", availableState.info.downloadUrl)

        val upToDate = parseReleaseCheckResponse(sampleManifestJson, "0.0.2", "android")
        assertInstanceOf(ReleaseCheckOutcome.UpToDate::class.java, upToDate)
    }

    @Test
    fun `parseReleaseCheckResponse rejects malformed JSON and missing platform`() {
        val badJson = parseReleaseCheckResponse("{not-json", "0.0.1", "android")
        assertInstanceOf(ReleaseCheckOutcome.Failed::class.java, badJson)

        val missingPlatform = parseReleaseCheckResponse(sampleManifestJson, "0.0.1", "windows")
        val failed = assertInstanceOf(ReleaseCheckOutcome.Failed::class.java, missingPlatform)
        assertTrue(failed.message.contains("windows"))
    }
}
