package com.mine.mio.core.repository.generation

import com.mine.mio.core.comfy.WorkflowImport
import com.mine.mio.core.domain.attachment.ImageBytes
import com.mine.mio.core.domain.repository.AdvancedImageAccess
import com.mine.mio.core.domain.repository.AdvancedImageProfileRepository
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.domain.repository.StoredMediaImage
import com.mine.mio.core.model.generation.AdvancedImageProfile
import com.mine.mio.core.model.generation.AdvancedImageProtocol
import com.mine.mio.core.model.generation.ImageCreationMode
import com.mine.mio.core.model.generation.ImageCreationOrigin
import com.mine.mio.core.model.generation.ImageCreationSource
import com.mine.mio.core.network.comfy.ComfyClient
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.lang.reflect.Proxy
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class ComfyImageStatusConcurrencyTest {
    @TempDir lateinit var dir: File

    @Test fun `get and jobs remain readable while submission waits`() = checkReadDuring("/prompt")
    @Test fun `get and jobs remain readable while status request waits`() = checkReadDuring("/history/")
    @Test fun `get and jobs remain readable while download waits`() = checkReadDuring("/view")

    private fun checkReadDuring(path: String) = runBlocking {
        Server(path).use { server ->
            val fixture = fixture(server)
            val worker = launch { fixture.repository.run() }
            try {
                withTimeout(5_000) { server.entered.await() }
                val state = withTimeout(750) { fixture.repository.get(fixture.id, "session:s") }
                assertEquals("生成中", state?.state)
                assertEquals(state, withTimeout(750) { fixture.repository.jobs.first() }.single())
                assertNull(withTimeout(750) { fixture.repository.get(fixture.id, "session:other") })
            } finally {
                server.release.countDown()
                worker.cancelAndJoin()
            }
        }
    }

    @Test
    fun `concurrent workers publish once and never process the completed task again`() = runBlocking {
        Server("/view").use { server ->
            val fixture = fixture(server)
            val first = launch { fixture.repository.run() }
            val second = launch { fixture.repository.run() }
            try {
                withTimeout(5_000) { server.entered.await() }
                assertEquals("生成中", withTimeout(750) { fixture.repository.get(fixture.id, "session:s") }?.state)
                server.release.countDown()
                withTimeout(5_000) { fixture.repository.jobs.first { it.single().state == "已保存" } }
                // 让另一消费者从维护锁醒来，核对其领取前的旧快照。
                delay(100)
                assertEquals(1, server.submissions.get())
                assertEquals(1, server.downloads.get())
                assertEquals(1, fixture.publications.get())
            } finally {
                server.release.countDown()
                first.cancelAndJoin()
                second.cancelAndJoin()
            }
        }
    }

    private suspend fun fixture(server: Server): Fixture {
        val flow = WorkflowImport.read("""{"1":{"class_type":"LoadImage","inputs":{"image":"input.png"}},"2":{"class_type":"SaveImage","inputs":{"images":["1",0]}}}""")
        val profile = AdvancedImageProfile("image", "ComfyUI", server.url, "workflow",
            protocol = AdvancedImageProtocol.COMFYUI, workflow = flow)
        val profiles = object : AdvancedImageProfileRepository {
            override val profiles = flowOf(listOf(profile))
            override suspend fun access(id: String) = AdvancedImageAccess(profile, "")
            override suspend fun save(profile: AdvancedImageProfile, apiKey: String) = error("unused")
            override suspend fun delete(id: String) = error("unused")
        }
        val publications = AtomicInteger()
        val file = dir.resolve("published.png")
        val media = Proxy.newProxyInstance(MediaRepository::class.java.classLoader,
            arrayOf(MediaRepository::class.java)) { _, method, args ->
            check(method.name == "publishCreation")
            file.outputStream().use { (args[0] as ImageBytes).writeTo(it) }
            publications.incrementAndGet()
            StoredMediaImage("mio-image://v1/result", file)
        } as MediaRepository
        val repository = ComfyImageJobsImpl(dir.resolve("journal"), profiles, ComfyClient(OkHttpClient()), media)
        val source = ImageCreationSource(ImageCreationMode.ADVANCED, "image", ImageCreationOrigin.TOOLCALL, "", "s")
        val job = repository.submit(source, JsonObject(emptyMap()), "session:s", "one")
        return Fixture(repository, job.id, publications)
    }

    private data class Fixture(val repository: ComfyImageJobsImpl, val id: String, val publications: AtomicInteger)

    private class Server(private val blockedPath: String) : AutoCloseable {
        val entered = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val submissions = AtomicInteger()
        val downloads = AtomicInteger()
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val url get() = "http://127.0.0.1:${server.address.port}"

        init {
            server.createContext("/") { request ->
                val path = request.requestURI.path
                val body = when {
                    path == "/prompt" -> {
                        submissions.incrementAndGet()
                        val json = Json.parseToJsonElement(request.requestBody.reader().readText()).jsonObject
                        val id = json.getValue("prompt_id").jsonPrimitive.content
                        """{"prompt_id":"$id","number":1,"node_errors":{}}"""
                    }
                    path == "/view" -> {
                        downloads.incrementAndGet()
                        "image bytes"
                    }
                    else -> {
                        val id = path.removePrefix("/history/")
                        """{"$id":{"status":{"status_str":"success","completed":true},"outputs":{"2":{"images":[{"filename":"saved.png","type":"output"}]}}}}"""
                    }
                }.toByteArray()
                if (path.startsWith(blockedPath)) {
                    entered.complete(Unit)
                    release.await(10, TimeUnit.SECONDS)
                }
                request.sendResponseHeaders(200, body.size.toLong())
                request.responseBody.use { it.write(body) }
            }
            server.start()
        }

        override fun close() {
            release.countDown()
            server.stop(0)
        }
    }
}
