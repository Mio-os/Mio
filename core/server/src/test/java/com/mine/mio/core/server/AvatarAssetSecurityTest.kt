package com.mine.mio.core.server

import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.ConfigRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.domain.repository.SelectionStore
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.UserProfileRepository
import com.mine.mio.core.domain.session.NewChat
import com.mine.mio.core.domain.session.SendChat
import com.mine.mio.core.domain.session.SendChatResult
import com.mine.mio.core.domain.session.SessionSendCommands
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ReceiptPlacement
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.SessionTimeline
import com.mine.mio.core.model.StartupSnapshot
import com.mine.mio.core.model.TimelineWindow
import com.mine.mio.core.model.TimelineWindowRequest
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.model.UserProfile
import com.mine.mio.core.server.api.NameDto
import com.mine.mio.core.server.api.ServerProtocol
import com.mine.mio.core.server.api.UserProfileDto
import com.mine.mio.core.server.routes.MAX_AVATAR_UPLOAD_BYTES
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.junit.jupiter.api.io.TempDir

class AvatarAssetSecurityTest {

    @TempDir
    lateinit var tempDir: File

    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    private val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3, 4)
    private val jpegBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0, 16, 0x4A, 0x46)
    private val gifBytes = "GIF89a\u0001\u0000\u0001\u0000".toByteArray(Charsets.ISO_8859_1)
    private val webpBytes = "RIFF\u0010\u0000\u0000\u0000WEBPVP8 ".toByteArray(Charsets.ISO_8859_1)

    @Test
    fun `valid image avatar uploads return matching magic MIME with nosniff and sandbox CSP on user-profile and assistant routes`() = runBlocking {
        val dataDir = File(tempDir, "node-data").apply { mkdirs() }
        val avatarDir = File(dataDir, "avatars").apply { mkdirs() }
        val userRepo = FakeUserProfileRepository()
        val assistants = linkedMapOf("a1" to Assistant(id = "a1", name = "Mio"))

        val server = startServer(
            assistantsById = assistants,
            userProfile = userRepo,
            userProfileAvatarDir = avatarDir,
        )
        try {
            val base = "http://127.0.0.1:${server.actualPort()}/api/v1"

            // User profile avatar: PNG, JPEG, GIF, WEBP detected strictly by magic bytes (despite .jpg file extension on disk)
            for ((payload, expectedMime) in listOf(
                pngBytes to "image/png",
                jpegBytes to "image/jpeg",
                gifBytes to "image/gif",
                webpBytes to "image/webp",
            )) {
                http.newCall(authPostBytes("$base/user-profile/avatar", payload)).execute().use { resp ->
                    assertEquals(200, resp.code, "upload expectedMime=$expectedMime")
                    val dto = ServerProtocol.json.decodeFromString<UserProfileDto>(resp.body.string())
                    assertTrue(dto.hasAvatar)
                    assertTrue(dto.avatarVersion.isNotBlank())
                }
                http.newCall(authGet("$base/user-profile/avatar")).execute().use { resp ->
                    assertEquals(200, resp.code, "get expectedMime=$expectedMime")
                    assertEquals(expectedMime, resp.header("Content-Type")?.substringBefore(';')?.trim())
                    assertNull(resp.header("Content-Disposition"))
                    assertEquals("nosniff", resp.header("X-Content-Type-Options"))
                    assertEquals("default-src 'none'; sandbox", resp.header("Content-Security-Policy"))
                    assertContentEquals(payload, resp.body.bytes())
                }
            }

            // Assistant avatar: PNG & JPEG upload + bind + GET
            for ((ext, payload, expectedMime) in listOf(
                Triple("png", pngBytes, "image/png"),
                Triple("jpg", jpegBytes, "image/jpeg"),
            )) {
                val savedPath = http.newCall(authPostBytes("$base/assistants/a1/asset/avatar?ext=$ext", payload)).execute().use { resp ->
                    assertEquals(200, resp.code)
                    ServerProtocol.json.decodeFromString<NameDto>(resp.body.string()).name
                }
                assistants["a1"] = assistants.getValue("a1").copy(avatar = savedPath)
                http.newCall(authGet("$base/assistants/a1/asset/avatar")).execute().use { resp ->
                    assertEquals(200, resp.code)
                    assertEquals(expectedMime, resp.header("Content-Type")?.substringBefore(';')?.trim())
                    assertNull(resp.header("Content-Disposition"))
                    assertEquals("nosniff", resp.header("X-Content-Type-Options"))
                    assertEquals("default-src 'none'; sandbox", resp.header("Content-Security-Policy"))
                    assertContentEquals(payload, resp.body.bytes())
                }
            }

            // Missing file inside allowed root still returns 404 (not 403)
            val missingInside = File(avatarDir, "does-not-exist.png").absolutePath
            userRepo.setProfileAvatar(missingInside)
            http.newCall(authGet("$base/user-profile/avatar")).execute().use { resp ->
                assertEquals(404, resp.code)
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun `tampered assistant and user-profile avatar paths outside allowed roots or escaping via junction return 403 FORBIDDEN`() = runBlocking {
        val dataDir = File(tempDir, "node-data").apply { mkdirs() }
        val avatarDir = File(dataDir, "avatars").apply { mkdirs() }
        val assistantAssetsDir = File(dataDir, "assistant_assets").apply { mkdirs() }
        val outsideDir = File(tempDir, "outside-secrets").apply { mkdirs() }
        val prefixEvilDir = File(dataDir, "avatars_evil").apply { mkdirs() }
        val secretText = "TOP_SECRET_API_KEY_999"
        val secretFile = File(outsideDir, "secret.txt").apply { writeText(secretText) }
        val dataRootSecret = File(dataDir, "server.json").apply { writeText("""{"token":"$secretText"}""") }
        val prefixCollisionFile = File(prefixEvilDir, "stolen.png").apply { writeBytes(pngBytes) }

        val assistantLink = File(assistantAssetsDir, "escape_dir")
        val userLink = File(avatarDir, "escape_dir")
        assertTrue(createDirLink(assistantLink, outsideDir), "Expected symlink or NTFS junction creation to succeed")
        assertTrue(createDirLink(userLink, outsideDir), "Expected symlink or NTFS junction creation to succeed")

        val assistants = linkedMapOf(
            "a-direct" to Assistant(id = "a-direct", name = "Direct", avatar = secretFile.absolutePath),
            "a-root" to Assistant(id = "a-root", name = "DataRoot", avatar = dataRootSecret.absolutePath),
            "a-uri" to Assistant(id = "a-uri", name = "Uri", avatar = secretFile.toURI().toString()),
            "a-traversal" to Assistant(id = "a-traversal", name = "Traversal", avatar = File(assistantAssetsDir, "../../outside-secrets/secret.txt").path),
            "a-junction" to Assistant(id = "a-junction", name = "Junction", avatar = File(assistantLink, "secret.txt").absolutePath),
            "a-prefix" to Assistant(id = "a-prefix", name = "Prefix", avatar = prefixCollisionFile.absolutePath),
        )
        val userRepo = FakeUserProfileRepository()
        val server = startServer(
            assistantsById = assistants,
            userProfile = userRepo,
            userProfileAvatarDir = avatarDir,
        )
        try {
            val base = "http://127.0.0.1:${server.actualPort()}/api/v1"

            // Assistant avatar escape attempts -> 403 FORBIDDEN
            for (aid in assistants.keys) {
                http.newCall(authGet("$base/assistants/$aid/asset/avatar")).execute().use { resp ->
                    val body = resp.body.string()
                    assertEquals(403, resp.code, "assistant=$aid body=$body")
                    assertTrue(body.contains("FORBIDDEN"), "assistant=$aid body=$body")
                    assertTrue(body.contains("Avatar path outside allowed asset directories"), "assistant=$aid body=$body")
                    assertFalse(body.contains(secretText), "Secret bytes must never leak for assistant=$aid")
                }
            }

            // User profile avatar escape attempts -> 403 FORBIDDEN + no metadata oracle on GET /user-profile
            for (badPath in listOf(
                secretFile.absolutePath,
                dataRootSecret.absolutePath,
                secretFile.toURI().toString(),
                File(avatarDir, "../../outside-secrets/secret.txt").path,
                File(userLink, "secret.txt").absolutePath,
                prefixCollisionFile.absolutePath,
            )) {
                userRepo.setProfileAvatar(badPath)
                http.newCall(authGet("$base/user-profile/avatar")).execute().use { resp ->
                    val body = resp.body.string()
                    assertEquals(403, resp.code, "user badPath=$badPath body=$body")
                    assertTrue(body.contains("FORBIDDEN"), "user badPath=$badPath body=$body")
                    assertTrue(body.contains("Avatar path outside allowed asset directories"), "user badPath=$badPath body=$body")
                    assertFalse(body.contains(secretText), "Secret bytes must never leak for user badPath=$badPath")
                }
                http.newCall(authGet("$base/user-profile")).execute().use { resp ->
                    assertEquals(200, resp.code)
                    val dto = ServerProtocol.json.decodeFromString<UserProfileDto>(resp.body.string())
                    assertFalse(dto.hasAvatar, "Tampered outside path must not report hasAvatar=true: $badPath")
                    assertEquals("", dto.avatarVersion)
                }
            }
        } finally {
            server.close()
            assistantLink.delete()
            userLink.delete()
        }
    }

    @Test
    fun `html and svg payloads uploaded as avatar are downgraded to application octet-stream attachment with nosniff and sandbox CSP`() = runBlocking {
        val dataDir = File(tempDir, "node-data").apply { mkdirs() }
        val avatarDir = File(dataDir, "avatars").apply { mkdirs() }
        val userRepo = FakeUserProfileRepository()
        val assistants = linkedMapOf("a1" to Assistant(id = "a1", name = "Mio"))

        val server = startServer(
            assistantsById = assistants,
            userProfile = userRepo,
            userProfileAvatarDir = avatarDir,
        )
        try {
            val base = "http://127.0.0.1:${server.actualPort()}/api/v1"
            val dangerousPayloads = listOf(
                "<html><body><script>alert(document.cookie)</script></body></html>".toByteArray(),
                "<svg xmlns='http://www.w3.org/2000/svg' onload='alert(1)'/>".toByteArray(),
                "plain text pretending to be jpeg".toByteArray(),
            )
            for (payload in dangerousPayloads) {
                http.newCall(authPostBytes("$base/user-profile/avatar", payload)).execute().use { resp ->
                    assertEquals(200, resp.code)
                }
                http.newCall(authGet("$base/user-profile/avatar")).execute().use { resp ->
                    assertEquals(200, resp.code)
                    assertEquals("application/octet-stream", resp.header("Content-Type")?.substringBefore(';')?.trim())
                    assertEquals("attachment", resp.header("Content-Disposition"))
                    assertEquals("nosniff", resp.header("X-Content-Type-Options"))
                    assertEquals("default-src 'none'; sandbox", resp.header("Content-Security-Policy"))
                    assertContentEquals(payload, resp.body.bytes())
                }

                // Assistant avatar with spoofed ?ext=jpg containing HTML/SVG/text is also downgraded by magic-byte check
                val savedPath = http.newCall(authPostBytes("$base/assistants/a1/asset/avatar?ext=jpg", payload)).execute().use { resp ->
                    assertEquals(200, resp.code)
                    ServerProtocol.json.decodeFromString<NameDto>(resp.body.string()).name
                }
                assistants["a1"] = assistants.getValue("a1").copy(avatar = savedPath)
                http.newCall(authGet("$base/assistants/a1/asset/avatar")).execute().use { resp ->
                    assertEquals(200, resp.code)
                    assertEquals("application/octet-stream", resp.header("Content-Type")?.substringBefore(';')?.trim())
                    assertEquals("attachment", resp.header("Content-Disposition"))
                    assertEquals("nosniff", resp.header("X-Content-Type-Options"))
                    assertEquals("default-src 'none'; sandbox", resp.header("Content-Security-Policy"))
                }
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun `avatar uploads above 10 MiB are rejected with 413 Payload Too Large for both declared and chunked streams`() = runBlocking {
        assertEquals(10 * 1024 * 1024, MAX_AVATAR_UPLOAD_BYTES)
        val dataDir = File(tempDir, "node-data").apply { mkdirs() }
        val avatarDir = File(dataDir, "avatars").apply { mkdirs() }
        val userRepo = FakeUserProfileRepository()
        val assistants = linkedMapOf("a1" to Assistant(id = "a1", name = "Mio"))

        val server = startServer(
            assistantsById = assistants,
            userProfile = userRepo,
            userProfileAvatarDir = avatarDir,
        )
        try {
            val base = "http://127.0.0.1:${server.actualPort()}/api/v1"
            val oversizedTotal = MAX_AVATAR_UPLOAD_BYTES + 1L

            // 1. Chunked stream (unknown Content-Length) exceeding 10 MiB on both routes -> 413 without OOM
            for (url in listOf("$base/user-profile/avatar", "$base/assistants/a1/asset/avatar?ext=png")) {
                val chunkedReq = Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer tok-avatar-sec")
                    .post(streamingBody(totalBytes = MAX_AVATAR_UPLOAD_BYTES + 65_536L, declaredLength = -1L))
                    .build()
                http.newCall(chunkedReq).execute().use { resp ->
                    val body = resp.body.string()
                    assertEquals(413, resp.code, "chunked url=$url body=$body")
                    assertTrue(body.contains("PAYLOAD_TOO_LARGE"), "chunked url=$url body=$body")
                }
            }

            // 2. Fixed Content-Length (10 MiB + 1 byte) on both routes -> 413 without overwriting state
            for (url in listOf("$base/user-profile/avatar", "$base/assistants/a1/asset/avatar?ext=png")) {
                val declaredReq = Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer tok-avatar-sec")
                    .post(streamingBody(totalBytes = oversizedTotal, declaredLength = oversizedTotal))
                    .build()
                http.newCall(declaredReq).execute().use { resp ->
                    val body = resp.body.string()
                    assertEquals(413, resp.code, "declared url=$url body=$body")
                    assertTrue(body.contains("PAYLOAD_TOO_LARGE"), "declared url=$url body=$body")
                }
            }

            assertEquals("", userRepo.userProfileSnapshot().avatar, "Rejected upload must not update user profile avatar")
            assertTrue(avatarDir.listFiles().orEmpty().isEmpty(), "Rejected upload must not leave files in avatars dir")
            assertTrue(File(dataDir, "assistant_assets").listFiles().orEmpty().isEmpty(), "Rejected upload must not leave files in assistant_assets")
        } finally {
            server.close()
        }
    }

    @Test
    fun `null userProfileAvatarDir uses tmpdir fallbacks for valid avatars while still rejecting external files with 403`() = runBlocking {
        val outsideSecret = File(tempDir, "outside-secret-null-dir.txt").apply { writeText("SECRET_NULL_DIR") }
        val userRepo = FakeUserProfileRepository()
        val assistants = linkedMapOf(
            "a-ok" to Assistant(id = "a-ok", name = "Ok"),
            "a-bad" to Assistant(id = "a-bad", name = "Bad", avatar = outsideSecret.absolutePath),
        )
        val server = startServer(
            assistantsById = assistants,
            userProfile = userRepo,
            userProfileAvatarDir = null,
        )
        val createdFiles = mutableListOf<File>()
        try {
            val base = "http://127.0.0.1:${server.actualPort()}/api/v1"

            // Valid upload + read on /user-profile/avatar with tmpdir fallback
            http.newCall(authPostBytes("$base/user-profile/avatar", pngBytes)).execute().use { resp ->
                assertEquals(200, resp.code)
            }
            createdFiles += File(userRepo.userProfileSnapshot().avatar)
            http.newCall(authGet("$base/user-profile/avatar")).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals("image/png", resp.header("Content-Type")?.substringBefore(';')?.trim())
                assertNull(resp.header("Content-Disposition"))
            }

            // Valid upload + read on /assistants/a-ok/asset/avatar with tmpdir fallback
            val savedAssistantAvatar = http.newCall(authPostBytes("$base/assistants/a-ok/asset/avatar?ext=jpg", jpegBytes)).execute().use { resp ->
                assertEquals(200, resp.code)
                ServerProtocol.json.decodeFromString<NameDto>(resp.body.string()).name
            }
            createdFiles += File(savedAssistantAvatar)
            assistants["a-ok"] = assistants.getValue("a-ok").copy(avatar = savedAssistantAvatar)
            http.newCall(authGet("$base/assistants/a-ok/asset/avatar")).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals("image/jpeg", resp.header("Content-Type")?.substringBefore(';')?.trim())
                assertNull(resp.header("Content-Disposition"))
            }

            // External file still returns 403 FORBIDDEN on both routes
            http.newCall(authGet("$base/assistants/a-bad/asset/avatar")).execute().use { resp ->
                assertEquals(403, resp.code)
                assertTrue(resp.body.string().contains("FORBIDDEN"))
            }
            userRepo.setProfileAvatar(outsideSecret.absolutePath)
            http.newCall(authGet("$base/user-profile/avatar")).execute().use { resp ->
                assertEquals(403, resp.code)
                assertTrue(resp.body.string().contains("FORBIDDEN"))
            }
        } finally {
            server.close()
            createdFiles.forEach { it.delete() }
        }
    }

    @Test
    fun `denies internal secrets in media, blocks UNC network paths, rejects 4-byte PNG prefix, caps disk reads, and allows single-slash file URI and exact 10 MiB`() = runBlocking {
        val dataDir = File(tempDir, "node-data").apply { mkdirs() }
        val avatarDir = File(dataDir, "avatars").apply { mkdirs() }
        val mediaDir = File(dataDir, "media").apply { mkdirs() }
        val r2Creds = File(mediaDir, "r2_settings.json").apply { writeText("""{"secretAccessKey":"R2_SUPER_SECRET"}""") }
        val mediaIndex = File(mediaDir, "index.json").apply { writeText("""{"items":[]}""") }
        val strayKey = File(mediaDir, "private.key").apply { writeText("PRIVATE_KEY_MATERIAL") }
        val validUriPng = File(avatarDir, "uri-ok.png").apply { writeBytes(pngBytes) }
        val singleSlashUri = validUriPng.toURI().toString()
        assertTrue(singleSlashUri.startsWith("file:/"), "Expected Java File.toURI() single-slash URI: $singleSlashUri")

        val hugeDiskFile = File(mediaDir, "huge-existing.png").apply {
            outputStream().use { out ->
                out.write(pngBytes)
                val chunk = ByteArray(64 * 1024)
                var rem = (MAX_AVATAR_UPLOAD_BYTES + 1) - pngBytes.size
                while (rem > 0) {
                    val n = minOf(chunk.size, rem)
                    out.write(chunk, 0, n)
                    rem -= n
                }
            }
        }

        val userRepo = FakeUserProfileRepository()
        val assistants = linkedMapOf(
            "a-r2" to Assistant(id = "a-r2", name = "R2", avatar = r2Creds.absolutePath),
            "a-idx" to Assistant(id = "a-idx", name = "Idx", avatar = mediaIndex.absolutePath),
            "a-key" to Assistant(id = "a-key", name = "Key", avatar = strayKey.absolutePath),
            "a-unc1" to Assistant(id = "a-unc1", name = "Unc1", avatar = """\\attacker\share\evil.png"""),
            "a-unc2" to Assistant(id = "a-unc2", name = "Unc2", avatar = "//attacker/share/evil.png"),
            "a-unc3" to Assistant(id = "a-unc3", name = "Unc3", avatar = "file:////attacker/share/evil.png"),
            "a-unc4" to Assistant(id = "a-unc4", name = "Unc4", avatar = "file://attacker/share/evil.png"),
            "a-huge" to Assistant(id = "a-huge", name = "Huge", avatar = hugeDiskFile.absolutePath),
            "a-uri" to Assistant(id = "a-uri", name = "Uri", avatar = singleSlashUri),
            "a-trunc" to Assistant(id = "a-trunc", name = "Trunc"),
        )
        val server = startServer(
            assistantsById = assistants,
            userProfile = userRepo,
            userProfileAvatarDir = avatarDir,
        )
        try {
            val base = "http://127.0.0.1:${server.actualPort()}/api/v1"

            // 1. Internal denylist files inside allowed media/ root + Windows UNC/SMB paths -> 403 FORBIDDEN (never leak)
            for (aid in listOf("a-r2", "a-idx", "a-key", "a-unc1", "a-unc2", "a-unc3", "a-unc4")) {
                http.newCall(authGet("$base/assistants/$aid/asset/avatar")).execute().use { resp ->
                    val body = resp.body.string()
                    assertEquals(403, resp.code, "assistant=$aid body=$body")
                    assertTrue(body.contains("FORBIDDEN"), "assistant=$aid body=$body")
                    assertFalse(body.contains("R2_SUPER_SECRET"))
                    assertFalse(body.contains("PRIVATE_KEY_MATERIAL"))
                }
            }
            for (badUserPath in listOf(
                r2Creds.absolutePath,
                mediaIndex.absolutePath,
                """\\attacker\share\evil.png""",
                "//attacker/share/evil.png",
                "file:////attacker/share/evil.png",
            )) {
                userRepo.setProfileAvatar(badUserPath)
                http.newCall(authGet("$base/user-profile/avatar")).execute().use { resp ->
                    val body = resp.body.string()
                    assertEquals(403, resp.code, "user bad=$badUserPath body=$body")
                    assertTrue(body.contains("FORBIDDEN"), "user bad=$badUserPath body=$body")
                    assertFalse(body.contains("R2_SUPER_SECRET"))
                }
            }

            // 2. Truncated 4-byte PNG prefix + HTML payload -> downgraded to application/octet-stream + attachment
            val truncatedPngHtml = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47) + "<html><script>alert(1)</script></html>".toByteArray()
            http.newCall(authPostBytes("$base/user-profile/avatar", truncatedPngHtml)).execute().use { resp ->
                assertEquals(200, resp.code)
            }
            http.newCall(authGet("$base/user-profile/avatar")).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals("application/octet-stream", resp.header("Content-Type")?.substringBefore(';')?.trim())
                assertEquals("attachment", resp.header("Content-Disposition"))
                assertEquals("nosniff", resp.header("X-Content-Type-Options"))
                assertEquals("default-src 'none'; sandbox", resp.header("Content-Security-Policy"))
            }
            val savedTrunc = http.newCall(authPostBytes("$base/assistants/a-trunc/asset/avatar?ext=png", truncatedPngHtml)).execute().use { resp ->
                assertEquals(200, resp.code)
                ServerProtocol.json.decodeFromString<NameDto>(resp.body.string()).name
            }
            assistants["a-trunc"] = assistants.getValue("a-trunc").copy(avatar = savedTrunc)
            http.newCall(authGet("$base/assistants/a-trunc/asset/avatar")).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals("application/octet-stream", resp.header("Content-Type")?.substringBefore(';')?.trim())
                assertEquals("attachment", resp.header("Content-Disposition"))
            }

            // 3. Oversized >10 MiB file already on disk in media/ -> 413 Payload Too Large (bounded disk read)
            http.newCall(authGet("$base/assistants/a-huge/asset/avatar")).execute().use { resp ->
                val body = resp.body.string()
                assertEquals(413, resp.code, "huge assistant disk body=$body")
                assertTrue(body.contains("PAYLOAD_TOO_LARGE"), body)
                assertTrue(body.contains("Avatar asset exceeds maximum size (10 MiB)"), body)
            }
            userRepo.setProfileAvatar(hugeDiskFile.absolutePath)
            http.newCall(authGet("$base/user-profile/avatar")).execute().use { resp ->
                val body = resp.body.string()
                assertEquals(413, resp.code, "huge user disk body=$body")
                assertTrue(body.contains("PAYLOAD_TOO_LARGE"), body)
            }

            // 4. Positive: single-slash file:/<allowedRoot>/uri-ok.png works on both routes -> 200 OK
            http.newCall(authGet("$base/assistants/a-uri/asset/avatar")).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals("image/png", resp.header("Content-Type")?.substringBefore(';')?.trim())
                assertNull(resp.header("Content-Disposition"))
                assertContentEquals(pngBytes, resp.body.bytes())
            }
            userRepo.setProfileAvatar(singleSlashUri)
            http.newCall(authGet("$base/user-profile/avatar")).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals("image/png", resp.header("Content-Type")?.substringBefore(';')?.trim())
                assertNull(resp.header("Content-Disposition"))
                assertContentEquals(pngBytes, resp.body.bytes())
            }

            // 5. Positive: exact 10 MiB (MAX_AVATAR_UPLOAD_BYTES) PNG upload + read succeeds -> 200 OK
            val exactMaxPng = ByteArray(MAX_AVATAR_UPLOAD_BYTES)
            pngBytes.copyInto(exactMaxPng, 0)
            http.newCall(authPostBytes("$base/user-profile/avatar", exactMaxPng)).execute().use { resp ->
                assertEquals(200, resp.code)
            }
            http.newCall(authGet("$base/user-profile/avatar")).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals("image/png", resp.header("Content-Type")?.substringBefore(';')?.trim())
                assertNull(resp.header("Content-Disposition"))
                assertEquals(MAX_AVATAR_UPLOAD_BYTES, resp.body.bytes().size)
            }
        } finally {
            server.close()
        }
    }

    private fun streamingBody(totalBytes: Long, declaredLength: Long): RequestBody = object : RequestBody() {
        override fun contentType(): MediaType = "application/octet-stream".toMediaType()
        override fun contentLength(): Long = declaredLength
        override fun writeTo(sink: BufferedSink) {
            val chunk = ByteArray(64 * 1024) { 0x41 }
            var remaining = totalBytes
            while (remaining > 0L) {
                val n = minOf(chunk.size.toLong(), remaining).toInt()
                try {
                    sink.write(chunk, 0, n)
                    sink.flush()
                } catch (_: Throwable) {
                    // Server may close the stream immediately upon rejecting 413
                    return
                }
                remaining -= n
            }
        }
    }

    private fun createDirLink(link: File, target: File): Boolean = try {
        if (System.getProperty("os.name").orEmpty().lowercase().contains("win")) {
            ProcessBuilder("cmd", "/c", "mklink", "/J", link.absolutePath, target.absolutePath)
                .redirectErrorStream(true)
                .start()
                .waitFor() == 0
        } else {
            Files.createSymbolicLink(link.toPath(), target.toPath())
            true
        }
    } catch (_: Exception) {
        false
    }

    private fun authGet(url: String): Request =
        Request.Builder().url(url).header("Authorization", "Bearer tok-avatar-sec").get().build()

    private fun authPostBytes(url: String, bytes: ByteArray): Request =
        Request.Builder()
            .url(url)
            .header("Authorization", "Bearer tok-avatar-sec")
            .post(bytes.toRequestBody("application/octet-stream".toMediaType()))
            .build()

    private class FakeUserProfileRepository(initial: UserProfile = UserProfile()) : UserProfileRepository {
        private val state = MutableStateFlow(initial)
        override val userProfile: Flow<UserProfile> = state
        override fun userProfileSnapshot(): UserProfile = state.value
        override suspend fun setProfileName(name: String) {
            state.value = state.value.copy(name = name)
        }
        override suspend fun setProfileAvatar(avatar: String) {
            state.value = state.value.copy(avatar = avatar)
        }
        override suspend fun setProfilePersona(persona: String) {
            state.value = state.value.copy(persona = persona)
        }
    }

    private fun startServer(
        assistantsById: Map<String, Assistant>,
        userProfile: UserProfileRepository,
        userProfileAvatarDir: File?,
    ): MioHttpServer = MioHttpServer(
        config = ServerConfig(host = "127.0.0.1", port = 0, token = "tok-avatar-sec"),
        services = MioServerServices(
            providers = object : ProviderRepository {
                override val providers: Flow<List<Provider>> = flowOf(emptyList())
                override suspend fun getById(id: String): Provider? = null
                override suspend fun upsert(provider: Provider) {}
                override suspend fun delete(id: String) {}
                override suspend fun reorder(orderedIds: List<String>) {}
            },
            models = object : ModelRepository {
                override val models: Flow<List<ModelInfo>> = flowOf(emptyList())
                override fun modelsSnapshot(): List<ModelInfo> = emptyList()
                override suspend fun getById(id: String): ModelInfo? = null
                override suspend fun getByProvider(providerId: String): List<ModelInfo> = emptyList()
                override suspend fun upsert(model: ModelInfo) {}
                override suspend fun delete(id: String) {}
            },
            assistants = object : AssistantRepository {
                override val assistants: Flow<List<Assistant>> = flowOf(assistantsById.values.toList())
                override fun assistantsSnapshot(): List<Assistant> = assistantsById.values.toList()
                override suspend fun assistantsNow(): List<Assistant> = assistantsById.values.toList()
                override suspend fun getById(id: String): Assistant? = assistantsById[id]
                override suspend fun upsert(assistant: Assistant) {}
                override suspend fun delete(id: String) {}
                override suspend fun copy(id: String): Assistant? = null
            },
            sessions = object : SessionRepository {
                override fun observeByAssistant(assistantId: String): Flow<List<ChatSession>> = flowOf(emptyList())
                override fun observeMainSessions(): Flow<List<ChatSession>> = flowOf(emptyList())
                override fun observeChildren(parentSessionId: String): Flow<List<ChatSession>> = flowOf(emptyList())
                override suspend fun sessionIdsOfAssistant(assistantId: String): List<String> = emptyList()
                override suspend fun mainSessionIds(): List<String> = emptyList()
                override suspend fun getById(id: String): ChatSession? = null
                override fun observeById(id: String): Flow<ChatSession?> = flowOf(null)
                override suspend fun latestWithMessages(assistantId: String): ChatSession? = null
                override suspend fun upsert(session: ChatSession) {}
                override suspend fun updateConfig(sessionId: String, transform: (SessionConfig?) -> SessionConfig) {}
                override suspend fun delete(id: String) {}
                override suspend fun delete(ids: List<String>) {}
                override suspend fun setPinned(id: String, pinned: Boolean) {}
                override suspend fun setPinned(ids: List<String>, pinned: Boolean) {}
                override suspend fun rename(id: String, title: String) {}
                override suspend fun touch(id: String) {}
                override suspend fun sweepOrphanChildren() {}
                override suspend fun sweepDerivedSessions(cutoff: Long): Int = 0
                override suspend fun sweepEmptySessions(keep: Collection<String>, graceMs: Long) {}
            },
            messages = object : MessageRepository {
                override suspend fun getTimeline(sessionId: String) = SessionTimeline(emptyList(), emptyMap())
                override suspend fun getWindow(sessionId: String, request: TimelineWindowRequest) =
                    TimelineWindow(getTimeline(sessionId), false, 0, null)
                override suspend fun hasAnyMessage(sessionId: String) = false
                override suspend fun appendUser(sessionId: String, id: String, parts: List<ChatMessagePart>, source: String) =
                    ChatMessage(id = id, role = ChatRole.User, parts = parts, source = source)
                override suspend fun setReceiptPlacement(receiptIds: List<String>, placement: ReceiptPlacement?) {}
                override suspend fun seedGreeting(sessionId: String, groupId: String, texts: List<String>, selectedIndex: Int, createdAt: Long) =
                    ChatMessage(id = groupId, role = ChatRole.Assistant, parts = emptyList())
                override suspend fun appendAssistant(sessionId: String, id: String, parts: List<ChatMessagePart>, modelId: String?, usage: TokenUsage?, lastUsage: TokenUsage?, stats: GenerationStats?, createdAt: Long, finishedAt: Long?) =
                    ChatMessage(id = id, role = ChatRole.Assistant, parts = parts)
                override suspend fun regenerate(existingId: String, id: String, parts: List<ChatMessagePart>, modelId: String?, usage: TokenUsage?, lastUsage: TokenUsage?, stats: GenerationStats?, createdAt: Long, finishedAt: Long?) =
                    ChatMessage(id = id, role = ChatRole.Assistant, parts = parts)
                override suspend fun insertSummary(sessionId: String, id: String, content: String, foldedFromId: String, foldedToId: String, modelId: String?) =
                    ChatMessage(id = id, role = ChatRole.Assistant, parts = emptyList())
                override suspend fun unfoldSummary(summaryId: String) {}
                override suspend fun versionsOf(messageId: String) = emptyList<ChatMessage>()
                override suspend fun selectVersion(messageId: String) {}
                override suspend fun delete(messageId: String) {}
                override suspend fun editMessage(messageId: String, parts: List<ChatMessagePart>) =
                    ChatMessage(id = messageId, role = ChatRole.User, parts = parts)
                override suspend fun resetAfter(messageId: String) {}
            },
            config = object : ConfigRepository {
                override fun observeGlobal(): Flow<SessionConfig> = flowOf(SessionConfig())
                override suspend fun global(): SessionConfig = SessionConfig()
                override suspend fun updateGlobal(transform: (SessionConfig) -> SessionConfig) {}
            },
            selection = object : SelectionStore {
                override val modelId: Flow<String> = flowOf("")
                override val assistantId: Flow<String> = flowOf("")
                override val sessionId: Flow<String> = flowOf("")
                override suspend fun setModelId(id: String) {}
                override suspend fun setAssistantId(id: String) {}
                override suspend fun setSessionId(id: String) {}
                override suspend fun setAssistantAndSession(assistantId: String, sessionId: String) {}
                override fun startupSnapshot() = StartupSnapshot("", "", "")
                override fun syncStartupMirror(snapshot: StartupSnapshot) {}
            },
            sessionSend = object : SessionSendCommands {
                override suspend fun create(input: NewChat): ChatSession = ChatSession(id = "s1", title = "", assistantId = "")
                override suspend fun send(input: SendChat): SendChatResult = SendChatResult.Rejected("unused")
            },
            userProfile = userProfile,
            userProfileAvatarDir = userProfileAvatarDir,
        ),
    ).start()
}
