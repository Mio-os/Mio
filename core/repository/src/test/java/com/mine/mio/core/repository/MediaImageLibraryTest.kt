package com.mine.mio.core.repository

import com.mine.mio.core.database.dao.ImageReferenceRow
import com.mine.mio.core.database.dao.ImageSessionReferenceRow
import com.mine.mio.core.database.dao.MessagePartDao
import com.mine.mio.core.domain.attachment.ImageBytes
import com.mine.mio.core.domain.repository.AttachmentRepository
import com.mine.mio.core.domain.repository.LibraryImageReferencePrefix
import com.mine.mio.core.domain.repository.MediaImageDeleted
import com.mine.mio.core.domain.repository.MediaImageSize
import com.mine.mio.core.domain.repository.MediaRelayNotConfigured
import com.mine.mio.core.network.media.MediaGatewayClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.Base64

class MediaImageLibraryTest {
    @TempDir lateinit var folder: File
    private var seq = 0

    @Test fun rotatedOriginalDimensionsSurviveReloadAndAgreeWithImageDetails() = runBlocking {
        val test = fixture()
        val source = File(folder, "landscape-stored.jpg")
        writeJpegWithExif(source, 160, 90, ORIENTATION_ROTATE_90)
        val reference = test.library().importImage(bytes(source.readBytes()), "portrait.jpg")
        val reopened = test.library()

        assertEquals(mapOf(reference to MediaImageSize(90, 160)), reopened.savedImageSizes(setOf(reference)))
        assertEquals(MediaImageSize(90, 160), reopened.images().first().single().size)
        assertEquals(MediaImageSize(90, 160), reopened.imageInfo(reference).size)
    }

    @Test fun olderCatalogBackfillsOnlyMissingDimensionsWithoutChangingTheReference() = runBlocking {
        val test = fixture()
        val file = test.upload.resolve("legacy.jpg")
        writeJpegWithExif(file, 160, 90, ORIENTATION_TRANSVERSE)
        val old = MediaImageCatalog(test.upload).put(CatalogImage(path = file.name, name = "legacy.jpg"))
        val library = test.library()
        val entry = library.images().first().single()
        assertEquals(old.reference, entry.reference)
        assertEquals(MediaImageSize(90, 160), entry.size)
        val info = library.imageInfo(uri(file))
        assertEquals(entry.size to "legacy.jpg", info.size to info.title)
        assertTrue(file.delete())
        val reopened = test.library()
        assertEquals(mapOf(old.reference to entry.size, uri(file) to entry.size),
            reopened.savedImageSizes(setOf(old.reference, uri(file))))
        assertEquals(entry.size, reopened.images().first().single().size)
    }

    @Test fun cloudOnlyDimensionsRemainUnknownUntilTheOriginalIsRecovered() = runBlocking {
        val test = fixture()
        val jpg = File(folder, "cloud-origin.jpg")
        writeJpegWithExif(jpg, 120, 200, ORIENTATION_NORMAL)
        val original = jpg.readBytes()
        val hash = mediaHex(java.security.MessageDigest.getInstance("SHA-256").digest(original))
        val cloudRef = "mio-media://v1/r2-${"a".repeat(64)}/$hash"
        test.refs.value = listOf(ImageReferenceRow(cloudRef, 123))
        val library = test.library()
        val entry = library.images().first().single()
        assertNull(entry.size)
        assertTrue(library.savedImageSizes(setOf(entry.reference, cloudRef)).isEmpty())

        library.restoreOriginal(entry.reference, bytes(original))

        val restored = test.library()
        assertEquals(entry.reference, restored.images().first().single().reference)
        assertEquals(MediaImageSize(120, 200), restored.images().first().single().size)
        assertEquals(MediaImageSize(120, 200), restored.imageInfo(cloudRef).size)
    }

