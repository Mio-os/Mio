package com.mine.mio.server

import com.mine.mio.core.model.AndroidPrivilegeStatus
import com.mine.mio.core.model.AndroidPrivilegeTier
import com.mine.mio.core.container.ContainerEngine
import com.mine.mio.core.container.env.HostPrivilegeGateway
import com.mine.mio.core.container.env.HostStorageGateway
import com.mine.mio.core.container.env.PlatformContainerProfile
import com.mine.mio.core.container.probe.CapabilityProbe
import com.mine.mio.core.container.runtime.RootfsDoctor
import com.mine.mio.core.container.runtime.RootfsMeta
import com.mine.mio.core.container.runtime.RootfsMetaIo
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class AndroidProotSandboxResolverTest {

    private class MutablePrivilegeGateway(
        var configured: AndroidPrivilegeTier = AndroidPrivilegeTier.STANDARD,
        var defaultTrack: AndroidPrivilegeTier = AndroidPrivilegeTier.STANDARD,
        var effective: AndroidPrivilegeTier = AndroidPrivilegeTier.STANDARD,
    ) : HostPrivilegeGateway {
        override fun configuredTier(): AndroidPrivilegeTier = configured
        override fun defaultShellTrack(): AndroidPrivilegeTier = defaultTrack
        override fun effectiveTier(): AndroidPrivilegeTier = effective
        override fun isAdbReady(): Boolean = effective.atLeast(AndroidPrivilegeTier.ADB)
        override fun isRootReady(): Boolean = effective == AndroidPrivilegeTier.ROOT
        override fun currentStatus(): AndroidPrivilegeStatus = AndroidPrivilegeStatus(
            configuredTier = configured,
            defaultShellTrack = defaultTrack,
            effectiveTier = effective,
            adbReady = isAdbReady(),
            rootAvailable = isRootReady(),
        )
    }

    private fun createEngine(
        baseDir: File,
        nativeLibDir: File,
        sharedDir: File,
        defaultMioDir: File,
        grantedProvider: () -> Boolean,
        gateway: HostPrivilegeGateway,
    ): ContainerEngine = ContainerEngine(
        baseDir = baseDir,
        nativeLibraryDir = nativeLibDir,
        abiProvider = { "arm64-v8a" },
        storageGateway = object : HostStorageGateway {
            override fun isHostAccessGranted(): Boolean = grantedProvider()
            override fun defaultSharedRoot(): File = sharedDir
            override fun deniedReason(): String = "未授予「所有文件访问」权限"
        },
        privilegeGateway = gateway,
        platformProfile = PlatformContainerProfile.android(abi = "arm64-v8a"),
        defaultWorkingDirProvider = { if (grantedProvider()) defaultMioDir else null },
    )

    @Test
    fun `defaultShellTrack clamps against effectiveTier when Shizuku or su is offline`(@TempDir dir: File) {
        val shared = File(dir, "shared").apply { mkdirs() }
        val gw = MutablePrivilegeGateway(
            configured = AndroidPrivilegeTier.ADB,
            defaultTrack = AndroidPrivilegeTier.ADB,
            effective = AndroidPrivilegeTier.STANDARD, // Shizuku 未启动或离线
        )
        val engine = createEngine(
            baseDir = File(dir, "containers"),
            nativeLibDir = File(dir, "libs").apply { mkdirs() },
            sharedDir = shared,
            defaultMioDir = File(shared, "Mio"),
            grantedProvider = { true },
            gateway = gw,
        )

        // Critical #4: effectiveTier=STANDARD 时不得返回 "adb"，避免普通 shell 直接炸掉
        assertNull(AndroidProotSandboxResolver.defaultShellTrack(engine))
        assertEquals("standard", AndroidProotSandboxResolver.containerEnvStatus(engine, dir).privilegeTier)

        // Shizuku 上线后实时恢复 "adb"
        gw.effective = AndroidPrivilegeTier.ADB
        assertEquals("adb", AndroidProotSandboxResolver.defaultShellTrack(engine))
        assertEquals("adb", AndroidProotSandboxResolver.containerEnvStatus(engine, dir).privilegeTier)

        // Root 档默认轨且 Root 有效 -> "root"；仅 ADB 有效 -> 钳到 "adb"
        gw.configured = AndroidPrivilegeTier.ROOT
        gw.defaultTrack = AndroidPrivilegeTier.ROOT
        assertEquals("adb", AndroidProotSandboxResolver.defaultShellTrack(engine))
        gw.effective = AndroidPrivilegeTier.ROOT
        assertEquals("root", AndroidProotSandboxResolver.defaultShellTrack(engine))
        assertEquals("root", AndroidProotSandboxResolver.containerEnvStatus(engine, dir).privilegeTier)
    }

    @Test
    fun `containerEnvStatus and allowedHostRoots flip live without side-effect mkdirs`(@TempDir dir: File) {
        val shared = File(dir, "shared").apply { mkdirs() }
        val mioDefault = File(shared, "Mio") // 故意不提前创建，验证只读探测不副作用建目录
        var allFilesGranted = false
        val engine = createEngine(
            baseDir = File(dir, "containers"),
            nativeLibDir = File(dir, "libs").apply { mkdirs() },
            sharedDir = shared,
            defaultMioDir = mioDefault,
            grantedProvider = { allFilesGranted },
            gateway = MutablePrivilegeGateway(),
        )
        val delegate = AndroidProotSandboxResolver.createHostFsDelegate(engine)

        // 未授权时
        val before = AndroidProotSandboxResolver.containerEnvStatus(engine, dir)
        assertFalse(before.allFilesGranted)
        assertNull(before.sharedStorageRoot)
        assertEquals(emptyList<String>(), delegate.allowedHostRoots())
        assertFalse(mioDefault.exists(), "read-only probe must not mkdirs Mio")

        // 运行期授权后立即可见，且依然零副作用
        allFilesGranted = true
        val after = AndroidProotSandboxResolver.containerEnvStatus(engine, dir)
        assertTrue(after.allFilesGranted)
        assertEquals(shared.canonicalPath, after.sharedStorageRoot)
        assertEquals(listOf(shared.canonicalPath), delegate.allowedHostRoots())
        assertFalse(mioDefault.exists(), "read-only probe must still not mkdirs Mio")
    }

    @Test
    fun `containerCapabilities requires both executable proot binaries and installed rootfs`(@TempDir dir: File) {
        val shared = File(dir, "shared").apply { mkdirs() }
        val nativeLibs = File(dir, "libs").apply { mkdirs() }
        val engine = createEngine(
            baseDir = File(dir, "containers"),
            nativeLibDir = nativeLibs,
            sharedDir = shared,
            defaultMioDir = File(shared, "Mio"),
            grantedProvider = { false },
            gateway = MutablePrivilegeGateway(),
        )

        // 仅有孤立 rootfs/bin/sh 且无 proot 二进制时不得假阳性上报 linux_container.proot
        File(dir, "orphan_container/rootfs/bin/sh").apply {
            parentFile?.mkdirs()
            writeText("sh")
        }
        assertEquals(emptyList<String>(), AndroidProotSandboxResolver.containerCapabilities(engine, dir))

        // 装好标准拍平容器 rootfs（<filesDir>/containers/c-1/rootfs）但缺少 proot 二进制时仍为不可用
        val envDir = File(engine.store.containersDir(), "c-1").apply { mkdirs() }
        assertEquals(File(dir, "containers/c-1").canonicalFile, envDir.canonicalFile)
        assertFalse(File(dir, "containers/envs").exists())
        val rootTree = RootfsDoctor.envRootTree(envDir)
        File(rootTree, "bin/sh").apply {
            parentFile?.mkdirs()
            writeText("sh")
        }
        File(rootTree, "etc").mkdirs()
        RootfsMetaIo.writeAtomic(
            RootfsDoctor.envMetaFile(envDir),
            RootfsMeta(imageId = "alpine", version = "3.24.4", abi = "aarch64", installedAt = 1L),
        )
        assertEquals(emptyList<String>(), AndroidProotSandboxResolver.containerCapabilities(engine, dir))
        assertEquals(
            File(dir, "containers/c-1/rootfs").canonicalPath,
            File(requireNotNull(AndroidProotSandboxResolver.resolveContainerRootfsDir(engine, "c-1"))).canonicalPath,
        )

        // 两件 proot 二进制就位且可执行后才上报 linux_container.proot
        listOf(CapabilityProbe.PROOT_EXEC_TOOL, CapabilityProbe.PROOT_LOADER_TOOL).forEach { tool ->
            File(nativeLibs, "lib$tool.so").apply {
                writeText("bin")
                setExecutable(true)
            }
        }
        assertEquals(listOf("linux_container.proot"), AndroidProotSandboxResolver.containerCapabilities(engine, dir))
        assertTrue(AndroidProotSandboxResolver.containerEnvStatus(engine, dir).prootReady)
    }
}
