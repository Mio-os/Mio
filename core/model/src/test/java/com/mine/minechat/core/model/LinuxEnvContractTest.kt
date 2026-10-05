package com.mine.minechat.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/**
 * M2 契约默认值单测（台账 T12 验收）：钉死「默认值加字段/加模型 ⇒ M1 消费方零改动」这条兼容口径。
 * 谁把新字段改成无默认值（旧构造点全炸）或改枚举/状态机名，这里先红。
 */
class LinuxEnvContractTest {

    @Test
    fun `M1 旧构造形态不写 M2 新字段_能力档案取保守默认`() {
        val capability = WorkEnvCapability(
            abi = "arm64-v8a", ripgrep = true, busybox = true, jq = true, toybox = true,
        )
        assertFalse(capability.proot, "proot 默认必须 false——未探测/缺席一律按不可用，工具层给可读错误")
        assertEquals("", capability.rootfsStatus, "rootfsStatus 默认空串 = 未安装摘要，UI 灰显行不炸")
        // M1 字段不受追加影响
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
    fun `LinuxEnvStatus 五态构造与数据相等`() {
        assertEquals(LinuxEnvStatus.NotInstalled, LinuxEnvStatus.NotInstalled)
        assertEquals(LinuxEnvStatus.Downloading(42), LinuxEnvStatus.Downloading(42))
        assertEquals(LinuxEnvStatus.Extracting(7), LinuxEnvStatus.Extracting(7))
        val image = RootfsImageInfo("id", "Alpine", "3.24.2", "aarch64")
        assertEquals(LinuxEnvStatus.Installed(image), LinuxEnvStatus.Installed(image.copy()))
        assertEquals(LinuxEnvStatus.Broken("镜像 meta 缺失"), LinuxEnvStatus.Broken("镜像 meta 缺失"))
    }
}