    @Test fun duplicateImportsKeepOneOriginalAndTheFirstName() = runBlocking {
        val library = fixture().library()
        val one = library.importImage(bytes(), "原图.jpg")
        val two = library.importImage(bytes(), "另一个名字.gif")
        assertTrue(one.startsWith(LibraryImageReferencePrefix))
        assertEquals(one, two)
        assertEquals(listOf(one), library.images().first().map { it.reference })
        assertEquals("原图.jpg" to "${expectedStem(one)}.gif", library.imageInfo(one).let { it.originalFileName to it.title })
        assertArrayEquals(Gif, library.saveLocal(one).readBytes())
    }

    @Test fun concurrentImportsAndAnotherImageProduceOneEntryPerContent() = runBlocking {
        val library = fixture().library()
        val duplicates = (1..12).map {
            async(Dispatchers.IO) { library.importImage(bytes(), "$it.gif") }
        }.awaitAll()
        val different = library.importImage(bytes(Gif + byteArrayOf(1)), "diff.gif")
        assertEquals(1, duplicates.toSet().size)
        assertNotEquals(duplicates.first(), different)
        assertEquals(2, library.images().first().size)
    }

    @Test fun picturePersistsAcrossProcessAndAfterFinalSessionIsRemoved() = runBlocking {
        val test = fixture()
        val source = test.upload.resolve("old camera.gif").apply { writeBytes(Gif) }
        val url = uri(source)
        test.refs.value = listOf(ImageReferenceRow(url, 123), ImageReferenceRow(Cloud, 234))
        val before = test.library()
        before.retainExisting()
        val entries = before.images().first()
        test.refs.value = emptyList()
        val reopened = test.library()
        assertEquals(entries, reopened.images().first())
        assertEquals(source.canonicalFile, reopened.localCopy(url)?.canonicalFile)
        assertTrue(reopened.images().first().any { reopened.imageInfo(it.reference).hasCloudObject })
        assertTrue(reopened.ownsLocalImage(source))
    }

    @Test fun legacyInlineImagePreservesBytesAndKeepsBase64OutOfTheCatalog() = runBlocking {
        val test = fixture()
        val encoded = Base64.getEncoder().encodeToString(Gif)
        val old = "data:image/gif;base64,$encoded"
        test.refs.value = listOf(ImageReferenceRow(old, 123))
        val reference = test.library().images().first().single().reference
        test.refs.value = emptyList()
        val reopened = test.library()
        assertArrayEquals(Gif, reopened.saveLocal(reference).readBytes())
        assertEquals(reference, reopened.register(old))
        val catalogRecord = test.upload.resolve("media/.catalog").listFiles().orEmpty().single()
        assertFalse(catalogRecord.readText().contains(encoded))
    }

    @Test fun cloudOnlyDeletionKeepsPlaceholderWithoutFetchingTheRemote() = runBlocking {
        val test = fixture()
        test.refs.value = listOf(ImageReferenceRow(Cloud, 123))
        val library = test.library()
        val reference = library.images().first().single().reference
        assertEquals(1, library.deleteImages(setOf(reference)))
        val reopened = test.library()
        assertTrue(reopened.imageInfo(Cloud).deleted)
        assertFalse(reopened.imageInfo(reference).hasCloudObject)
        assertThrows(MediaImageDeleted::class.java) { runBlocking { reopened.refreshImageLink(reference) } }
        assertTrue(reopened.images().first().isEmpty())
    }

    @Test fun stagedCameraIsPublishedWhenReferencedAndAliasResolvesAfterSending() = runBlocking {
        val test = fixture()
        val draft = test.upload.resolve(AttachmentRepository.ImageDraftDirName).apply { mkdirs() }
            .resolve("camera_120.gif").apply { writeBytes(Gif) }
        val url = uri(draft)
        assertTrue(test.library().images().first().isEmpty())
        val library = test.library()
        val reference = library.register(url)
        assertEquals("${expectedStem(reference)}.gif", library.imageInfo(url).title)
        assertFalse(draft.exists())
        assertEquals(reference, library.register(url))
        assertArrayEquals(Gif, library.saveLocal(url).readBytes())
        assertEquals(listOf(reference), library.images().first().map { it.reference })
    }

