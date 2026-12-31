package com.mine.mio.core.remote

import com.mine.mio.core.model.observability.FlowStreamEvent
import com.mine.mio.core.server.api.ServerNodeProfile
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class RemoteFlowTelemetrySourceTest {

    @Test
    fun observeResetsOrphanEventBeforeBlankLineAndFlushesEofFrame() = runBlocking {
        // 1) 首帧为孤立 event: flow_snapshot 后紧跟空行（无 data），绝不可泄漏到下一帧无 event 的 data；
        // 2) 末帧无尾随空行（直接 EOF），必须仍能正确冲刷出 FlowStreamEvent.Snapshot。
        val ssePayload = buildString {
            append("event: flow_snapshot\n")
            append("\n")
            append("data: {\"nodes\":[],\"edges\":[],\"activeCount\":0,\"recentSignals\":[]}\n")
            append("\n")
            append("event: flow_snapshot\n")
            append("data: {\"nodes\":[],\"edges\":[],\"activeCount\":0,\"recentSignals\":[]}")
        }
        val okHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(ssePayload.toResponseBody("text/event-stream".toMediaType()))
                    .build()
            })
            .build()
        val client = RemoteHttpClient(
            ServerNodeProfile(id = "n-flow", name = "flow", baseUrl = "http://127.0.0.1:1"),
            okHttp,
        )
        val source = RemoteFlowTelemetrySource(client)
        val events = source.observe(sessionId = "s1").toList()
        assertEquals(1, events.size, "孤立 event 不可污染下一帧，且 EOF 尾帧必须冲刷")
        assertIs<FlowStreamEvent.Snapshot>(events[0])
    }
}
