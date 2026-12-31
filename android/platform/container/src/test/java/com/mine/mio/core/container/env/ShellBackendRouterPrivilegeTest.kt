package com.mine.mio.core.container.env

import com.mine.mio.core.model.AndroidPrivilegeStatus
import com.mine.mio.core.model.AndroidPrivilegeTier
import com.mine.mio.core.container.filecore.ContainerFileException
import com.mine.mio.core.container.runtime.ShellResult
import com.mine.mio.core.container.runtime.ContainerShellException
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

class ShellBackendRouterPrivilegeTest {

    private class FakeBackend(
        override val id: String,
        override val shellDisplayName: String,
        private val ready: Boolean = true,
    ) : ShellBackend {
        override val supportsContainer: Boolean = false
        var lastCommand: String? = null
        override fun isAvailable(envId: String): Boolean = ready
        override suspend fun execute(request: ShellExecRequest): ShellResult {
            lastCommand = request.command
            return ShellResult(
                exit = 0,
                output = "ok:$id:${request.command}",
                truncated = false,
                timedOut = false,
                elapsedMs = 1L,
                mode = id,
            )
        }
    }

    private class FakeGateway(
        var configured: AndroidPrivilegeTier = AndroidPrivilegeTier.STANDARD,
        var defaultTrack: AndroidPrivilegeTier = AndroidPrivilegeTier.STANDARD,
        var adbReady: Boolean = true,
        var rootReady: Boolean = true,
    ) : HostPrivilegeGateway {
        override fun configuredTier(): AndroidPrivilegeTier = configured
        override fun defaultShellTrack(): AndroidPrivilegeTier = defaultTrack
        override fun effectiveTier(): AndroidPrivilegeTier = when {
            configured == AndroidPrivilegeTier.ROOT && rootReady -> AndroidPrivilegeTier.ROOT
            configured.atLeast(AndroidPrivilegeTier.ADB) && adbReady -> AndroidPrivilegeTier.ADB
            else -> AndroidPrivilegeTier.STANDARD
        }
        override fun isAdbReady(): Boolean = configured.atLeast(AndroidPrivilegeTier.ADB) && adbReady
        override fun isRootReady(): Boolean = configured.atLeast(AndroidPrivilegeTier.ROOT) && rootReady
        override fun currentStatus(): AndroidPrivilegeStatus = AndroidPrivilegeStatus(
            configuredTier = configured,
            defaultShellTrack = defaultTrack,
            effectiveTier = effectiveTier(),
            adbReady = adbReady,
            rootAvailable = rootReady,
        )
    }

    private fun request(command: String, target: ShellTarget) = ShellExecRequest(
        envId = "",
        command = command,
        cwd = "/tmp",
        cwdFile = null,
        timeoutMs = 5_000L,
        workspaceDir = File("."),
        externalDir = null,
        skillsDir = null,
        target = target,
    )

    @Test
    fun `RootCommandGuard 拦毁机命令且放行正常系统运维`() {
        assertNotNull(RootCommandGuard.blockReason("rm -rf /"))
        assertNotNull(RootCommandGuard.blockReason("rm -rf /system"))
        assertNotNull(RootCommandGuard.blockReason("rm -rf /data/*"))
        assertNotNull(RootCommandGuard.blockReason("dd if=/dev/zero of=/dev/block/sda bs=1m"))
        assertNotNull(RootCommandGuard.blockReason("mkfs.ext4 /dev/block/mmcblk0p1"))
        assertNotNull(RootCommandGuard.blockReason("echo 1 > /dev/block/sda1"))

        assertNull(RootCommandGuard.blockReason("id"))
        assertNull(RootCommandGuard.blockReason("rm -rf /data/local/tmp/mio_test"))
        assertNull(RootCommandGuard.blockReason("pm list packages"))
        assertNull(RootCommandGuard.blockReason("dumpsys window windows"))
        assertNull(RootCommandGuard.blockReason("cat /proc/meminfo"))
    }

    @Test
    fun `STANDARD 档拦截显式 adb 与 root 请求，auto 走 native`() = runBlocking {
        val native = FakeBackend("native", "Android sh")
        val adb = FakeBackend("adb", "Shizuku ADB")
        val root = FakeBackend("root", "Root (Magisk)")
        val gateway = FakeGateway(configured = AndroidPrivilegeTier.STANDARD)
        val router = ShellBackendRouter(native, null, adb, root, privilegeGateway = gateway)

        assertEquals(ShellTarget.NATIVE, router.resolveEffectiveTarget("", ShellTarget.AUTO))
        assertEquals("ok:native:id", router.execute(request("id", ShellTarget.AUTO)).output)
        assertEquals(listOf("auto", "native"), router.supportedTargetWires())
        val targetsDesc = router.describeTargets("")
        assertTrue(!targetsDesc.contains("adb=") && !targetsDesc.contains("root=") && !targetsDesc.contains("未开启特权开关"), targetsDesc)
        val adbErr = assertThrows(ContainerShellException::class.java) {
            runBlocking { router.execute(request("id", ShellTarget.ADB)) }
        }
        assertTrue(adbErr.message.orEmpty().contains("设置 → 权限"), adbErr.message)
        assertTrue(adbErr.message.orEmpty().contains("target=native"), adbErr.message)
        val rootErr = assertThrows(ContainerShellException::class.java) {
            runBlocking { router.execute(request("id", ShellTarget.ROOT)) }
        }
        assertTrue(rootErr.message.orEmpty().contains("设置 → 权限"), rootErr.message)
        assertTrue(rootErr.message.orEmpty().contains("target=native"), rootErr.message)
    }

