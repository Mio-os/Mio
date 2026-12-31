package com.mine.mio.core.container.env

import com.mine.mio.core.model.HostPlatform
import com.mine.mio.core.container.env.ContainerAccessMode
import com.mine.mio.core.container.ContainerEngine
import com.mine.mio.core.container.HostFsRepositoryImpl
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class HostDirectoryBrowserTest {

    @Test
    fun `host default working dir decouples from internal data dir and allows unbound directory browse and mkdir`(@TempDir tmp: File) = runBlocking {
        val internalBase = File(tmp, "var/lib/mio-server/files/containers").apply { mkdirs() }
        val userWorkspace = File(tmp, "home/ubuntu/workspace").apply { mkdirs() }
        val projectDir = File(userWorkspace, "demo-app").apply { mkdirs() }
        File(projectDir, "AGENTS.md").writeText("# Demo")

        val engine = ContainerEngine(
            baseDir = internalBase,
            nativeLibraryDir = File(tmp, "lib"),
            allFilesGranted = { true },
            platformProfile = PlatformContainerProfile.posix().copy(defaultKind = ContainerAccessMode.HOST_DIRECT),
            defaultWorkingDirProvider = { userWorkspace },
        )
        val repo = HostFsRepositoryImpl(engine)

        val roots = repo.browseRoots("")
        assertEquals(HostDirectoryPathPolicy.normalizeDisplay(userWorkspace.canonicalFile), roots.defaultPath)
        assertTrue(roots.hostAccessGranted)
        assertTrue(roots.roots.any { it.isDefault && it.path == roots.defaultPath })
        assertFalse(roots.roots.any { it.id == "host_home" || it.id == "host_root" })

        val listing = repo.listDirectories("", "")
        assertEquals(roots.defaultPath, listing.currentPath)
        val demoEntry = listing.entries.firstOrNull { it.name == "demo-app" }
        assertNotNull(demoEntry)
        assertTrue(demoEntry!!.hasProjectInstructions)

        val resolved = repo.resolveDefaultDirectory(projectDir.absolutePath)
        assertEquals(HostDirectoryPathPolicy.normalizeDisplay(projectDir.canonicalFile), resolved)

        val created = repo.createDirectory("", roots.defaultPath, "fresh-dir")
        assertNotNull(created)
        assertTrue(File(userWorkspace, "fresh-dir").isDirectory)
    }

    @Test
    fun `android controlled linux allows shared storage when granted and falls back to private dir when denied`(@TempDir tmp: File) = runBlocking {
        val baseDir = File(tmp, "files/containers").apply { mkdirs() }
        val fakeStorage = File(tmp, "storage/emulated/0").apply { mkdirs() }
        val downloads = File(fakeStorage, "Download").apply { mkdirs() }
        val outside = File(tmp, "system/etc").apply { mkdirs() }

        var granted = false
        val engine = ContainerEngine(
            baseDir = baseDir,
            nativeLibraryDir = File(tmp, "lib"),
            allFilesGranted = { granted },
            sharedRoot = { fakeStorage },
            platformProfile = PlatformContainerProfile.android(),
            defaultWorkingDirProvider = { if (granted) File(fakeStorage, "Mio") else null },
        )
        val repo = HostFsRepositoryImpl(engine)

        // 未授权：回落私有目录，拒绝手机存储路径，提示授权
        val deniedRoots = repo.browseRoots("")
        assertFalse(deniedRoots.hostAccessGranted)
        assertNotNull(deniedRoots.permissionHint)
        assertEquals(HostDirectoryPathPolicy.normalizeDisplay(engine.privateDefaultDir.canonicalFile), deniedRoots.defaultPath)
        assertNull(repo.resolveDefaultDirectory(downloads.absolutePath))

        // 授权后：默认目录自动落 /storage/emulated/0/Mio，手机存储全树与私有目录皆可达，系统区仍受控隔离
        granted = true
        val grantedRoots = repo.browseRoots("")
        assertTrue(grantedRoots.hostAccessGranted)
        assertNull(grantedRoots.permissionHint)
        assertEquals(HostDirectoryPathPolicy.normalizeDisplay(File(fakeStorage, "Mio").canonicalFile), grantedRoots.defaultPath)
        assertEquals(
            HostDirectoryPathPolicy.normalizeDisplay(downloads.canonicalFile),
            repo.resolveDefaultDirectory(downloads.absolutePath),
        )
        assertEquals(
            HostDirectoryPathPolicy.normalizeDisplay(engine.privateDefaultDir.canonicalFile),
            repo.resolveDefaultDirectory(engine.privateDefaultDir.absolutePath),
        )
        assertNull(repo.resolveDefaultDirectory(outside.absolutePath))
    }

    @Test
    fun `listDirectories and createDirectory reject UNC, device paths, NTFS ADS, illegal chars, trailing dots-spaces, and Windows reserved names`(@TempDir tmp: File) = runBlocking {
        val internalBase = File(tmp, "containers").apply { mkdirs() }
        val workspace = File(tmp, "workspace").apply { mkdirs() }
        val engine = ContainerEngine(
            baseDir = internalBase,
            nativeLibraryDir = File(tmp, "lib"),
            allFilesGranted = { true },
            platformProfile = PlatformContainerProfile.posix().copy(defaultKind = ContainerAccessMode.HOST_DIRECT),
            defaultWorkingDirProvider = { workspace },
        )
        val repo = HostFsRepositoryImpl(engine)

        val unsafePaths = listOf(
            """\\attacker\share""",
            "//attacker/share",
            """\/attacker\share""",
            """/\attacker\share""",
            """\\?\C:\Windows""",
            """\\.\pipe\test""",
            "${workspace.absolutePath}:Zone.Identifier",
            "folder:ads",
        )
        for (badPath in unsafePaths) {
            val listing = repo.listDirectories("", badPath)
            assertNotNull(listing.error, "listDirectories must reject unsafe path $badPath")
            assertTrue(listing.entries.isEmpty(), "listDirectories must return empty entries for $badPath")
            assertNull(repo.createDirectory("", badPath, "ok_child"), "createDirectory must reject unsafe parent $badPath")
        }

        val badNames = listOf(
            "", "   ", ".", "..", "a/b", """a\b""", "a:b", "a*b", "a?b", "a\"b", "a<b", "a>b", "a|b",
            "a\u0000b", "a\u0007b", "trail.", "trail ", "CON", "con", "PRN", "AUX", "NUL",
            "COM1", "COM9", "LPT1", "LPT9", "CON.txt", "nul.dir",
        )
        for (badName in badNames) {
            assertNull(
                repo.createDirectory("", workspace.absolutePath, badName),
                "createDirectory must reject illegal/reserved name '$badName'",
            )
        }

        // Positive: safe directory name succeeds
        val okDir = repo.createDirectory("", workspace.absolutePath, "safe_dir-1.0")
        assertNotNull(okDir)
        assertTrue(File(workspace, "safe_dir-1.0").isDirectory)
    }
}
