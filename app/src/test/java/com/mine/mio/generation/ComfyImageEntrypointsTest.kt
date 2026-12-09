package com.mine.mio.generation

import android.app.Application
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.comfy.*
import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.generation.*
import com.mine.mio.core.domain.repository.*
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.*
import com.mine.mio.core.model.generation.*
import com.mine.mio.core.network.imagegen.advanced.ImageTestServer
import com.mine.mio.core.network.imagegen.advanced.reply
import com.mine.mio.core.repository.di.repositoryModule
import com.mine.mio.core.tools.local.AdvancedImageGenTool
import com.mine.mio.feature.creation.*
import java.lang.reflect.Proxy
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[36],application=Application::class,manifest=Config.NONE)
@OptIn(ExperimentalCoroutinesApi::class)
class ComfyImageEntrypointsTest {
    private inline fun <reified T> port(crossinline value: () -> Any): T =
        Proxy.newProxyInstance(T::class.java.classLoader,arrayOf(T::class.java)) { _,_,_ -> value() } as T

    @Test fun chatFlowAndLibraryUseOwnProfilesAndPublishDecodedImages() = runBlocking(Dispatchers.IO) {
        val png = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGP4z8AAAAMBAQDJ/pLvAAAAAElFTkSuQmCC")
        val submitted = CopyOnWriteArrayList<String>()
        ImageTestServer { http ->
            val key = http.requestHeaders.getFirst("Authorization").removePrefix("Bearer ")
            val body = when (http.requestURI.path) {
                "/upload/image" -> {
                    check(http.requestBody.readBytes().toString(Charsets.ISO_8859_1).contains(png.toString(Charsets.ISO_8859_1)))
                    """{"name":"$key.png","subfolder":"mobile","type":"input"}""".toByteArray()
                }
                "/prompt" -> {
                    val req = Json.parseToJsonElement(http.requestBody.reader().readText()).jsonObject
                    val input = req.getValue("prompt").jsonObject.getValue("1").jsonObject.getValue("inputs").jsonObject
                    check(input["image"] == JsonPrimitive("mobile/$key.png"))
                    submitted += key
                    """{"prompt_id":"$key","node_errors":{}}""".toByteArray()
                }
                "/history/$key" -> """{"$key":{"status":{"status_str":"success"},"outputs":{"2":{"images":[{"filename":"saved.png","type":"output"}]}}}}""".toByteArray()
                "/view" -> png
                else -> error("unexpected route")
            }
            http.reply(200,body)
        }.use { server ->
            val graph = WorkflowImport.read("""{"1":{"class_type":"LoadImage","inputs":{"image":"input.png"}},"2":{"class_type":"SaveImage","inputs":{"images":["1",0],"filename_prefix":"test"}}}""")
            val sources = listOf("chat","flow","library").map { id ->
                AdvancedImageProfile(id,id,server.url,"workflow",protocol=AdvancedImageProtocol.COMFYUI,
                    workflow=graph.copy(parameters=listOf(ComfyParameter("source_$id","image",listOf(ComfyField("1","image"))))))
            }
            val profiles = object : AdvancedImageProfileRepository {
                override val profiles = flowOf(sources)
                override suspend fun access(id: String) = sources.find { it.id==id }?.let { AdvancedImageAccess(it,id) }
                override suspend fun save(profile: AdvancedImageProfile,apiKey: String) = error("unused")
                override suspend fun delete(id: String) = error("unused")
            }
            val app = koinApplication {
                androidContext(RuntimeEnvironment.getApplication())
                modules(
                    repositoryModule,
                    module {
                        single<AdvancedImageProfileRepository>(org.koin.core.qualifier.named("local_backend")) { profiles }
                        single<AdvancedImageProfileRepository> { profiles }
                        single { okhttp3.OkHttpClient() }
                    },
                )
            }
            Dispatchers.setMain(Dispatchers.Unconfined)
            try {
                val jobs = app.koin.get<ComfyImageJobs>()
                val media = app.koin.get<MediaRepository>()
                val advanced = AdvancedImageGenerationService(profiles,app.koin.get())
                val models = port<ModelRepository> { flowOf(emptyList<ModelInfo>()) }
                val vm = CreationLibraryViewModel(models,profiles,SimpleImageGenerationService(models,app.koin.get(),app.koin.get()),
                    advanced,media,SavedStateHandle(),jobs)
                val sessions = port<SessionRepository> { ChatSession("s","session","a",config=SessionConfig(advancedImageProfileId="chat")) }
                val assistant = Assistant("a","assistant","")
                val selection = ChatSelection(port<SelectionStore> { StartupSnapshot(assistantId="a") },sessions)
                val ref = media.importImage(com.mine.mio.core.domain.attachment.ImageBytes { it.write(png) },"frame.png")
                val turn = ChatMessage("user",ChatRole.User,listOf(ChatMessagePart.Image(ref)))
                val attachments = com.mine.mio.core.tools.local.ComfyAttachments(port<MessageRepository> { turn },media)
                val mediaScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
                val mediaJobs = com.mine.mio.core.tools.local.MediaJobProvider(comfyImages = jobs, scope = mediaScope)
                val tool = AdvancedImageGenTool(selection,port<AssistantRepository> { assistant },sessions,advanced,media,jobs,attachments,
                    mediaJobs = mediaJobs)
                val worker = launch { jobs.run() }
                try {
                    for (id in listOf("chat","flow")) {
                        val config = SessionConfig(advancedImageProfileId=id)
                        val def = tool.definitionFor(config)
                        val offer = tool.resolveComfyOffer(config)
                        val args = buildJsonObject { put("source_$id","attachment:1") }
                        assertEquals(args.keys + "notify",def.inputSchema.getValue("properties").jsonObject.keys)
                        val call = ToolCallContext(tool,def.name,args,"s",replyId="r", callId=id,
                            workspaceConfig=config.takeIf { id=="flow" },flowTaskId=id.takeIf { id=="flow" },comfyOffer=offer,userMessageId="user")
                        repeat(2) { val result = tool.invoke(args,call); assertFalse(result.text,result.isError) }
                    }
                    vm.selectSource(CreationSourceRef(ImageCreationMode.ADVANCED,"library"))
                    withTimeout(8000) { vm.state.first { it.workflow != null } }
                    vm.editField("source_library",ref)
                    vm.generate()
                    val works = withTimeout(18000) { media.images().first { it.count { item -> item.creation!=null } == 3 } }
                    assertEquals(sources.map { it.id }.toSet(),works.mapNotNull { it.creation?.bindingId }.toSet())
                    assertEquals(listOf("chat","flow","library"),submitted.sorted())
                    for (work in works.filter { it.creation!=null }) assertArrayEquals(png,media.saveLocal(work.reference).readBytes())
                } finally { worker.cancelAndJoin(); mediaScope.cancel(); vm.viewModelScope.cancel() }
            } finally { Dispatchers.resetMain(); app.close() }
        }
    }
}
