package com.mine.mio.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

// 容器运行时契约默认值单测：钉死能力档案与 ContainerRuntimeStatus 五态契约
class ContainerContractTest {

    @Test
    fun `旧构造形态不写容器扩展字段_能力档案取保守默认`() {
        val capability = ContainerCapability(
            abi = "arm64-v8a", ripgrep = true, toybox = true,
        )
        assertFalse(capability.proot, "proot 默认必须 false——未探测/缺席一律按不可用，工具层给可读错误")
        assertEquals("", capability.rootfsStatus, "rootfsStatus 默认空串 = 未安装摘要，UI 灰显行不炸")
        assertEquals("arm64-v8a", capability.abi)
        assertEquals(true, capability.ripgrep)
        assertEquals("", capability.detail)
    }

    @Test
    fun `RootfsImageInfo 三非核心字段有默认_注册表 meta 缺腿可构造`() {
        val info = RootfsImageInfo(
            imageId = "alpine-3.24.2-aarch64", displayName = "Alpine", version = "3.24.2", abi = "aarch64",
        )
        assertEquals("", info.sha256)
        assertEquals(0L, info.sizeBytes)
        assertEquals(0L, info.installedAt)
    }

    @Test
    fun `ContainerRuntimeStatus 五态构造与数据相等`() {
        assertEquals(ContainerRuntimeStatus.NotInstalled, ContainerRuntimeStatus.NotInstalled)
        assertEquals(ContainerRuntimeStatus.Downloading(42), ContainerRuntimeStatus.Downloading(42))
        assertEquals(ContainerRuntimeStatus.Extracting(7), ContainerRuntimeStatus.Extracting(7))
        val image = RootfsImageInfo("id", "Alpine", "3.24.2", "aarch64")
        assertEquals(ContainerRuntimeStatus.Installed(image), ContainerRuntimeStatus.Installed(image.copy()))
        assertEquals(ContainerRuntimeStatus.Broken("镜像 meta 缺失"), ContainerRuntimeStatus.Broken("镜像 meta 缺失"))
    }
}
