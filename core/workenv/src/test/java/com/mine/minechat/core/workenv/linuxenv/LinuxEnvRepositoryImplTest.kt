package com.mine.minechat.core.workenv.linuxenv

import com.mine.minechat.core.model.AddContainerResult
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/**
 * [LinuxEnvRepositoryImpl] 异常收敛 2 例（2026-10-23 真机崩溃回归）：
 * 登记/装配链路抛任何意外都**收敛成可读文本**（VM 无 try/catch ⇒ 穿出去就是杀进程），
 * 与模块铁律 §5「失败态可读文本，绝不抛异常」对齐。
 */
class LinuxEnvRepositoryImplTest {

    @TempDir
    lateinit var dir: File

    private val officialUrl = RootfsRegistry.specs.first().urls.first()

    /** 装配缝抛错（模拟 refresh/真机环境里的意外），其余组件用真件。 */
    private fun repo(
        specById: (String) -> RootfsImageSpec? = { throw IllegalStateException("装配抖了") },
    ): LinuxEnvRepositoryImpl {
        val registry = ContainerRegistry(dir) { "arm64-v8a" }
        val installer = RootfsInstaller(
            baseDir = dir,
            abiProvider = { "arm64-v8a" },
            specById = specById,
            knownIds = { emptyList() },
        )
        return LinuxEnvRepositoryImpl(registry, installer)
    }

    @Test
    fun `添加容器_登记后装配异常_收敛为可读错误不抛`() = runBlocking {
        val result: AddContainerResult = repo().addContainer(officialUrl, "")
        assertNull(result.container, "装配失败不得回半个条目给 UI")
        assertNotNull(result.error, "必须给 snackbar 一句可读错误")
        assertTrue(result.error!!.startsWith("添加容器失败："), "实测: ${result.error}")
        assertTrue(result.error!!.contains("装配抖了"), "错误文本要带原因: ${result.error}")
    }

    @Test
    fun `删除容器_卸载复检异常_收敛为可读错误不抛`() = runBlocking {
        val error = repo().removeContainer("alpine-3.24.2-aarch64")
        assertNotNull(error)
        assertTrue(error!!.startsWith("删除容器失败："), "实测: $error")
    }
}