    @Test fun generatedPictureAndImportReuseTheSameAssetAndOriginal() = runBlocking {
        val library = fixture().library()
        val generated = library.storeGeneratedImage(bytes(), "绘画说明", storeCloud = false)
        assertEquals(generated.reference, library.importImage(bytes(), ""))
        assertNull(library.imageInfo(generated.reference).originalFileName)
        assertEquals(generated.reference, library.importImage(bytes(), "from picker.gif"))
        assertEquals(generated.file, library.saveLocal(generated.reference))
        assertEquals("绘画说明", library.imageInfo(generated.reference).description)
    }

    @Test fun deletingReferencedLegacyPhotoRemovesBytesAndKeepsAliasDeletedAcrossRestart() = runBlocking {
        val test = fixture()
        val old = test.upload.resolve("old.gif").apply { writeBytes(Gif) }
        val url = uri(old)
        test.refs.value = listOf(ImageReferenceRow(url, 123))
        val library = test.library()
        val picture = library.images().first().single()
        test.sessions = listOf(
            ImageSessionReferenceRow(url, "session-1"),
            ImageSessionReferenceRow(picture.reference, "session-1"),
            ImageSessionReferenceRow(picture.reference, "session-2"),
        )
        assertEquals(2, library.countSessions(setOf(picture.reference)))
        assertEquals(1, library.deleteImages(setOf(picture.reference, url)))
        assertFalse(old.exists())
        val reopened = test.library()
        assertTrue(reopened.images().first().isEmpty())
        assertTrue(reopened.savedImageSizes(setOf(url, picture.reference)).isEmpty())
        assertTrue(reopened.imageInfo(url).deleted)
        assertTrue(reopened.imageInfo(picture.reference).deleted)
        assertThrows(MediaImageDeleted::class.java) { runBlocking { reopened.saveLocal(url) } }
        assertThrows(MediaImageDeleted::class.java) { runBlocking { reopened.previewUrl(picture.reference) } }
        assertThrows(MediaImageDeleted::class.java) { runBlocking { reopened.outboundImageUrl(url) } }
        assertEquals(0, reopened.deleteImages(setOf(picture.reference)))
    }

    @Test fun reimportNeverChangesDeletedStableReference() = runBlocking {
        val library = fixture().library()
        val removed = library.importImage(bytes(), "old.gif")
        library.deleteImages(setOf(removed))
        val imported = library.importImage(bytes(), "new.gif")
        assertNotEquals(removed, imported)
        assertTrue(library.imageInfo(removed).deleted)
        assertArrayEquals(Gif, library.saveLocal(imported).readBytes())
        assertEquals(0, library.deleteImages(setOf(removed)))
        assertTrue(library.saveLocal(imported).exists())
    }

    @Test fun signedSourceCanUseExistingPublicUrlAndLocalImageKeepsBase64WhenRelayMissing() = runBlocking {
        val library = fixture().library()
        val reference = library.importImage(bytes(), "from files.gif")
        assertThrows(MediaRelayNotConfigured::class.java) { runBlocking { library.outboundImageUrl(reference) } }
        val external = "https://images.example/photo.gif"
        val registered = library.register(external)
        assertEquals(external, library.outboundImageUrl(registered))
        val encoded = ByteArrayOutputStream()
        library.exportBase64(reference, encoded)
        assertArrayEquals(Gif, Base64.getDecoder().decode(encoded.toByteArray()))
    }

    @Test fun restoredStoragePreferenceWithoutCredentialsCountsAsUnconfigured() = runBlocking {
        val library = fixture().library(storage = "old-storage", credentials = { false })
        val reference = library.importImage(bytes(), "local.gif")
        assertThrows(MediaRelayNotConfigured::class.java) { runBlocking { library.outboundImageUrl(reference) } }
        assertArrayEquals(Gif, library.saveLocal(reference).readBytes())
    }

