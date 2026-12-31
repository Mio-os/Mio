package com.mine.mio.core.domain.remote

import java.util.concurrent.CopyOnWriteArrayList

/**
 * 进程级节点缓存句柄协调器（`NodeCacheScope` 跨模块收口口）：
 * - 任何非内容寻址的进程内缓存（头像缓存、A2UI 宿主表、文档拥有者表、节点 SP 等）向此注册；
 * - 节点热切换时由 `BackendRouter` 统一触发 [notifyNodeSwitched] 清理旧句柄内存态（不删旧节点磁盘）；
 * - 远端节点删除时统一触发 [notifyNodeDeleted] 级联清理磁盘与 SP，消除散落手清与跨模块耦合。
 */
class NodeCacheRegistry {
    private val switchListeners = CopyOnWriteArrayList<(previousNodeId: String, nextNodeId: String) -> Unit>()
    private val deleteListeners = CopyOnWriteArrayList<(deletedNodeId: String) -> Unit>()

    fun registerOnSwitch(listener: (previousNodeId: String, nextNodeId: String) -> Unit): AutoCloseable {
        switchListeners.add(listener)
        return AutoCloseable { switchListeners.remove(listener) }
    }

    fun registerOnDelete(listener: (deletedNodeId: String) -> Unit): AutoCloseable {
        deleteListeners.add(listener)
        return AutoCloseable { deleteListeners.remove(listener) }
    }

    fun notifyNodeSwitched(previousNodeId: String, nextNodeId: String) {
        val prev = NodeStorageLayout.normalizeNodeId(previousNodeId)
        val next = NodeStorageLayout.normalizeNodeId(nextNodeId)
        if (prev == next) return
        for (listener in switchListeners) {
            runCatching { listener(prev, next) }
        }
    }

    fun notifyNodeDeleted(deletedNodeId: String) {
        val normalized = NodeStorageLayout.normalizeNodeId(deletedNodeId)
        if (normalized == LOCAL_SERVER_NODE_ID) return
        for (listener in deleteListeners) {
            runCatching { listener(normalized) }
        }
    }
}
