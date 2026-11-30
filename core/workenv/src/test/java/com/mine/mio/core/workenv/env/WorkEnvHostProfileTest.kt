package com.mine.mio.core.workenv.env

import com.mine.mio.core.model.WorkEnvKind
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class WorkEnvHostProfileTest {

    @Test
    fun `PlatformWorkEnvProfile forCurrentHost 按真实 JVM 宿主推导默认形态而非写死 Android`() {
        val win = PlatformWorkEnvProfile.forCurrentHost(abi = "amd64", osName = "Windows 11", javaVmName = "OpenJDK 64-Bit Server VM")
        assertEquals("Windows", win.osName)
        assertEquals(WorkEnvKind.HOST_SANDBOX, win.defaultKind)
        assertEquals("cmd.exe", win.nativeShellBinary)

        val linux = PlatformWorkEnvProfile.forCurrentHost(abi = "amd64", osName = "Linux", javaVmName = "OpenJDK 64-Bit Server VM")
        assertEquals("Linux", linux.osName)
        assertEquals(WorkEnvKind.HOST_SANDBOX, linux.defaultKind)
        assertEquals("/bin/sh", linux.nativeShellBinary)

        val android = PlatformWorkEnvProfile.forCurrentHost(abi = "arm64-v8a", osName = "Linux", javaVmName = "Dalvik")
        assertEquals("Android", android.osName)
        assertEquals(WorkEnvKind.ANDROID_PROOT, android.defaultKind)
        assertEquals("/system/bin/sh", android.nativeShellBinary)
    }
}
