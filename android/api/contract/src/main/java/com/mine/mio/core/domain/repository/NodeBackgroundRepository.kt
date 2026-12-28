package com.mine.mio.core.domain.repository

import com.mine.mio.core.model.NodeBackground
import com.mine.mio.core.model.NodeBackgroundSlot
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

// 节点级云端背景配置与横/竖双槽壁纸读写端口（按当前所连 Server 节点热切换）
interface NodeBackgroundRepository {
    val nodeBackground: Flow<NodeBackground>
        get() = flowOf(NodeBackground())

    fun nodeBackgroundSnapshot(): NodeBackground = NodeBackground()

    suspend fun updateNodeBackground(
        mode: String? = null,
        solidColor: String? = null,
        gradientId: String? = null,
        imageOpacity: Float? = null,
        showOnLockScreen: Boolean? = null,
    ) = Unit

    suspend fun uploadNodeBackgroundImage(slot: NodeBackgroundSlot, localFilePath: String) = Unit

    suspend fun deleteNodeBackgroundImage(slot: NodeBackgroundSlot) = Unit
}

object NoopNodeBackgroundRepository : NodeBackgroundRepository
