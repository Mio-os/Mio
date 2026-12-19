package com.mine.mio.core.repository.generation

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.mine.mio.core.database.db.MioDatabase
import com.mine.mio.core.domain.generation.RemoteVideo
import com.mine.mio.core.domain.generation.VideoGateway
import com.mine.mio.core.domain.generation.VideoHttpFailure
import com.mine.mio.core.domain.generation.VideoPhase
import com.mine.mio.core.domain.repository.VideoAccess
import com.mine.mio.core.domain.repository.VideoProfileRepository
import com.mine.mio.core.model.generation.VideoProfile
import com.mine.mio.core.model.generation.VideoProtocol
import com.mine.mio.core.network.imagegen.advanced.ImageTestServer
import com.mine.mio.core.network.imagegen.advanced.reply
import com.mine.mio.core.network.videogen.VideoNetworkGateway
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

class VideoTaskRecoveryTest {
    @TempDir lateinit var dir: File
    private lateinit var db: MioDatabase
    private val root get() = dir.resolve("videos")
    private val cacheDir get() = dir.resolve("cache").apply { mkdirs() }
    private var clock = 1L
    private val clip by lazy { File(System.getProperty("mio.fixture.mp4")).readBytes() }
    private var profile = VideoProfile("id", "Seedance", wireId = "doubao-seedance-2-0-260128")
    private var apiKey = "private-fixture"
    private val profiles = object : VideoProfileRepository {
        override val profiles get() = flowOf(listOf(profile))
        override suspend fun access(id: String) = VideoAccess(profile, apiKey).takeIf { id == profile.id }
        override suspend fun save(profile: VideoProfile, apiKey: String) = Unit
        override suspend fun delete(id: String) = Unit
    }
    private val creates = AtomicInteger()
    private var failure: Exception? = null
    private val remote = object : VideoGateway {
        override suspend fun create(profile: VideoProfile, key: String, prompt: String): String {
            creates.incrementAndGet()
            failure?.let { throw it }
            return "cgt-123"
        }
        override suspend fun query(profile: VideoProfile, key: String, remoteId: String): RemoteVideo {
            failure?.let { throw it }
            return RemoteVideo(VideoPhase.DOWNLOADING, "https://cdn.test/file")
        }
        override suspend fun download(url: String, destination: File) = destination.writeBytes(clip)
    }

    private fun open(): MioDatabase = Room.databaseBuilder<MioDatabase>(File(dir, "mio.db").absolutePath)
        .setDriver(BundledSQLiteDriver())
        .build()

    private fun reopen() {
        db.close()
        db = open()
    }

    @BeforeEach fun setup() { db = open() }
    @AfterEach fun cleanup() { db.close() }

    private fun service(gateway: VideoGateway = remote) = VideoTasks(
        db.videoDao(), profiles, gateway,
        VideoWorkFiles(root, cacheDir) {
            require(it.readBytes().contentEquals(clip))
            VideoMetadata(1000, 32, 32)
        },
    ) { clock }

    @Test fun incompleteCloudProfilesFailAtSubmissionBeforeEnqueuing() = runBlocking {
        val tasks = service()
        for (protocol in listOf(VideoProtocol.SEEDANCE, VideoProtocol.HAPPYHORSE)) {
            profile = profile.copy(protocol = protocol, wireId = "")
            for (key in listOf("", "private-fixture")) {
                apiKey = key
                val operation = "${protocol.name}-${key.length}"
                val failure = runCatching { tasks.submit(profile.id, "cat", "owner", operation) }.exceptionOrNull()
                assertTrue(failure is IllegalArgumentException)
                assertNull(db.videoDao().operation("owner", operation))
            }
        }
        assertEquals(0, creates.get())
    }

    @Test fun seedanceSurvivesDatabaseReopensAndPublishesOnce() = verifyRecovery(VideoProtocol.SEEDANCE)
    @Test fun aliyunSurvivesDatabaseReopensAndPublishesOnce() = verifyRecovery(VideoProtocol.HAPPYHORSE)
    @Test fun comfyTracksSameJobAcrossDatabaseReopens() = verifyRecovery(VideoProtocol.COMFYUI)

