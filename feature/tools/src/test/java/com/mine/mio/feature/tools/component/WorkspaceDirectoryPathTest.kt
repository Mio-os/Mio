package com.mine.mio.feature.tools.component

import com.mine.mio.core.designsystem.component.HostDirectoryBreadcrumb
import com.mine.mio.core.designsystem.component.activeHostRootId
import com.mine.mio.core.designsystem.component.filterSwitchableHostRoots
import com.mine.mio.core.designsystem.component.parseHostDirectoryBreadcrumbs
import com.mine.mio.core.model.HostDirectoryRoot
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WorkspaceDirectoryPathTest {

    @Test
    fun `parseHostDirectoryBreadcrumbs splits POSIX and Windows paths accurately`() {
        assertEquals(
            listOf(HostDirectoryBreadcrumb("/", "/")),
            parseHostDirectoryBreadcrumbs("/"),
        )
        assertEquals(
            listOf(
                HostDirectoryBreadcrumb("/", "/"),
                HostDirectoryBreadcrumb("home", "/home"),
                HostDirectoryBreadcrumb("ubuntu", "/home/ubuntu"),
                HostDirectoryBreadcrumb("workspace", "/home/ubuntu/workspace"),
            ),
            parseHostDirectoryBreadcrumbs("/home/ubuntu/workspace"),
        )
        assertEquals(
            listOf(
                HostDirectoryBreadcrumb("D:", "D:/"),
                HostDirectoryBreadcrumb("Mine", "D:/Mine"),
                HostDirectoryBreadcrumb("MineChat", "D:/Mine/MineChat"),
            ),
            parseHostDirectoryBreadcrumbs("D:\\Mine\\MineChat"),
        )
        assertEquals(
            listOf(HostDirectoryBreadcrumb("C:", "C:/")),
            parseHostDirectoryBreadcrumbs("C:/"),
        )
    }

    @Test
    fun `activeHostRootId picks single longest matching root without double selecting slash`() {
        val roots = listOf(
            HostDirectoryRoot("host_root", "根目录", "/"),
            HostDirectoryRoot("default", "默认目录", "/home/ubuntu/workspace", isDefault = true),
            HostDirectoryRoot("storage", "手机存储", "/storage/emulated/0"),
            HostDirectoryRoot("android_default", "默认目录", "/storage/emulated/0/Mio", isDefault = true),
        )
        assertEquals("default", activeHostRootId(roots, "/home/ubuntu/workspace/demo"))
        assertEquals("host_root", activeHostRootId(roots, "/etc/systemd"))
        assertEquals("android_default", activeHostRootId(roots, "/storage/emulated/0/Mio/notes"))
        assertEquals("storage", activeHostRootId(roots, "/storage/emulated/0/Download"))
    }

    @Test
    fun `filterSwitchableHostRoots hides switcher for single-tree Linux and shows for multi-root`() {
        val single = listOf(
            HostDirectoryRoot("default", "默认工作目录", "/home/ubuntu/workspace", isDefault = true),
        )
        assertTrue(filterSwitchableHostRoots(single).isEmpty())
        assertTrue(filterSwitchableHostRoots(single, "/home/ubuntu/workspace/demo").isEmpty())
        assertEquals(1, filterSwitchableHostRoots(single, "/other/missing/path").size)

        val multi = listOf(
            HostDirectoryRoot("default", "默认工作目录", "/storage/emulated/0/Mio", isDefault = true),
            HostDirectoryRoot("android_storage", "手机存储", "/storage/emulated/0"),
        )
        assertEquals(2, filterSwitchableHostRoots(multi).size)
    }
}