    @Test fun renamedInstallRestoresCanonicalReferenceFromBackedUpMediaTree() = runBlocking {
        val test = fixture()
        val reference = test.library().importImage(bytes(), "依旧可读.gif")
        val restored = fixture()
        test.upload.copyRecursively(restored.upload, overwrite = true)
        assertArrayEquals(Gif, restored.library().saveLocal(reference).readBytes())
        val info = restored.library().imageInfo(reference)
        assertEquals("依旧可读.gif" to "${expectedStem(reference)}.gif", info.originalFileName to info.title)
    }

    @Test fun failedImportNeverPublishesAndBatchDeleteChangesOnlySelectedEntries() = runBlocking {
        val library = fixture().library()
        assertThrows(IllegalStateException::class.java) {
            runBlocking { library.importImage(bytes(byteArrayOf(1, 2, 3)), "bad.png") }
        }
        val one = library.importImage(bytes(), "one.gif")
        val two = library.importImage(bytes(Gif + byteArrayOf(42)), "two.gif")
        val three = library.importImage(bytes(Gif + byteArrayOf(43)), "three.gif")
        assertEquals(2, library.deleteImages(setOf(one, two)))
        assertEquals(listOf(three), library.images().first().map { it.reference })
        assertTrue(library.saveLocal(three).exists())
    }

    @Test fun localResolutionEnforcesUploadContainmentDenylistJunctionsAndRejectsUncAds() = runBlocking {
        val test = fixture()
        val originals = MediaOriginalFiles(test.upload)
        val valid = test.upload.resolve("valid.gif").apply { writeBytes(Gif) }
        val mediaDir = test.upload.resolve("media").apply { mkdirs() }
        val r2Settings = mediaDir.resolve("r2_settings.json").apply { writeText("""{"secret":"R2"}""") }
        val indexJson = mediaDir.resolve("index.json").apply { writeText("""{}""") }
        val strayKey = mediaDir.resolve("priv.key").apply { writeText("KEY") }
        val envFile = mediaDir.resolve(".env").apply { writeText("SECRET=1") }
        val outsideDir = File(folder, "outside-media-sec").apply { mkdirs() }
        val outsideDb = File(outsideDir, "mio.db").apply { writeText("SQLITE_SECRET") }
        val outsideGif = File(outsideDir, "outside.gif").apply { writeBytes(Gif) }

        // Positive: valid file inside upload/ resolves cleanly
        assertEquals(valid.toPath().toRealPath(), originals.local(uri(valid))?.toPath()?.toRealPath())

        // Negative: outside files, internal sensitive files, UNC/mixed-slash/authority, and NTFS ADS are all rejected
        for (badRef in listOf(
            uri(outsideDb),
            uri(outsideGif),
            uri(r2Settings),
            uri(indexJson),
            uri(strayKey),
            uri(envFile),
            "media/r2_settings.json",
            """\\attacker\share\a.png""",
            "//attacker/share/a.png",
            """\/attacker\share\a.png""",
            """/\attacker\share\a.png""",
            "file://attacker/share/a.png",
            "file:////attacker/share/a.png",
            "${uri(valid)}:Zone.Identifier",
        )) {
            assertNull(originals.local(badRef), "MediaOriginalFiles.local must reject $badRef")
        }

        // Negative: symlink / Windows NTFS directory junction escaping upload/ must be rejected via toRealPath()
        val escapeLink = File(test.upload, "escape_dir")
        val linked = try {
            if (System.getProperty("os.name").orEmpty().lowercase().contains("win")) {
                ProcessBuilder("cmd", "/c", "mklink", "/J", escapeLink.absolutePath, outsideDir.absolutePath)
                    .redirectErrorStream(true).start().waitFor() == 0
            } else {
                java.nio.file.Files.createSymbolicLink(escapeLink.toPath(), outsideDir.toPath())
                true
            }
        } catch (_: Exception) {
            false
        }
        assertTrue(linked, "Expected symlink or NTFS junction creation to succeed")
        try {
            assertNull(originals.local(uri(File(escapeLink, "outside.gif"))), "Junction escape must be rejected")
        } finally {
            escapeLink.delete()
        }
    }