    @Test
    fun `用户将全局默认执行轨设为 ADB 或 ROOT 时 auto 自动路由且受 configuredTier 钳制`() = runBlocking {
        val native = FakeBackend("native", "Android sh")
        val adb = FakeBackend("adb", "Shizuku ADB")
        val root = FakeBackend("root", "Root (Magisk)")
        val gateway = FakeGateway(
            configured = AndroidPrivilegeTier.ADB,
            defaultTrack = AndroidPrivilegeTier.ROOT, // 超出 configured，应被钳到 ADB
        )
        val router = ShellBackendRouter(native, null, adb, root, privilegeGateway = gateway)

        assertEquals(ShellTarget.ADB, router.resolveEffectiveTarget("", ShellTarget.AUTO))
        assertEquals("ok:adb:id", router.execute(request("id", ShellTarget.AUTO)).output)
        assertTrue(router.approvalLabel(ShellTarget.AUTO).contains("uid=2000"))

        gateway.configured = AndroidPrivilegeTier.ROOT
        gateway.defaultTrack = AndroidPrivilegeTier.ROOT
        assertEquals(ShellTarget.ROOT, router.resolveEffectiveTarget("", ShellTarget.AUTO))
        assertEquals("ok:root:id", router.execute(request("id", ShellTarget.AUTO)).output)
        assertTrue(router.approvalLabel(ShellTarget.AUTO).contains("uid=0"))
        assertTrue(router.describeTargets("").contains("root=Root (Magisk)（默认，uid=0）"))

        // auto 落到 ROOT 时同样受防变砖护栏约束
        assertThrows(ContainerShellException::class.java) {
            runBlocking { router.execute(request("rm -rf /", ShellTarget.AUTO)) }
        }
    }

    @Test
    fun `T1-I7 null gateway fails closed and offline adb is hidden from supportedTargetWires`() {
        val native = FakeBackend("native", "Android sh")
        val adb = FakeBackend("adb", "Shizuku ADB")
        val root = FakeBackend("root", "Root (Magisk)")

        val nullGwRouter = ShellBackendRouter(native, null, adb, root, privilegeGateway = null)
        assertEquals(listOf("auto", "native"), nullGwRouter.supportedTargetWires())
        assertThrows(ContainerShellException::class.java) {
            runBlocking { nullGwRouter.execute(request("id", ShellTarget.ADB)) }
        }

        val offlineGw = FakeGateway(
            configured = AndroidPrivilegeTier.ADB,
            defaultTrack = AndroidPrivilegeTier.ADB,
            adbReady = false,
            rootReady = false,
        )
        val offlineRouter = ShellBackendRouter(native, null, adb, root, privilegeGateway = offlineGw)
        assertEquals(listOf("auto", "native"), offlineRouter.supportedTargetWires())
    }

    @Test
    fun `T1-C6 PrivilegedFileOps moveAcrossRoots rejects self-containment and never overwrites existing target`() {
        val tmp = java.nio.file.Files.createTempDirectory("mio-t1c6").toFile()
        try {
            val shared = File(tmp, "shared").apply { mkdirs() }
            val parentDir = File(shared, "Projects").apply { mkdirs() }
            val childWs = File(parentDir, "MyApp").apply { mkdirs() }
            val existingFile = File(childWs, "keep.txt").apply { writeText("keep") }
            val srcFile = File(shared, "src.txt").apply { writeText("new") }

            // Cannot move parent into its own descendant root
            assertThrows(ContainerFileException::class.java) {
                PrivilegedFileOps.moveAcrossRoots(shared, "Projects", childWs, "nested_projects", null)
            }
            // Cannot overwrite existing target
            assertThrows(ContainerFileException::class.java) {
                PrivilegedFileOps.moveAcrossRoots(shared, "src.txt", childWs, "keep.txt", null)
            }
            assertEquals("keep", existingFile.readText())
            assertTrue(srcFile.isFile)
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun `T1-I8 AndroidContainerBehavior STANDARD tier does not grant allowHostDirect via HOST_DIRECT meta`() {
        val tmp = java.nio.file.Files.createTempDirectory("mio-t1i8").toFile()
        try {
            val behavior = PlatformContainerProfile.android("arm64-v8a").behavior
            val res = behavior.resolveHostRoots(
                HostRootsContext(
                    defaultKind = com.mine.mio.core.container.env.ContainerAccessMode.HOST_SANDBOX,
                    hostAccessGranted = false,
                    readableSharedRoot = null,
                    rawSharedRoot = File(tmp, "shared"),
                    privateDefaultDir = File(tmp, "priv").apply { mkdirs() },
                    deniedReason = "未授权",
                    privilegeGateway = FakeGateway(configured = AndroidPrivilegeTier.STANDARD),
                    requestedMetaKind = com.mine.mio.core.container.env.ContainerAccessMode.HOST_DIRECT,
                ),
            )
            assertEquals(false, res.allowDirect)
        } finally {
            tmp.deleteRecursively()
        }
    }
}
