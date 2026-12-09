package com.mine.mio.core.workenv.store

import com.mine.mio.core.model.WorkEnvExtension
import com.mine.mio.core.workenv.WorkEnvEngine
import com.mine.mio.core.workenv.WorkEnvFileRepositoryImpl
import com.mine.mio.core.workenv.WorkEnvRepositoryImpl
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

// WorkEnvMetaIo 测试：往返、损坏/缺失 = null、未知字段容忍、旧 meta 兼容、删除级联容器。
class WorkEnvMetaTest {

    @TempDir
    lateinit var dir: File

    private val metaFile get() = File(dir, WorkEnvMetaIo.META_FILE_NAME)

    @Test
    fun `原子写后读回全字段一致`() {
        val meta = WorkEnvMeta(id = "env-1", name = "测试区", createdAt = 111L, updatedAt = 222L)
        WorkEnvMetaIo.writeAtomic(metaFile, meta)
        assertEquals(meta, WorkEnvMetaIo.read(metaFile))
        assertEquals(1, WorkEnvMetaIo.read(metaFile)!!.formatVersion)
        // 覆盖写不留临时残渣
        WorkEnvMetaIo.writeAtomic(metaFile, meta.copy(name = "改名"))
        assertEquals("改名", WorkEnvMetaIo.read(metaFile)!!.name)
        assertEquals(1, dir.listFiles()!!.size)
    }

    @Test
    fun `损坏文件读为 null 不抛`() {
        metaFile.writeText("{ 这不是 JSON")
        assertNull(WorkEnvMetaIo.read(metaFile))
        metaFile.writeText("")
        assertNull(WorkEnvMetaIo.read(metaFile))
    }

    @Test
    fun `文件缺失或位置是目录读为 null`() {
        assertNull(WorkEnvMetaIo.read(metaFile))
        metaFile.mkdirs()
        assertNull(WorkEnvMetaIo.read(metaFile))
    }

    @Test
    fun `未知字段容忍（新版写的 meta 旧版可读）且 toDomain 映射齐全`() {
        metaFile.writeText(
            """{"formatVersion":2,"id":"env-9","name":"未来区","createdAt":1,"updatedAt":2,"futureField":"x"}"""
        )
        val meta = WorkEnvMetaIo.read(metaFile)
        assertTrue(meta != null)
        val domain = WorkEnvMetaIo.toDomain(meta!!)
        assertEquals("env-9", domain.id)
        assertEquals("未来区", domain.name)
        assertEquals(1L, domain.createdAt)
        assertEquals(2L, domain.updatedAt)
    }

    @Test
    fun `M3 旧 meta 带 rootfsId 读取被静默忽略`() {
        // 旧 meta 的 rootfsId 字段靠 ignoreUnknownKeys 静默忽略，不抛
        metaFile.writeText(
            """{"formatVersion":1,"id":"env-1","name":"旧区","createdAt":1,"updatedAt":2,"rootfsId":"alpine-3.24.2-aarch64"}"""
        )
        val meta = WorkEnvMetaIo.read(metaFile)
        assertTrue(meta != null, "未知字段不得导致 meta 损坏")
        assertEquals("env-1", meta!!.id)
        // 旧 meta 重写（如改名）：版本仍 v1
        WorkEnvMetaIo.writeAtomic(metaFile, meta.copy(name = "新名"))
        val rewritten = WorkEnvMetaIo.read(metaFile)!!
        assertEquals(1, rewritten.formatVersion)
        assertEquals("新名", rewritten.name)
    }

