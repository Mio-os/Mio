package com.mine.minechat.core.repository.generation

import com.mine.minechat.core.comfy.WorkflowImport
import com.mine.minechat.core.domain.attachment.ImageBytes
import com.mine.minechat.core.domain.repository.*
import com.mine.minechat.core.model.generation.*
import com.mine.minechat.core.network.comfy.ComfyClient
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.lang.reflect.Proxy
import java.net.InetSocketAddress
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class ComfyImageRecoveryTest {
    @TempDir lateinit var dir: File

    @Test fun restartPollsOriginalJobAndPublishesOnceToOriginalOwner() = runBlocking {
        val posts = AtomicInteger()
        val seen = CompletableDeferred<String>()
        val bytes = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+j7b0AAAAASUVORK5CYII=")
        val server = HttpServer.create(InetSocketAddress("127.0.0.1",0),0)
        server.createContext("/") { request ->
            val body = when (val path = request.requestURI.path) {
                "/prompt" -> {
                    val data = Json.parseToJsonElement(request.requestBody.reader().readText()).jsonObject
                    val id = data.getValue("prompt_id").jsonPrimitive.content
                    posts.incrementAndGet()
                    seen.complete(id)
                    """{"prompt_id":"$id","number":1,"node_errors":{}}""".toByteArray()
                }
                "/view" -> bytes
                else -> {
                    val id = path.removePrefix("/history/")
                    """{"$id":{"status":{"status_str":"success","completed":true},"outputs":{"2":{"images":[{"filename":"saved.png","type":"output"}]}}}}""".toByteArray()
                }
            }
            request.sendResponseHeaders(200,body.size.toLong())
            request.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val workflow = WorkflowImport.read("""{"1":{"class_type":"LoadImage","inputs":{"image":"input.png"}},"2":{"class_type":"SaveImage","inputs":{"images":["1",0]}}}""")
            val profile = AdvancedImageProfile("image","ComfyUI","http://127.0.0.1:"+server.address.port,"workflow",
                protocol=AdvancedImageProtocol.COMFYUI,workflow=workflow)
            val profiles = object : AdvancedImageProfileRepository {
                override val profiles = flowOf(listOf(profile))
                override suspend fun access(id: String) = AdvancedImageAccess(profile,"")
                override suspend fun save(profile: AdvancedImageProfile,apiKey: String) = error("unused")
                override suspend fun delete(id: String) = error("unused")
            }
            val saved = dir.resolve("saved.png")
            val published = AtomicInteger()
            val media = Proxy.newProxyInstance(MediaRepository::class.java.classLoader,arrayOf(MediaRepository::class.java)) { _, method, args ->
                check(method.name == "publishCreation")
                saved.outputStream().use { (args[0] as ImageBytes).writeTo(it) }
                published.incrementAndGet()
                StoredMediaImage("minechat-image://v1/saved",saved)
            } as MediaRepository
            fun repository() = ComfyImageJobsImpl(dir.resolve("journal"),profiles,ComfyClient(OkHttpClient()),media)
            val original = repository()
            val source = ImageCreationSource(ImageCreationMode.ADVANCED,"image",ImageCreationOrigin.TOOLCALL,"","s")
            val owner = "session:s"
            val args = JsonObject(emptyMap())
            val job = original.submit(source,args,owner,"one")
            val first = launch { original.run() }
            try { assertEquals(job.id,withTimeout(5000) { seen.await() }) } finally { first.cancelAndJoin() }
            val restored = repository()
            assertNull(restored.get(job.id,"session:other"))
            val second = launch { restored.run() }
            try {
                val result = withTimeout(8000) { restored.jobs.map { it.single() }.first { it.image != null } }
                assertEquals("minechat-image://v1/saved",result.image)
                assertEquals(result,restored.submit(source,args,owner,"one"))
                assertArrayEquals(bytes,saved.readBytes())
                assertEquals(1,posts.get())
                assertEquals(1,published.get())
            } finally { second.cancelAndJoin() }
        } finally { server.stop(0) }
    }
}
