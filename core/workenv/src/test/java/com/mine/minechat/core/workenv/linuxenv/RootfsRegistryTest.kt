package com.mine.minechat.core.workenv.linuxenv

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * [RootfsRegistry] 5 例：ABI 映射一正两反（2026-10-05 ABI 收敛：只登记 aarch64）/
 * 四源 failover 顺序（dl-cdn 主源、tuna 末位）/ 校验字段形态（sha256 全串 64 位小写十六进制、
 * imageId 构造式）。常量钉死口径 = M2方案 §2.3。
 */
class RootfsRegistryTest {

    @Test
    fun `arm64-v8a 映射 aarch64 镜像`() {
        val spec = RootfsRegistry.specFor("arm64-v8a")
        assertTrue(spec != null)
        assertEquals("aarch64", spec!!.abi)
        assertTrue(spec.imageId.endsWith("-aarch64"))
    }

    @Test
    fun `x86_64 不再登记返回 null`() {
        // 2026-10-05 ABI 收敛：x86_64 在原生 Android 真机已绝迹，注册表只留 aarch64
        assertNull(RootfsRegistry.specFor("x86_64"))
        assertTrue(RootfsRegistry.specs.none { it.abi == "x86_64" })
    }

    @Test
    fun `未注册 ABI 返回 null`() {
        assertNull(RootfsRegistry.specFor("armeabi-v7a"))
        assertNull(RootfsRegistry.specFor("x86"))
        assertNull(RootfsRegistry.specFor(""))
    }

    @Test
    fun `四源按 failover 顺序_dl-cdn 主源 tuna 末位`() {
        RootfsRegistry.specs.forEach { spec ->
            assertEquals(4, spec.urls.size, "${spec.imageId} 源数应为 4")
            assertTrue(spec.urls[0].startsWith("https://dl-cdn.alpinelinux.org/"))
            assertTrue(spec.urls[1].startsWith("https://mirrors.aliyun.com/"))
            assertTrue(spec.urls[2].startsWith("https://mirrors.ustc.edu.cn/"))
            assertTrue(spec.urls[3].startsWith("https://mirrors.tuna.tsinghua.edu.cn/"))
            spec.urls.forEach { url ->
                assertTrue(url.endsWith("alpine-minirootfs-${spec.version}-${spec.abi}.tar.gz"), url)
            }
        }
    }

    @Test
    fun `校验字段形态合规`() {
        val sha256Pattern = Regex("^[0-9a-f]{64}$")
        val versionPattern = Regex("^\\d+\\.\\d+\\.\\d+$")
        RootfsRegistry.specs.forEach { spec ->
            assertTrue(sha256Pattern.matches(spec.sha256), spec.sha256)
            assertTrue(versionPattern.matches(spec.version), spec.version)
            assertTrue(spec.sizeBytes > 3_000_000L, "minirootfs 不应小于 3MB: ${spec.sizeBytes}")
            assertEquals("alpine-${spec.version}-${spec.abi}", spec.imageId)
            assertTrue(spec.displayName.contains(spec.version))
        }
    }
}
