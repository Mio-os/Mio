package com.mine.mio.core.workenv.env

import com.mine.mio.core.model.HostPlatform
import com.mine.mio.core.model.WorkEnvKind
import com.mine.mio.core.workenv.WorkEnvEngine
import com.mine.mio.core.workenv.WorkEnvRepositoryImpl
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
        val internalBase = File(tmp, "var/lib/mio-server/files/workenv").apply { mkdirs() }
        val userWorkspace = File(tmp, "home/ubuntu/workspace").apply { mkdirs() }
        val projectDir = File(userWorkspace, "demo-app").apply { mkdirs() }
        File(projectDir, "AGENTS.md").writeText("# Demo")

        val engine = HostWorkEnvFactory.create(
            baseDir = internalBase,
            defaultDirectAccess = true,
            platform = HostPlatform.LINUX,
            defaultWorkingDir = userWorkspace,
        )
        val repo = WorkEnvRepositoryImpl(engine)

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

        val resolved = repo.resolveWorkDirectory("", projectDir.absolutePath)
        assertEquals(HostDirectoryPathPolicy.normalizeDisplay(projectDir.canonicalFile), resolved)

        val created = repo.createDirectory("", roots.defaultPath, "fresh-dir")
        assertNotNull(created)
        assertTrue(File(userWorkspace, "fresh-dir").isDirectory)
    }

    @Test
    fun `android controlled linux allows shared storage when granted and falls back to private dir when denied`(@TempDir tmp: File) = runBlocking {
        val baseDir = File(tmp, "files/workenv").apply { mkdirs() }
        val fakeStorage = File(tmp, "storage/emulated/0").apply { mkdirs() }
        val downloads = File(fakeStorage, "Download").apply { mkdirs() }
        val outside = File(tmp, "system/etc").apply { mkdirs() }

        var granted = false
        val engine = WorkEnvEngine(
            baseDir = baseDir,
            nativeLibraryDir = File(tmp, "lib"),
            allFilesGranted = { granted },
            sharedRoot = { fakeStorage },
            platformProfile = PlatformWorkEnvProfile.android(),
            defaultWorkingDirProvider = { if (granted) File(fakeStorage, "Mio") else null },
        )
        val repo = WorkEnvRepositoryImpl(engine)

        // 未授权：回落私有目录，拒绝手机存储路径，提示授权
        val deniedRoots = repo.browseRoots("")
        assertFalse(deniedRoots.hostAccessGranted)
        assertNotNull(deniedRoots.permissionHint)
        assertEquals(HostDirectoryPathPolicy.normalizeDisplay(engine.privateDefaultDir.canonicalFile), deniedRoots.defaultPath)
        assertNull(repo.resolveWorkDirectory("", downloads.absolutePath))

        // 授权后：默认目录自动落 /storage/emulated/0/Mio，手机存储全树与私有目录皆可达，系统区仍受控隔离
        granted = true
        val grantedRoots = repo.browseRoots("")
        assertTrue(grantedRoots.hostAccessGranted)
        assertNull(grantedRoots.permissionHint)
        assertEquals(HostDirectoryPathPolicy.normalizeDisplay(File(fakeStorage, "Mio").canonicalFile), grantedRoots.defaultPath)
        assertEquals(
            HostDirectoryPathPolicy.normalizeDisplay(downloads.canonicalFile),
            repo.resolveWorkDirectory("", downloads.absolutePath),
        )
        assertEquals(
            HostDirectoryPathPolicy.normalizeDisplay(engine.privateDefaultDir.canonicalFile),
            repo.resolveWorkDirectory("", engine.privateDefaultDir.absolutePath),
        )
        assertNull(repo.resolveWorkDirectory("", outside.absolutePath))
    }
}
