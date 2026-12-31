package com.mine.mio.core.domain.repository

import com.mine.mio.core.model.Container
import com.mine.mio.core.model.ContainerExtension
import kotlinx.coroutines.flow.Flow

// Linux 容器仓库：仅管理隔离容器的建/改名/删/扩展配置与容器内目录解析（与宿主机目录浏览彻底解耦）
interface ContainerRepository {
    // 全部容器，createdAt 倒排（新在上）
    val containers: Flow<List<Container>>

    suspend fun getById(id: String): Container?

    // 新建容器（id = UUID；重名不拦——id 才是身份）
    suspend fun create(name: String): Container

    suspend fun rename(id: String, name: String)

    // 递归删 containers/<id>/ 整目录（含容器 rootfs）；不回清会话的绑定列
    suspend fun delete(id: String)

    // 读容器拓展配置（容器不存在 = null）
    suspend fun extension(id: String): ContainerExtension? = null

    // 写容器拓展配置
    suspend fun setExtension(id: String, extension: ContainerExtension) = Unit

    // 校验并规范化指定容器内的逻辑目录，不写容器配置
    suspend fun resolveContainerDirectory(id: String, path: String): String? = null
}
