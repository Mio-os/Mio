package com.mine.mio.feature.settings

import com.mine.mio.core.domain.remote.ActiveServerState
import com.mine.mio.core.domain.remote.RemoteServerNode

data class ServerNodeEditorState(
    val editingId: String? = null,
    val name: String = "",
    val baseUrl: String = "",
    val token: String = "",
    val hasExistingToken: Boolean = false,
    val testing: Boolean = false,
    val probeMessage: String? = null,
    val errorMessage: String? = null,
)

data class ServerNodesUiState(
    val activeState: ActiveServerState = ActiveServerState(),
    val nodes: List<RemoteServerNode> = emptyList(),
    val switchingNodeId: String? = null,
    val bannerMessage: String? = null,
    val editor: ServerNodeEditorState? = null,
)
