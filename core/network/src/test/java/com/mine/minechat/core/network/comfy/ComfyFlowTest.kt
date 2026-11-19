package com.mine.minechat.core.network.comfy

import com.mine.minechat.core.comfy.*
import com.mine.minechat.core.network.imagegen.advanced.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.Base64

class ComfyFlowTest {
    @TempDir lateinit var dir: File
    @Test fun textToImage() = roundTrip("t2i", false, false)
    @Test fun wholeImageRedraw() = roundTrip("i2i", true, false)
    @Test fun textToVideo() = roundTrip("t2v", false, true)
    @Test fun firstFrameToVideo() = roundTrip("i2v", true, true)

    @Test fun rejectedNodeAndAmbiguousPostDoNotReplay() = runBlocking {
        val graph = WorkflowImport.read(javaClass.getResource("/comfy/t2i.json")!!.readText())
        val calls = java.util.concurrent.atomic.AtomicInteger()
        ImageTestServer { request ->
            if (calls.incrementAndGet()==1) {
                request.responseHeaders.set("Retry-After","0")
                request.reply(503,byteArrayOf())
            } else request.reply(400,"""{"error":{"type":"prompt_outputs_failed_validation"},"node_errors":{"1":{"errors":[{"message":"Value not in list"}]}}}""".toByteArray())
        }.use { api ->
            val client = ComfyClient(OkHttpClient())
            suspend fun failure() = runCatching { client.submit(api.url,"",graph,JsonObject(emptyMap())) }
                .exceptionOrNull() as com.mine.minechat.core.domain.generation.VideoHttpFailure
            assertEquals(503,failure().status)
            assertEquals(1,calls.get())
            assertEquals("节点 1 · Value not in list",failure().detail)
            assertEquals(2,calls.get())
        }
    }

    private fun roundTrip(mode: String, upload: Boolean, video: Boolean) = runBlocking {
        val source = javaClass.getResource("/comfy/$mode.json")!!.readText()
        val expected = Json.parseToJsonElement(source).jsonObject
        // Exercise the same add, edit and connect operations exposed by the empty canvas.
        var canvas = ComfyWorkflow()
        val ids = expected.mapValues { (_,entry) ->
            canvas = canvas.add(entry.jsonObject.getValue("class_type").jsonPrimitive.content,NodePoint(0f,0f))
            canvas.nodes.keys.last()
        }
        expected.forEach { (original, entry) ->
            for ((field,value) in entry.jsonObject.getValue("inputs").jsonObject) {
                val sourceId = value.linkSource()
                canvas = if (sourceId == null) canvas.setInput(ids.getValue(original),field,value)
                    else canvas.connect(ids.getValue(sourceId),value.jsonArray[1].jsonPrimitive.int,ids.getValue(original),field)
            }
        }
        canvas = canvas.copy(output=ids.getValue("8"))
        val rebuilt = WorkflowImport.read(canvas.canvasJson().toString()).compile(JsonObject(emptyMap()))
        for ((original,id) in ids) {
            val expectedInputs = expected.getValue(original).jsonObject.getValue("inputs").jsonObject.mapValues { (_,value) ->
                value.linkSource()?.let { connection(ids.getValue(it),value.jsonArray[1].jsonPrimitive.int) } ?: value
            }
            assertEquals(JsonObject(expectedInputs),rebuilt.getValue(id).jsonObject["inputs"])
        }
        val params = mutableListOf(ComfyParameter("prompt","string",listOf(ComfyField("2","text"))))
        if (upload) params += ComfyParameter("first_frame","image",listOf(ComfyField("10","image")))
        val flow = WorkflowImport.read(source).copy(parameters = params)
        val png = Base64.getDecoder().decode(samplePng)
        val clip = javaClass.getResourceAsStream("/seedance/sample.mp4")!!.use { it.readBytes() }
        val input = dir.resolve("source.png").apply { writeBytes(png) }
        val args = buildJsonObject { put("prompt","海浪与纸船"); if (upload) put("first_frame","minechat-image://v1/test") }
        var uploads = 0
        var posts = 0
        var polls = 0
        val artifact = if (video) "out.mp4" else "out.png"
        ImageTestServer { e ->
            val json = when (e.requestURI.path) {
                "/upload/image" -> {
                    check(upload && e.requestMethod == "POST")
                    check(e.requestBody.readBytes().toString(Charsets.ISO_8859_1).contains(png.toString(Charsets.ISO_8859_1)))
                    uploads++
                    """{"name":"first.png","subfolder":"mobile","type":"input"}"""
                }
                "/prompt" -> {
                    check(e.requestMethod == "POST")
                    val job = Json.parseToJsonElement(e.requestBody.reader().readText()).jsonObject
                    val graph = job.getValue("prompt").jsonObject
                    check(graph.keys == expected.keys)
                    for ((id, raw) in expected) {
                        val want = raw.jsonObject
                        val actual = graph.getValue(id).jsonObject
                        check(actual["class_type"] == want["class_type"])
                        val inputs = want.getValue("inputs").jsonObject.toMutableMap()
                        if (id == "2") inputs["text"] = JsonPrimitive("海浪与纸船")
                        if (id == "10") inputs["image"] = JsonPrimitive("mobile/first.png")
                        check(actual["inputs"] == JsonObject(inputs))
                    }
                    posts++
                    """{"prompt_id":"job","number":1,"node_errors":{}}"""
                }
                "/history/job" -> if (++polls < 3) "{}" else
                    """{"job":{"status":{"status_str":"success","completed":true},"outputs":{"preview":{"images":[{"filename":"ignore.png"}]},"8":{"images":[{"filename":"$artifact","type":"output","subfolder":"works"}]}}}}"""
                "/queue" -> if (polls == 1) """{"queue_pending":[[0,"job",{},{}]],"queue_running":[]}"""
                    else """{"queue_pending":[],"queue_running":[[0,"job",{},{}]]}"""
                "/view" -> {
                    check(e.requestURI.query.contains("filename=$artifact") && e.requestURI.query.contains("subfolder=works"))
                    e.reply(200, if (video) clip else png); return@ImageTestServer
                }
                else -> error("unexpected route")
            }
            e.reply(200,json.toByteArray())
        }.use { server ->
            val client = ComfyClient(OkHttpClient()) { ref -> check(ref == "minechat-image://v1/test"); input }
            val id = client.submit(server.url,"",flow,args)
            assertEquals(ComfyPhase.QUEUED,client.status(server.url,"",id,flow,video).phase)
            assertEquals(ComfyPhase.RUNNING,client.status(server.url,"",id,flow,video).phase)
            val finished = client.status(server.url,"",id,flow,video)
            val dest = dir.resolve(artifact)
            client.download(server.url,"",finished.file!!,dest)
            assertArrayEquals(if (video) clip else png,dest.readBytes())
            assertEquals(if (upload) 1 else 0,uploads)
            assertEquals(1,posts)
        }
    }
}
