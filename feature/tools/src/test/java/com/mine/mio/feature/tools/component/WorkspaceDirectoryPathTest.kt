package com.mine.mio.feature.tools.component

import com.mine.mio.core.model.HostDirectoryRoot
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WorkspaceDirectoryPathTest {

    @Test
    fun `parseDirectoryBreadcrumbs splits POSIX and Windows paths accurately`() {
        assertEquals(
            listOf(DirectoryBreadcrumb("/", "/")),
            parseDirectoryBreadcrumbs("/"),
        )
        assertEquals(
            listOf(
                DirectoryBreadcrumb("/", "/"),
                DirectoryBreadcrumb("home", "/home"),
                DirectoryBreadcrumb("ubuntu", "/home/ubuntu"),
                DirectoryBreadcrumb("workspace", "/home/ubuntu/workspace"),
            ),
            parseDirectoryBreadcrumbs("/home/ubuntu/workspace"),
        )
        assertEquals(
            listOf(
                DirectoryBreadcrumb("D:", "D:/"),
                DirectoryBreadcrumb("Mine", "D:/Mine"),
                DirectoryBreadcrumb("MineChat", "D:/Mine/MineChat"),
            ),
            parseDirectoryBreadcrumbs("D:\\Mine\\MineChat"),
        )
        assertEquals(
            listOf(DirectoryBreadcrumb("C:", "C:/")),
            parseDirectoryBreadcrumbs("C:/"),
        )
    }

    @Test
    fun `activeRootId picks single longest matching root without double selecting slash`() {
        val roots = listOf(
            HostDirectoryRoot("host_root", "根目录", "/"),
            HostDirectoryRoot("default", "默认目录", "/home/ubuntu/workspace", isDefault = true),
            HostDirectoryRoot("storage", "手机存储", "/storage/emulated/0"),
            HostDirectoryRoot("android_default", "默认目录", "/storage/emulated/0/Mio", isDefault = true),
        )
        assertEquals("default", activeRootId(roots, "/home/ubuntu/workspace/demo"))
        assertEquals("host_root", activeRootId(roots, "/etc/systemd"))
        assertEquals("android_default", activeRootId(roots, "/storage/emulated/0/Mio/notes"))
        assertEquals("storage", activeRootId(roots, "/storage/emulated/0/Download"))
    }

    @Test
    fun `filterSwitchableRoots hides switcher for single-tree Linux and shows for multi-root`() {
        val single = listOf(
            HostDirectoryRoot("default", "默认工作目录", "/home/ubuntu/workspace", isDefault = true),
        )
        assertTrue(filterSwitchableRoots(single).isEmpty())
        assertTrue(filterSwitchableRoots(single, "/home/ubuntu/workspace/demo").isEmpty())
        assertEquals(1, filterSwitchableRoots(single, "/other/missing/path").size)

        val multi = listOf(
            HostDirectoryRoot("default", "默认工作目录", "/storage/emulated/0/Mio", isDefault = true),
            HostDirectoryRoot("android_storage", "手机存储", "/storage/emulated/0"),
        )
        assertEquals(2, filterSwitchableRoots(multi).size)
    }
}