    private fun verifyRecovery(protocol: VideoProtocol) = runBlocking(Dispatchers.IO) {
        val posts = AtomicInteger()
        val gets = AtomicInteger()
        val downloads = AtomicInteger()
        var serverUrl = ""
        ImageTestServer(secure = protocol != VideoProtocol.COMFYUI) { exchange ->
            if (exchange.requestURI.path == "/signed.mp4") {
                check(exchange.requestHeaders.getFirst("Authorization") == null)
                downloads.incrementAndGet()
                exchange.reply(200, clip)
                return@ImageTestServer
            }
            check(exchange.requestHeaders.getFirst("Authorization") == "Bearer private-fixture")
            if (protocol == VideoProtocol.COMFYUI) {
                val body = when (exchange.requestURI.path) {
                    "/prompt" -> { posts.incrementAndGet(); """{"prompt_id":"cgt-1"}""" }
                    "/history/cgt-1" -> if (gets.incrementAndGet() < 3) "{}" else
                        """{"cgt-1":{"status":{"status_str":"success"},"outputs":{"2":{"images":[{"filename":"result.mp4","type":"output"}]}}}}"""
                    "/queue" -> if (gets.get() == 1) """{"queue_pending":[[0,"cgt-1",{},{}]],"queue_running":[]}""" else
                        """{"queue_pending":[],"queue_running":[[0,"cgt-1",{},{}]]}"""
                    "/view" -> { downloads.incrementAndGet(); exchange.reply(200, clip); return@ImageTestServer }
                    else -> error("unexpected route")
                }
                exchange.reply(200, body.toByteArray())
                return@ImageTestServer
            }
            val json = if (exchange.requestMethod == "POST") {
                posts.incrementAndGet()
                if (protocol == VideoProtocol.HAPPYHORSE) """{"output":{"task_id":"cgt-1","task_status":"PENDING"}}"""
                else """{"id":"cgt-1"}"""
            } else {
                val index = gets.getAndIncrement()
                if (protocol == VideoProtocol.HAPPYHORSE) {
                    check(exchange.requestURI.path == "/api/v1/tasks/cgt-1")
                    val status = listOf("PENDING", "RUNNING", "SUCCEEDED")[index]
                    """{"output":{"task_id":"cgt-1","task_status":"$status","video_url":"$serverUrl/signed.mp4"}}"""
                } else {
                    val status = listOf("queued", "running", "succeeded")[index]
                    """{"id":"cgt-1","status":"$status","content":{"video_url":"$serverUrl/signed.mp4"}}"""
                }
            }
            exchange.reply(200, json.toByteArray())
        }.use { api ->
            serverUrl = api.url
            profile = if (protocol == VideoProtocol.HAPPYHORSE) VideoProfile("id", "阿里云", api.url, "happyhorse-1.1-t2v", protocol = protocol)
            else if (protocol == VideoProtocol.COMFYUI) profile.copy(baseUrl = api.url, protocol = protocol, workflow =
                com.mine.mio.core.comfy.WorkflowImport.read("""{"1":{"class_type":"Caption","inputs":{"text":""}},"2":{"class_type":"SaveVideo","inputs":{"video":["1",0]}}}""")
                    .copy(parameters = listOf(com.mine.mio.core.comfy.ComfyParameter("prompt", "string", listOf(com.mine.mio.core.comfy.ComfyField("1", "text"))))))
            else profile.copy(baseUrl = api.url + "/api/v3")
            val (tls, trust) = ImageTestServer.tls
            val gateway = VideoNetworkGateway(OkHttpClient.Builder().sslSocketFactory(tls.socketFactory, trust).build())
            var queue = service(gateway)
            val ids = (1..6).map { async { queue.submit("id", "海浪", "library", "click").id } }.awaitAll()
            assertEquals(1, ids.distinct().size)
            repeat(4) {
                reopen()
                queue = service(gateway)
                clock += 15000
                queue.processDue()
            }
            val task = queue.find(ids.first(), "library")!!
            assertEquals(VideoPhase.DONE, task.phase)
            assertEquals("mio-video://v1/${task.id}", task.reference)
            assertArrayEquals(clip, queue.file(task)!!.readBytes())
            assertFalse(queue.processDue())
            assertEquals(1, posts.get())
            assertEquals(3, gets.get())
            assertEquals(1, downloads.get())
            assertNull(queue.find(task.id, "another"))
            queue.removeWork(task.id)
            reopen()
            queue = service(gateway)
            queue.processDue()
            assertFalse(root.resolve("works/${task.id}.mp4").exists())
            assertEquals(0, queue.tasks.first().size)
        }
    }

