package com.mine.mio.core.container.runtime

import com.mine.mio.core.model.ContainerRuntimeStatus
import com.mine.mio.core.container.store.ContainerStore
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

// ContainerRuntimeRepositoryImpl 契约测试：状态现取、未装 imageInfo = null、卸载异常收敛为可读文本。
class ContainerRuntimeRepositoryImplTest {

    @TempDir
    lateinit var dir: File

    private fun repo(): ContainerRuntimeRepositoryImpl {
        val store = ContainerStore(dir)
        return ContainerRuntimeRepositoryImpl(
            RootfsInstaller(
                store = store,
                abiProvider = { "arm64-v8a" },
                downloader = object : RootfsDownloader {
                    override fun download(
                        url: String,
                        dest: File,
                        onProgress: (Long) -> Unit,
                        isActive: () -> Boolean,
                    ): String = throw IllegalStateException("装配抖了")
                },
            ),
        )
    }

    @Test
    fun `新工作区状态为未安装且无容器信息`() = runBlocking {
        val envId = ContainerStore(dir).create("测试区").id
        val repository = repo()
        assertEquals(ContainerRuntimeStatus.NotInstalled, repository.statusOf(envId))
        assertNull(repository.imageInfo(envId))
    }

    @Test
    fun `容器路径指向该工作环境独立 rootfs 且为绝对路径`() {
        val envId = ContainerStore(dir).create("测试环境").id
        val path = repo().containerPath(envId)
        assertTrue(File(path).isAbsolute, "必须是绝对路径（真机从手机根目录起写）: $path")
        val normalized = path.replace('\\', '/')
        assertTrue(normalized.endsWith("/$envId/rootfs"), "实测: $path")
        assertFalse(normalized.contains("/envs/"), "禁止旧 envs/ 嵌套路径: $path")
    }

    @Test
    fun `卸载未装容器为空操作`() = runBlocking {
        val envId = ContainerStore(dir).create("测试环境").id
        // 未装时卸载是空操作（目录不存在 = 成功），不产生错误文本
        assertNull(repo().uninstall(envId))
        assertNotNull(repo().uninstall("no-such-env"))
    }
}
