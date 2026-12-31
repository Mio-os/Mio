package com.mine.mio.feature.settings

import com.mine.mio.core.domain.remote.ActiveServerState
import com.mine.mio.core.domain.remote.LocalNodeServerState
import com.mine.mio.core.domain.remote.RemoteServerNode

data class ServerNodeEditorState(
    val editingId: String? = null,
    val name: String = "",
    val baseUrl: String = "",
    val token: String = "",
    val hasExistingToken: Boolean = false,
    val testing: Boolean = false,
    val saving: Boolean = false,
    val probeMessage: String? = null,
    val errorMessage: String? = null,
)

data class LocalServerPortEditorState(
    val portText: String = "",
    val errorMessage: String? = null,
)

data class ServerNodesUiState(
    val loaded: Boolean = true,
    val activeState: ActiveServerState = ActiveServerState(),
    val localServer: LocalNodeServerState = LocalNodeServerState(),
    val localServerBusy: Boolean = false,
    val nodes: List<RemoteServerNode> = emptyList(),
    val switchingNodeId: String? = null,
    val bannerMessage: String? = null,
    val editor: ServerNodeEditorState? = null,
    val portEditor: LocalServerPortEditorState? = null,
)
