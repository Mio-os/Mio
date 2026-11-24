package com.mine.mio.core.repository.generation

import com.mine.mio.core.comfy.WorkflowImport
import com.mine.mio.core.domain.repository.AdvancedImageAccess
import com.mine.mio.core.domain.repository.AdvancedImageProfileRepository
import com.mine.mio.core.domain.repository.MediaRepository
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class ComfyImageStatusLockAuditTest {
    @TempDir lateinit var dir: File

    @Test
    fun `durable task status remains readable while remote submission is waiting`() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/prompt") { request ->
            val args = Json.parseToJsonElement(request.requestBody.reader().readText()).jsonObject
            val id = args.getValue("prompt_id").jsonPrimitive.content
            entered.complete(Unit)
            release.await(5, TimeUnit.SECONDS)
            val bytes = """{"prompt_id":"$id","number":1,"node_errors":{}}""".toByteArray()
            request.sendResponseHeaders(200, bytes.size.toLong())
            request.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val flow = WorkflowImport.read("""{"1":{"class_type":"LoadImage","inputs":{"image":"input.png"}},"2":{"class_type":"SaveImage","inputs":{"images":["1",0]}}}""")
            val profile = AdvancedImageProfile("image", "ComfyUI", "http://127.0.0.1:${server.address.port}", "workflow",
                protocol = AdvancedImageProtocol.COMFYUI, workflow = flow)
            val profiles = object : AdvancedImageProfileRepository {
                override val profiles = flowOf(listOf(profile))
                override suspend fun access(id: String) = AdvancedImageAccess(profile, "")
                override suspend fun save(profile: AdvancedImageProfile, apiKey: String) = error("unused")
                override suspend fun delete(id: String) = error("unused")
            }
            val media = Proxy.newProxyInstance(MediaRepository::class.java.classLoader,
                arrayOf(MediaRepository::class.java)) { _, _, _ -> error("Publishing is not reached") } as MediaRepository
            val repository = ComfyImageJobsImpl(dir.resolve("journal"), profiles, ComfyClient(OkHttpClient()), media)
            val source = ImageCreationSource(ImageCreationMode.ADVANCED, "image", ImageCreationOrigin.TOOLCALL, "", "s")
            val job = repository.submit(source, JsonObject(emptyMap()), "session:s", "one")
            val worker = launch { repository.run() }
            val observed = try {
                withTimeout(5000) { entered.await() }
                // process() already durably wrote the running state before contacting the server.
                // A local status lookup must not depend on that remote request completing.
                val disk = Json.parseToJsonElement(dir.resolve("journal/${job.id}.json").readText()).jsonObject
                assertEquals("生成中", disk.getValue("job").jsonObject.getValue("state").jsonPrimitive.content)
                withTimeoutOrNull(750) {
                    val current = repository.get(job.id, "session:s")
                    assertNull(repository.get(job.id, "session:other"))
                    assertEquals("生成中", repository.jobs.first().single().state)
                    current
                }
            } finally {
                release.countDown()
                worker.cancelAndJoin()
            }
            assertNotNull(repository.get(job.id, "session:s"), "The lookup works again after the remote request is released")
            assertNotNull(observed, "get_image_task is blocked behind the remote HTTP request while its state exists on disk")
            assertEquals("生成中", observed?.state)
        } finally {
            release.countDown()
            server.stop(0)
        }
    }
}
