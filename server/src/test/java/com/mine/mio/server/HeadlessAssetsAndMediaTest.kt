package com.mine.mio.server

import com.mine.mio.core.model.KnowledgeBase
import com.mine.mio.core.model.MemoryCategory
import com.mine.mio.core.model.MemoryFile
import com.mine.mio.core.model.MemoryScope
import com.mine.mio.core.model.MemoryWriteResult
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.model.WorkEnv
import com.mine.mio.core.model.WorkEnvFileEntry
import com.mine.mio.core.model.WorkEnvFileText
import com.mine.mio.core.server.api.MediaUploadDto
import com.mine.mio.core.server.api.MediaUploadResponseDto
import com.mine.mio.core.server.api.MemoryWriteDto
import com.mine.mio.core.server.api.NameDto
import com.mine.mio.core.server.api.ServerProtocol
import com.mine.mio.core.server.api.SkillListDto
import com.mine.mio.core.server.api.SkillTextWriteDto
import com.mine.mio.core.server.api.WorkEnvWriteTextDto
import java.io.File
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.jupiter.api.io.TempDir

class HeadlessAssetsAndMediaTest {

    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    @Test
    fun `asset routes and authenticated range media streaming work end to end`(@TempDir tempDir: File) = runBlocking {
        val token = "asset-test-token"
        val options = ServerLaunchOptions(
            dataDir = tempDir,
            host = "127.0.0.1",
            port = 0,
            explicitToken = token,
            explicitName = "AssetNode",
        )
        HeadlessMioServer.start(options).use { server ->
            val port = server.actualPort()
            val rootUrl = "http://127.0.0.1:$port"
            val base = "$rootUrl/api/v1"
            fun req(path: String) = Request.Builder().url("$base$path").header("Authorization", "Bearer $token")

            // 1. WorkEnv CRUD + file write/read/list
            val env = http.newCall(
                req("/workenvs").post(ServerProtocol.json.encodeToString(NameDto("Sandbox")).toRequestBody(jsonMedia)).build(),
            ).execute().use { resp ->
                assertEquals(201, resp.code)
                ServerProtocol.json.decodeFromString<WorkEnv>(resp.body.string())
            }
            http.newCall(
                req("/workenvs/${env.id}/files/text").put(
                    ServerProtocol.json.encodeToString(WorkEnvWriteTextDto("notes/readme.md", "hello workenv")).toRequestBody(jsonMedia),
                ).build(),
            ).execute().use { assertEquals(200, it.code) }

            val readBack = http.newCall(req("/workenvs/${env.id}/files/text?path=notes/readme.md").get().build()).execute().use { resp ->
                assertEquals(200, resp.code)
                ServerProtocol.json.decodeFromString<WorkEnvFileText>(resp.body.string())
            }
            assertEquals("hello workenv", readBack.text)

            val entries = http.newCall(req("/workenvs/${env.id}/files?path=notes").get().build()).execute().use { resp ->
                assertEquals(200, resp.code)
                ServerProtocol.json.decodeFromString<List<WorkEnvFileEntry>>(resp.body.string())
            }
            assertTrue(entries.any { it.name == "readme.md" })

            // 2. Memory write + list
            val memWrite = http.newCall(
                req("/memory/write").post(
                    ServerProtocol.json.encodeToString(
                        MemoryWriteDto(
                            scope = MemoryScope.global(),
                            category = MemoryCategory.PROFILE,
                            name = "user_pref",
                            content = "---\ndescription: pref\n---\nLikes Kotlin.",
                        ),
                    ).toRequestBody(jsonMedia),
                ).build(),
            ).execute().use { resp ->
                assertEquals(200, resp.code)
                ServerProtocol.json.decodeFromString<MemoryWriteResult>(resp.body.string())
            }
            assertTrue(memWrite is MemoryWriteResult.Success)
            val memFiles = http.newCall(req("/memory/files?scopeType=GLOBAL").get().build()).execute().use { resp ->
                assertEquals(200, resp.code)
                ServerProtocol.json.decodeFromString<List<MemoryFile>>(resp.body.string())
            }
            assertTrue(memFiles.any { it.name == "user_pref" })

            // 3. KnowledgeBase + Preset + Skill + Stats
            val kb = KnowledgeBase(id = "kb-1", name = "Docs")
            http.newCall(
                req("/knowledge/bases/kb-1").put(ServerProtocol.json.encodeToString(kb).toRequestBody(jsonMedia)).build(),
            ).execute().use { assertEquals(200, it.code) }
            val preset = TavernPreset(id = "pre-1", name = "MyPreset")
            http.newCall(
                req("/presets/pre-1").put(ServerProtocol.json.encodeToString(preset).toRequestBody(jsonMedia)).build(),
            ).execute().use { assertEquals(200, it.code) }
            http.newCall(
                req("/skills").post(ServerProtocol.json.encodeToString(NameDto("demo-skill")).toRequestBody(jsonMedia)).build(),
            ).execute().use { assertEquals(200, it.code) }
            http.newCall(
                req("/skills/demo-skill/text").put(
                    ServerProtocol.json.encodeToString(SkillTextWriteDto("SKILL.md", "---\nname: demo-skill\ndescription: hi\n---\n")).toRequestBody(jsonMedia),
                ).build(),
            ).execute().use { assertEquals(200, it.code) }
            // 错误字段名（path 替代 relPath）必须返回带可读提示的 JSON 400，而非空体 400
            http.newCall(
                req("/skills/demo-skill/text").put(
                    """{"path":"SKILL.md","content":"bad"}""".toRequestBody(jsonMedia),
                ).build(),
            ).execute().use { resp ->
                assertEquals(400, resp.code)
                val body = resp.body.string()
                assertTrue(body.contains("BAD_REQUEST") && body.contains("relPath"), "400 响应缺少可读提示: $body")
            }
            // 服务端 SLF4J 已绑定非 NOP 实现（日志不再静默丢失）
            assertTrue(
                !org.slf4j.LoggerFactory.getLogger("mio-test").javaClass.name.contains("NOPLogger"),
                "mio-server 运行时必须绑定真实 SLF4J provider",
            )
            val skills = http.newCall(req("/skills").get().build()).execute().use { resp ->
                assertEquals(200, resp.code)
                ServerProtocol.json.decodeFromString<SkillListDto>(resp.body.string())
            }
            assertTrue(skills.summaries.any { it.name == "demo-skill" })
            http.newCall(req("/stats/usage").get().build()).execute().use { assertEquals(200, it.code) }
            http.newCall(req("/stats/storage").get().build()).execute().use { assertEquals(200, it.code) }

            // 4. Media upload (valid 1x1 PNG) + unauthenticated rejection + signed URL + HTTP Range 206 partial content
            val pngBase64 = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="
            val payload = Base64.getDecoder().decode(pngBase64)
            val uploadResp = http.newCall(
                req("/media/upload").post(
                    ServerProtocol.json.encodeToString(
                        MediaUploadDto(
                            name = "pixel.png",
                            mime = "image/png",
                            base64 = pngBase64,
                        ),
                    ).toRequestBody(jsonMedia),
                ).build(),
            ).execute().use { resp ->
                assertEquals(201, resp.code)
                ServerProtocol.json.decodeFromString<MediaUploadResponseDto>(resp.body.string())
            }
            assertTrue(uploadResp.reference.startsWith("mio-image://v1/"))

            // Unauthenticated content fetch without sig must be 401
            val rawNoAuth = Request.Builder().url("$base/media/content?ref=${uploadResp.reference}").get().build()
            http.newCall(rawNoAuth).execute().use { assertEquals(401, it.code) }

            // Signed URL full fetch without Bearer header must be 200 and match exact bytes
            http.newCall(Request.Builder().url("$rootUrl${uploadResp.signedPath}").get().build()).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals("bytes", resp.header("Accept-Ranges"))
                assertContentEquals(payload, resp.body.bytes())
            }

            // Range request on signed URL must return 206 Partial Content with exact slice
            http.newCall(
                Request.Builder().url("$rootUrl${uploadResp.signedPath}").header("Range", "bytes=10-19").get().build(),
            ).execute().use { resp ->
                assertEquals(206, resp.code)
                assertEquals("bytes 10-19/${payload.size}", resp.header("Content-Range"))
                assertContentEquals(payload.copyOfRange(10, 20), resp.body.bytes())
            }
        }
    }
}
