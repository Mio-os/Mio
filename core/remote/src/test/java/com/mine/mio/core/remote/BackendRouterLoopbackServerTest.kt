package com.mine.mio.core.remote

import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.ConfigRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.domain.repository.SelectionStore
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.model.AgentConfigOverrides
import com.mine.mio.core.model.StartupSnapshot
import com.mine.mio.core.server.MioHttpServer
import com.mine.mio.core.server.MioServerServices
import com.mine.mio.core.server.ServerConfig
import com.mine.mio.core.server.api.LOCAL_NODE_ID
import com.mine.mio.core.server.api.ServerCapabilities
import com.mine.mio.core.server.api.ServerNodeProfile
import java.io.File
import java.lang.reflect.Proxy
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class BackendRouterLoopbackServerTest {

    @Test
    fun `loopback server mode never initializes localBackendLazy and connects to 127_0_0_1`(@TempDir dir: File) = runBlocking {
        val token = "android-loopback-test-token-123456"
        val http = MioHttpServer(
            config = ServerConfig(
                host = "127.0.0.1",
                port = 0,
                token = token,
                nodeId = "android-node-1",
                nodeName = "Android Pixel",
                osName = "Android 16",
                capabilities = setOf(ServerCapabilities.CORE_CHAT),
            ),
            services = MioServerServices(
                providers = emptyRepoStub(),
                models = emptyRepoStub(),
                assistants = emptyRepoStub(),
                sessions = emptyRepoStub(),
                messages = emptyRepoStub(),
                config = emptyRepoStub(),
                selection = emptyRepoStub(),
            ),
        ).start(wait = false)
        try {
            val port = http.actualPort()
            val loopbackProfile = ServerNodeProfile(
                id = LOCAL_NODE_ID,
                name = "本机 Server",
                baseUrl = "http://127.0.0.1:$port",
                token = token,
            )
            val localTouched = AtomicBoolean(false)
            val localLazy = lazy<MioClient> {
                localTouched.set(true)
                error("SERVER 模式下主进程绝不应触碰 localClientLazy")
            }
            val store = InMemoryServerNodeStore()
            val router = BackendRouter(
                localClientLazy = localLazy,
                nodeStore = store,
                cacheRoot = dir,
                loopbackServerProfileProvider = { loopbackProfile },
            )

            // 同步预挂回环句柄：首帧前 current 即走回环，绝不实例化 localClientLazy
            // 同时校验单总插座 socket 的 Object 方法（toString/hashCode）绝不触碰 localClientLazy
            assertTrue(router.socket.chat.providers.toString().contains("ProviderRepository"))
            assertFalse(localTouched.get())
            router.primeLoopbackServer(loopbackProfile)
            assertFalse(localTouched.get())
            assertEquals(BackendStatus.CONNECTING, router.state.value.status)
            assertTrue(router.current.isRemote)

            // 连接真实本机 127.0.0.1 Server 并校验 osName 透传与节点列表无污染
            val connected = router.connectLoopbackServer(loopbackProfile).getOrThrow()
            assertEquals(BackendStatus.CONNECTED, connected.status)
            assertEquals(LOCAL_NODE_ID, connected.profile.id)
            assertEquals("Android 16", connected.remoteInfo?.osName)
            assertFalse(connected.isRemote)
            assertTrue(store.nodes.value.isEmpty())
            assertFalse(localTouched.get())

            // switchToLocal 在 SERVER 模式下仍回到 127.0.0.1 回环，不触碰 localBackendLazy
            val backLocal = router.switchToLocal().getOrThrow()
            assertEquals(BackendStatus.CONNECTED, backLocal.status)
            assertEquals("http://127.0.0.1:$port", backLocal.profile.baseUrl)
            assertFalse(localTouched.get())
        } finally {
            http.stop()
        }
    }

    private inline fun <reified T : Any> emptyRepoStub(): T = Proxy.newProxyInstance(
        T::class.java.classLoader,
        arrayOf(T::class.java),
    ) { _, method, _ ->
        when (method.name) {
            "getProviders", "getModels", "getAssistants", "observeMainSessions" -> flowOf(emptyList<Any>())
            "observeGlobal" -> flowOf(AgentConfigOverrides())
            "getGlobal", "getOverrides" -> AgentConfigOverrides()
            "startupSnapshot", "snapshot" -> StartupSnapshot()
            "getModelId", "getAssistantId", "getSessionId" -> flowOf("")
            "getById", "findById" -> null
            "assistantsNow", "modelsNow", "providersNow", "listAll" -> emptyList<Any>()
            else -> when (method.returnType) {
                List::class.java -> emptyList<Any>()
                Set::class.java -> emptySet<Any>()
                Map::class.java -> emptyMap<Any, Any>()
                Boolean::class.javaPrimitiveType -> false
                Int::class.javaPrimitiveType -> 0
                Long::class.javaPrimitiveType -> 0L
                String::class.java -> ""
                kotlinx.coroutines.flow.Flow::class.java -> emptyFlow<Any>()
                else -> Unit
            }
        }
    } as T
}