    @Test fun interruptedDownloadRefreshesOriginalIdAndRejectsCorruptContent() = runBlocking(Dispatchers.IO) {
        var fetches = 0
        var queries = 0
        val gateway = object : VideoGateway by remote {
            override suspend fun query(profile: VideoProfile, key: String, remoteId: String): RemoteVideo {
                assertEquals("cgt-123", remoteId)
                return RemoteVideo(VideoPhase.DOWNLOADING, "https://cdn.test/" + ++queries)
            }
            override suspend fun downloadFor(profile: VideoProfile, key: String, url: String, destination: File) =
                download(url, destination)
            override suspend fun download(url: String, destination: File) {
                assertEquals("https://cdn.test/" + ++fetches, url)
                when (fetches) {
                    1 -> throw VideoHttpFailure(403)
                    2 -> destination.writeText("<html>expired</html>")
                    else -> destination.writeBytes(clip)
                }
            }
        }
        var queue = service(gateway)
        val task = queue.submit("id", "片段", "library", "save")
        queue.processDue()
        repeat(2) {
            queue.processDue()
            assertNull(queue.find(task.id, "library")!!.reference)
            assertTrue(root.resolve(".staging").listFiles().orEmpty().isEmpty())
            reopen()
            queue = service(gateway)
            clock += 20000
        }
        queue.processDue()
        assertEquals(VideoPhase.DONE, queue.find(task.id, "library")!!.phase)
        assertEquals(1, creates.get())
        assertEquals(3, fetches)
    }

    @Test fun validatedLocalMp4NeedsReadableVideoTrack() = runBlocking(Dispatchers.IO) {
        val id = java.util.UUID.randomUUID().toString()
        val files = VideoWorkFiles(root, cacheDir)
        assertTrue(runCatching { files.publish(id) { it.writeText("html") } }.isFailure)
        assertTrue(runCatching { files.publish(id) { it.writeBytes(clip.copyOf(clip.size - 10)) } }.isFailure)
        val meta = files.publish(id) { it.writeBytes(clip) }
        assertTrue(meta.durationMs > 0 && meta.width > 0 && meta.height > 0)
        assertArrayEquals(clip, files.file(id).readBytes())
    }

    @Test fun interruptedAndAmbiguousSubmissionsNeverPostAgain() = runBlocking(Dispatchers.IO) {
        var queue = service()
        val interrupted = queue.submit("id", "one", "chat", "one")
        db.videoDao().update(db.videoDao().get(interrupted.id)!!.copy(phase = "SUBMITTING"))
        reopen()
        queue = service()
        queue.processDue()
        assertEquals(VideoPhase.UNKNOWN, queue.find(interrupted.id, "chat")!!.phase)
        assertEquals(0, creates.get())
        failure = IOException("lost response")
        val timedOut = queue.submit("id", "one", "chat", "two")
        queue.processDue()
        reopen()
        queue = service()
        queue.resume(timedOut.id)
        assertFalse(queue.processDue())
        assertEquals(1, creates.get())
    }

    @Test fun retryQueryAuthRepairAndRenameRecoveryUseSameRemoteTask() = runBlocking(Dispatchers.IO) {
        var queue = service()
        val task = queue.submit("id", "one", "flow", "node")
        queue.processDue(false)
        assertEquals(0, creates.get())
        clock += 16000
        queue.processDue()
        failure = VideoHttpFailure(429)
        queue.processDue()
        assertFalse(queue.processDue())
        clock += 6000
        failure = VideoHttpFailure(401)
        queue.processDue()
        assertEquals(VideoPhase.PAUSED, queue.find(task.id, "flow")!!.phase)
        queue.resume(task.id)
        profile = profile.copy(baseUrl = "https://other.test/v3")
        queue.processDue()
        assertEquals(VideoPhase.PAUSED, queue.find(task.id, "flow")!!.phase)
        val row = db.videoDao().get(task.id)!!
        db.videoDao().update(row.copy(phase = "DOWNLOADING", nextAt = clock))
        root.resolve("works/${task.id}.mp4").apply { parentFile!!.mkdirs(); writeBytes(clip) }
        reopen()
        queue = service()
        queue.processDue()
        assertEquals(VideoPhase.DONE, queue.find(task.id, "flow")!!.phase)
        assertEquals(1, creates.get())
    }
}
