package com.mine.minechat.core.browser

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/** Each WebView owns its own routes. Only the sending isolated world can speak for its channel. */
internal class BrowserFrameRelay<Proxy : Any>(
    private val actionPending: (Int) -> Boolean,
    private val send: (Proxy, String) -> Unit,
) {
    private val peers = mutableMapOf<String, Proxy>()

    fun handle(event: String, source: String, proxy: Proxy, message: JsonObject, origin: String): Boolean {
        when (event) {
            "frameOnline" -> peers.putIfAbsent(source, proxy)
            "frameOffline" -> if (peers[source] === proxy) peers.remove(source)
            "frameRelay" -> if (peers[source] === proxy) {
                val destination = message.string("to") ?: return true
                val recipient = peers[destination] ?: return true
                val body = message["body"] as? JsonObject ?: return true
                if (body.string("op") == "request") {
                    val command = body["command"] as? JsonObject ?: return true
                    if (command.string("op") in actionCommands) {
                        val request = (body["requestId"] as? JsonPrimitive)?.intOrNull
                        if (request == null || !actionPending(request)) {
                            deliver(proxy, destination, buildJsonObject {
                                put("op", "result")
                                body["rid"]?.let { put("rid", it) }
                                body["lease"]?.let { put("lease", it) }
                                put("result", buildJsonObject { put("status", "result_unconfirmed") })
                            })
                            return true
                        }
                    }
                }
                val payload = if (body.string("op") == "snapshot") {
                    JsonObject(body + ("origin" to JsonPrimitive(origin)))
                } else body
                deliver(recipient, source, payload)
            }
            else -> return false
        }
        return true
    }

    fun clear() = peers.clear()

    private fun deliver(recipient: Proxy, source: String, body: JsonObject) {
        send(recipient, buildJsonObject {
            put("op", "frameRelay")
            put("from", source)
            put("body", body)
        }.toString())
    }

    private companion object {
        val actionCommands = setOf("act", "measure")
    }
}
