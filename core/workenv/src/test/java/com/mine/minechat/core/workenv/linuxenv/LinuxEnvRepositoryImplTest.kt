package com.mine.minechat.core.workenv.linuxenv

import com.mine.minechat.core.model.LinuxEnvStatus
import com.mine.minechat.core.workenv.store.WorkEnvStore
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/**
 * [LinuxEnvRepositoryImpl] 契约 3 例（M4 容器归工作区）：
 * 状态按 envId 现取 / 未装时 imageInfo = null / 卸载异常收敛为可读文本（不穿到 VM 杀进程），
 * 与模块铁律 §5「失败态可读文本，绝不抛异常」对齐。
 */
class LinuxEnvRepositoryImplTest {

    @TempDir
    lateinit var dir: File

    private fun repo(): LinuxEnvRepositoryImpl {
        val store = WorkEnvStore(dir)
        return LinuxEnvRepositoryImpl(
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
        val envId = WorkEnvStore(dir).create("测试区").id
        val repository = repo()
        assertEquals(LinuxEnvStatus.NotInstalled, repository.statusOf(envId))
        assertNull(repository.imageInfo(envId))
    }

    @Test
    fun `容器路径指向本区 rootfs 且为绝对路径`() {
        val envId = WorkEnvStore(dir).create("测试区").id
        val path = repo().containerPath(envId)
        assertTrue(File(path).isAbsolute, "必须是绝对路径（真机从手机根目录起写）: $path")
        assertTrue(path.replace('\\', '/').endsWith("/envs/$envId/rootfs"), "实测: $path")
    }

    @Test
    fun `卸载_未装为空操作_不存在区为可读错误`() = runBlocking {
        val envId = WorkEnvStore(dir).create("测试区").id
        // 未装时卸载是空操作（目录不存在 = 成功），不产生错误文本
        assertNull(repo().uninstall(envId))
        // 不存在的区 = 可读错误而非异常
        assertNotNull(repo().uninstall("ghost-env"))
    }
}