    // 构造最小合法 JPEG（SOI + APP1 Exif IFD0 Orientation + SOF0 宽高 + EOI），纯 JVM 零平台依赖。
    private fun writeJpegWithExif(file: File, width: Int, height: Int, orientation: Int) {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { d ->
            d.writeShort(0xFFD8) // SOI
            // APP1 Exif (big-endian MM TIFF header + 1 IFD0 entry for tag 0x0112 Orientation)
            val exif = ByteArrayOutputStream()
            DataOutputStream(exif).use { e ->
                e.writeBytes("Exif\u0000\u0000")
                e.writeBytes("MM")
                e.writeShort(42)
                e.writeInt(8) // IFD0 offset
                e.writeShort(1) // 1 entry
                e.writeShort(0x0112) // Orientation tag
                e.writeShort(3) // SHORT
                e.writeInt(1) // count
                e.writeShort(orientation)
                e.writeShort(0) // padding
                e.writeInt(0) // next IFD
            }
            val exifBytes = exif.toByteArray()
            d.writeShort(0xFFE1)
            d.writeShort(exifBytes.size + 2)
            d.write(exifBytes)
            // SOF0
            d.writeShort(0xFFC0)
            d.writeShort(11) // length = 2 + 1 + 2 + 2 + 1 + 3
            d.writeByte(8) // precision
            d.writeShort(height)
            d.writeShort(width)
            d.writeByte(1) // 1 component
            d.writeByte(1); d.writeByte(0x11); d.writeByte(0)
            d.writeShort(0xFFD9) // EOI
        }
        file.parentFile?.mkdirs()
        file.writeBytes(out.toByteArray())
    }

    private fun fixture() = Fixture(File(folder, "fix-${++seq}").apply { mkdirs() })

    internal class Fixture(root: File) {
        val refs = MutableStateFlow(emptyList<ImageReferenceRow>())
        var sessions = emptyList<ImageSessionReferenceRow>()
        val filesDir = root.resolve("files").apply { mkdirs() }
        val noBackupDir = root.resolve("no-backup").apply { mkdirs() }
        val upload = filesDir.resolve(AttachmentRepository.UploadDirName).apply { mkdirs() }
        private val parts = object : MessagePartDao by FakeMessagePartDao(FakeMessageDao()) {
            override fun observeImageReferences() = refs
            override suspend fun firstImageMessageTime(reference: String) = refs.value.find { it.reference == reference }?.firstSeen
            override suspend fun loadImageSessionReferences() = sessions
        }
        fun library(storage: String = "", credentials: (String) -> Boolean = { true }): MediaImageLibrary {
            val client = MediaGatewayClient()
            val cloud = MediaCloudObjects(R2MediaStore()) { error("unexpected R2") }
            return MediaImageLibrary(filesDir, noBackupDir, parts, client, cloud, credentials) { storage }
        }
    }

    private companion object {
        const val ORIENTATION_NORMAL = 1
        const val ORIENTATION_ROTATE_90 = 6
        const val ORIENTATION_TRANSVERSE = 7
        fun expectedStem(reference: String) = "image_${reference.substringAfterLast('/').replace("-", "").take(12)}"
        val Gif: ByteArray = Base64.getDecoder().decode("R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7")
        const val Cloud = "mio-media://v1/old-storage/old-asset"
        fun bytes(data: ByteArray = Gif) = ImageBytes { it.write(data) }
    }
}
