package com.mine.mio.core.network.voice

import com.mine.mio.core.model.VoiceProfile
import com.mine.mio.core.model.VoiceProtocol
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okio.Buffer
import com.mine.mio.core.domain.repository.VoiceCreationUnconfirmed
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class GeminiVoicesRepositoryTest {
    private val profile = VoiceProfile(id = "test", protocol = VoiceProtocol.Gemini, apiKey = "fixture")
    private fun repo(handler: (Request) -> Pair<Int, String>) = GeminiVoicesRepositoryImpl(
        OkHttpClient.Builder().addInterceptor {
            val req = it.request()
            val (code, json) = handler(req)
            Response.Builder().protocol(Protocol.HTTP_1_1).request(req).code(code).message("fixture")
                .body(json.toResponseBody()).build()
        }.build(),
    )
    private fun voice(id: String) = """{"id":"voice_$id","type":"replicated","display_name":"同名"}"""

    @Test fun readsAllPagesById() = runBlocking {
        val requests = mutableListOf<Request>()
        val api = repo { req ->
            requests += req
            200 to if (requests.size == 1) """{"voices":[${voice("a")}],"next_page_token":"x+y"}"""
            else """{"voices":[${voice("a")},${voice("b")}]}"""
        }
        assertEquals(listOf("voice_a", "voice_b"), api.list(profile).map { it.id })
        assertEquals(listOf("replicated", "prompted"), requests.first().url.queryParameterValues("type"))
        assertEquals("x+y", requests.last().url.queryParameter("page_token"))
        assertEquals("/v1beta/voices", requests.last().url.encodedPath)
        assertEquals("fixture", requests.first().header("x-goog-api-key"))
    }

    @Test fun replicateUploadsBothSlotsOnceAndStoresCloudVoice() = runBlocking {
        var calls = 0
        val api = repo { req ->
            calls++
            assertEquals("POST", req.method)
            assertTrue(req.body!!.isOneShot())
            val json = Json.parseToJsonElement(Buffer().apply { req.body!!.writeTo(this) }.readUtf8()).jsonObject
            assertTrue(json["store"]!!.jsonPrimitive.boolean)
            val voice = json["voice"]!!.jsonObject
            assertEquals("gemini-3.8-flash-tts", voice["model"]!!.jsonPrimitive.content)
            assertEquals("复刻名", voice["display_name"]!!.jsonPrimitive.content)
            assertEquals("replicated", voice["type"]!!.jsonPrimitive.content)
            val audio = voice["replicated"]!!.jsonObject
            assertEquals("AQI=", audio["source_audio"]!!.jsonObject["data"]!!.jsonPrimitive.content)
            assertEquals("AwQ=", audio["consent_audio"]!!.jsonObject["data"]!!.jsonPrimitive.content)
            assertEquals("audio/wav", audio["consent_audio"]!!.jsonObject["mime_type"]!!.jsonPrimitive.content)
            200 to """{"id":"voice_new","type":"replicated"}"""
        }
        val created = api.replicate(profile, "复刻名", byteArrayOf(1,2), byteArrayOf(3,4))
        assertEquals("voice_new", created.id)
        assertEquals("复刻名", created.displayName)
        assertEquals(1, calls)
    }

    @Test fun creationDistinguishesRejectedFromUnknown() {
        for (code in listOf(200, 400, 403, 429, 503)) {
            val error = assertThrows(IllegalStateException::class.java) {
                runBlocking { repo { code to "{}" }.replicate(profile, "name", byteArrayOf(1), byteArrayOf(2)) }
            }
            assertEquals(code == 200 || code >= 500, error is VoiceCreationUnconfirmed)
        }
    }

    @Test fun emptyAndFailedSecondPageDiffer() {
        assertTrue(runBlocking { repo { 200 to "{}" }.list(profile) }.isEmpty())
        val api = repo { if (it.url.queryParameter("page_token") == null)
            200 to """{"voices":[${voice("a")}],"next_page_token":"x"}""" else 403 to "private information" }
        val error = assertThrows(IllegalStateException::class.java) { runBlocking { api.list(profile) } }
        assertTrue("403" in error.message.orEmpty())
        assertFalse("private" in error.message.orEmpty())
    }

    @Test fun paginationEnforcesMaxPagesCapAndAllowsExactLimit() = runBlocking {
        // Positive: exactly MAX_PAGES (50) pages succeeds cleanly
        var okCalls = 0
        val okApi = repo {
            val page = ++okCalls
            val next = if (page < GeminiVoicesRepositoryImpl.MAX_PAGES) ""","next_page_token":"p$page"""" else ""
            200 to """{"voices":[${voice("v$page")}]$next}"""
        }
        val voices = okApi.list(profile)
        assertEquals(GeminiVoicesRepositoryImpl.MAX_PAGES, okCalls)
        assertEquals(GeminiVoicesRepositoryImpl.MAX_PAGES, voices.size)

        // Negative: unbounded distinct next_page_token aborts at MAX_PAGES without making page 51 call
        var loopCalls = 0
        val loopApi = repo {
            val page = ++loopCalls
            200 to """{"voices":[${voice("v$page")}],"next_page_token":"endless-$page"}"""
        }
        val ex = assertThrows(IllegalStateException::class.java) { runBlocking { loopApi.list(profile) } }
        assertTrue(ex.message.orEmpty().contains("分页超过上限"), "unexpected error: ${ex.message}")
        assertEquals(GeminiVoicesRepositoryImpl.MAX_PAGES, loopCalls)

        // Negative: repeating next_page_token still aborts immediately
        var repeatCalls = 0
        val repeatApi = repo {
            repeatCalls++
            200 to """{"voices":[${voice("a")}],"next_page_token":"same"}"""
        }
        val repeatEx = assertThrows(IllegalStateException::class.java) { runBlocking { repeatApi.list(profile) } }
        assertTrue(repeatEx.message.orEmpty().contains("重复分页"))
        assertEquals(2, repeatCalls)
    }
}
