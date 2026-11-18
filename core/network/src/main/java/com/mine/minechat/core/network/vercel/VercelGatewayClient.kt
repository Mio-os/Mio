package com.mine.minechat.core.network.vercel

import com.mine.minechat.core.domain.repository.ToolSettingsRepository
import com.mine.minechat.core.domain.tool.VercelGateway
import com.mine.minechat.core.domain.tool.VercelGatewayResult
import com.mine.minechat.core.domain.tool.VercelGatewayResult.Failure
import com.mine.minechat.core.network.http.HttpClients
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

internal class VercelGatewayClient(
    private val settings: ToolSettingsRepository,
    private val client: Call.Factory,
) : VercelGateway {
    constructor(settings: ToolSettingsRepository, http: HttpClients) : this(settings, http.derived(45) {
        callTimeout(60, TimeUnit.SECONDS)
        retryOnConnectionFailure(false)
        followRedirects(false)
    })

    override suspend fun search(query: String) = execute(DeepSeekGatewayTool.SEARCH, query)

    override suspend fun fetch(url: String) = execute(DeepSeekGatewayTool.FETCH, url)

    private suspend fun execute(tool: DeepSeekGatewayTool, value: String): VercelGatewayResult {
        val key = settings.vercelGatewayApiKey.first()
        if (key.isBlank()) return Failure.NOT_CONFIGURED
        if (key.any { it !in '!'..'~' }) return Failure.AUTHENTICATION
        val call = client.newCall(gatewayRequest(key, tool, value))
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resume(Failure.NETWORK)
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = try {
                        response.use { readResult(it, tool) }
                    } catch (_: IOException) {
                        Failure.NETWORK
                    }
                    continuation.resume(result)
                }
            })
        }
    }

    private fun readResult(response: Response, tool: DeepSeekGatewayTool): VercelGatewayResult {
        if (!response.isSuccessful) return gatewayHttpFailure(response.code)
        val source = response.body.source()
        if (source.request(MAX_RESPONSE_BYTES + 1)) return Failure.INVALID_RESPONSE
        return parseGatewayResponse(source.readUtf8(), tool)
    }

    private companion object {
        const val MAX_RESPONSE_BYTES = 512L * 1024
    }
}
