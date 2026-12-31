package com.mine.mio.core.model

import kotlinx.serialization.Serializable

// 工作区（侧边栏主角）：绑定宿主机真实目录路径，承载该工作区下的会话与工作区记忆；
// 与「Linux 容器（Container / 容器工具链）」完全解耦——删除工作区绝不删除磁盘目录与任何容器。
@Serializable
data class Workspace(
    val id: String,
    val name: String,
    val path: String,
    val avatar: String = "",
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
)
