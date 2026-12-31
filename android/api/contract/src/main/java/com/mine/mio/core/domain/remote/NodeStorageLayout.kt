package com.mine.mio.core.domain.remote

import com.mine.mio.core.model.deleteTreeNoFollow
import java.io.File

/**
 * 节点级物理存储单根布局（物理隔离铁律唯一入口）：
 * - 所有按节点落盘的可再生缓存（SWR / 换肤快照 / 远端二进制资产）统一归 `cacheRoot/nodes/<safeNodeId>/`；
 * - 节点视图态持久化文件统一归 `filesRoot/nodes/<safeNodeId>/`，SP 文件名经 [nodePrefsName] 分桶；
 * - 本机节点（`local`）保持既有 SP 文件名，升级零丢失；远端节点独立命名，删除节点一键 [purgeNode] 零残留。
 */
class NodeStorageLayout(
    val cacheRoot: File,
    val filesRoot: File,
) {
    fun nodeCacheDir(nodeId: String): File = File(cacheRoot, "nodes/${safeNodeId(nodeId)}")

    fun nodeFilesDir(nodeId: String): File = File(filesRoot, "nodes/${safeNodeId(nodeId)}")

    fun swrDir(nodeId: String): File = File(nodeCacheDir(nodeId), "swr")

    fun displaySkinDir(nodeId: String): File = File(nodeCacheDir(nodeId), "display_skin")

    fun blobsDir(nodeId: String, kind: String): File = File(nodeCacheDir(nodeId), "blobs/$kind")

    /**
     * 级联清理指定远端节点的全部磁盘缓存与遗留散落目录（严禁对本机节点执行）。
     */
    fun purgeNode(nodeId: String) {
        val normalized = normalizeNodeId(nodeId)
        if (normalized == LOCAL_SERVER_NODE_ID) return
        val safe = safeNodeId(normalized)
        runCatching { deleteTreeNoFollow(nodeCacheDir(normalized)) }
        runCatching { deleteTreeNoFollow(nodeFilesDir(normalized)) }
        for (legacyPrefix in LEGACY_REMOTE_CACHE_DIRS) {
            runCatching { deleteTreeNoFollow(File(cacheRoot, "$legacyPrefix/$safe")) }
        }
    }

    companion object {
        private val UNSAFE_CHARS = Regex("[^a-zA-Z0-9._-]")

        private val LEGACY_REMOTE_CACHE_DIRS = listOf(
            "remote-media",
            "remote-files",
            "remote-workenv",
            "remote-plugin-ui",
            "remote-videos",
            "remote-avatars",
            "remote-assistant-assets",
        )

        fun normalizeNodeId(nodeId: String?): String =
            nodeId?.trim()?.takeIf { it.isNotBlank() } ?: LOCAL_SERVER_NODE_ID

        fun safeNodeId(nodeId: String?): String =
            normalizeNodeId(nodeId).replace(UNSAFE_CHARS, "_")

        /**
         * 节点隔离 SharedPreferences 文件名：
         * 本机节点保留原始基名（零数据迁移损耗），远端节点追加 `_node_<safeId>`。
         */
        fun nodePrefsName(baseName: String, nodeId: String?): String {
            val normalized = normalizeNodeId(nodeId)
            return if (normalized == LOCAL_SERVER_NODE_ID) baseName else "${baseName}_node_${safeNodeId(normalized)}"
        }
    }
}
