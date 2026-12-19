package com.mine.mio.core.workenv.android

import com.mine.mio.core.model.AndroidPrivilegeStatus
import com.mine.mio.core.model.AndroidPrivilegeTier
import com.mine.mio.core.workenv.env.HostPrivilegeGateway
import com.mine.mio.core.workenv.filecore.WorkEnvFileException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class AndroidPrivilegedFileBridgeTest {

    @Test
    fun `normalizeProtectedPath collapses slashes dot and parent segments`() {
        assertEquals("/", AndroidPrivilegedFileBridge.normalizeProtectedPath(""))
        assertEquals("/", AndroidPrivilegedFileBridge.normalizeProtectedPath("///"))
        assertEquals("/", AndroidPrivilegedFileBridge.normalizeProtectedPath("/system/.."))
        assertEquals("/system", AndroidPrivilegedFileBridge.normalizeProtectedPath("//system"))
        assertEquals("/system", AndroidPrivilegedFileBridge.normalizeProtectedPath("/system/."))
        assertEquals("/system", AndroidPrivilegedFileBridge.normalizeProtectedPath("/system/app/.."))
        assertEquals("/data/data", AndroidPrivilegedFileBridge.normalizeProtectedPath("/data/./data/"))
        assertEquals("/storage/emulated/0", AndroidPrivilegedFileBridge.normalizeProtectedPath("/storage/emulated/0/foo/.."))
        assertEquals("/data/local/tmp/mio", AndroidPrivilegedFileBridge.normalizeProtectedPath("/data/local/tmp/a/../mio/"))
    }

    @Test
    fun `delete blocks protected roots even with traversal or duplicate slashes`() {
        val bridge = AndroidPrivilegedFileBridge(
            privilegeGateway = object : HostPrivilegeGateway {
                override fun configuredTier() = AndroidPrivilegeTier.STANDARD
                override fun defaultShellTrack() = AndroidPrivilegeTier.STANDARD
                override fun effectiveTier() = AndroidPrivilegeTier.STANDARD
                override fun isAdbReady() = false
                override fun isRootReady() = false
                override fun currentStatus() = AndroidPrivilegeStatus()
            },
            rootBackend = RootShellBackend(),
        )
        val dangerous = listOf(
            "/",
            "//system",
            "/system/.",
            "/system/app/..",
            "/data/./",
            "/data/data/sub/..",
            "/storage/emulated/0/Download/..",
        )
        for (path in dangerous) {
            assertThrows(
                WorkEnvFileException::class.java,
                { bridge.delete(path) },
                "expected protected root block for $path",
            )
        }
    }
}