    @Test
    fun `shared storage follows system grant directly while workspace files view stays clean`() = runBlocking {
        var granted = false
        val shared = File(dir, "shared").apply { mkdir() }
        val project = File(shared, "project").apply { mkdir() }
        File(project, "ext.txt").writeText("shared")
        val engine = WorkEnvEngine(
            File(dir, "mio"), dir, { "test" },
            allFilesGranted = { granted }, sharedRoot = { shared },
            platformProfile = com.mine.mio.core.workenv.env.PlatformWorkEnvProfile.android("test"),
        )
        val repo = WorkEnvRepositoryImpl(engine)
        val files = WorkEnvFileRepositoryImpl(engine)
        val id = repo.create("Project").id
        val privateDir = requireNotNull(engine.rootFor(id)).canonicalFile
        val privateDisplay = com.mine.mio.core.workenv.env.HostDirectoryPathPolicy.normalizeDisplay(privateDir)
        val projectDisplay = com.mine.mio.core.workenv.env.HostDirectoryPathPolicy.normalizeDisplay(project.canonicalFile)
        File(privateDir, "local.txt").writeText("private")
        assertEquals(privateDisplay, repo.resolveWorkDirectory(id, ""))
        assertEquals(privateDisplay, repo.resolveWorkDirectory(id, "/workspace"))
        // 容器未安装时，工作环境文件视图不暴露宿主/工作区文件；仅在容器安装后展示容器自身内部 rootfs 文件。
        assertNull(files.listDir(id, ""))
        val envDir = requireNotNull(engine.envDirFor(id))
        val rootfs = com.mine.mio.core.workenv.linuxenv.RootfsDoctor.envRootfsDir(envDir).apply { mkdirs() }
        com.mine.mio.core.workenv.linuxenv.RootfsMetaIo.writeAtomic(
            com.mine.mio.core.workenv.linuxenv.RootfsDoctor.envMetaFile(envDir),
            com.mine.mio.core.workenv.linuxenv.RootfsMeta(imageId = "test", displayName = "Alpine", version = "1.0", abi = "aarch64"),
        )
        File(rootfs, "bin").apply { mkdirs() }.resolve("sh").writeText("#!/bin/sh\n")
        File(rootfs, "container_only.txt").writeText("inside-container")
        val rootNames = files.listDir(id, "")?.map { it.name }.orEmpty()
        assertTrue("container_only.txt" in rootNames)
        assertTrue("local.txt" !in rootNames)
        assertNull(repo.resolveWorkDirectory(id, "/ext/project"))
        assertNull(repo.resolveWorkDirectory(id, project.absolutePath))

        granted = true
        val roots = requireNotNull(engine.roots(id))
        assertEquals(shared, roots.external)
        assertEquals(projectDisplay, repo.resolveWorkDirectory(id, "/ext//project/"))
        assertEquals(projectDisplay, repo.resolveWorkDirectory(id, project.absolutePath))
        val relative = roots.paths.resolve(projectDisplay, "ext.txt")
        assertEquals(File(project, "ext.txt").canonicalFile, roots.paths.target(relative))
        assertEquals(
            File(privateDir, "local.txt").canonicalFile,
            roots.paths.target(roots.paths.resolve(projectDisplay, "/workspace/local.txt")),
        )

        granted = false
        assertNull(repo.resolveWorkDirectory(id, "/ext/project"))
        assertNull(repo.resolveWorkDirectory(id, project.absolutePath))
        assertEquals(privateDisplay, repo.resolveWorkDirectory(id, "/workspace"))
    }

    @Test
    fun `工作区删除级联删本区容器`() {
        val store = WorkEnvStore(dir)
        val env = store.create("测试区")
        val envDir = store.envDirFor(env.id)!!
        // 造一个假 rootfs
        val rootfs = com.mine.mio.core.workenv.linuxenv.RootfsDoctor.envRootfsDir(envDir)
        java.io.File(rootfs, "root/bin").mkdirs()
        java.io.File(rootfs, "root/bin/sh").writeText("#!/bin/sh\n")
        assertTrue(rootfs.isDirectory)

        store.delete(env.id)
        assertFalse(envDir.exists(), "删工作区必须连容器一起删（M4 同生共死）")
        assertNull(store.getById(env.id))
    }
}
