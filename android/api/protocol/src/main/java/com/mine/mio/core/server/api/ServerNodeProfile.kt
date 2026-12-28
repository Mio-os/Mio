package com.mine.mio.core.server.api

import kotlinx.serialization.Serializable

const val LOCAL_NODE_ID = "local"

@Serializable
data class ServerNodeProfile(
    val id: String,
    val name: String,
    val baseUrl: String,
    val token: String = "",
    val lastNodeId: String = "",
    val lastOsName: String = "",
    val lastCapabilities: Set<String> = emptySet(),
) {
    val isLocal: Boolean get() = id == LOCAL_NODE_ID

    fun normalizedBaseUrl(): String = baseUrl.trim().trimEnd('/')
}
