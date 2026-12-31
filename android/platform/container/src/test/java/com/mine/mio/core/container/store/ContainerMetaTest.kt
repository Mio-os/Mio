package com.mine.mio.core.container.store

import com.mine.mio.core.container.ContainerEngine
import com.mine.mio.core.container.ContainerRepositoryImpl
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

// ContainerMetaIo 测试：往返、损坏/缺失 = null、未知字段容忍、旧 meta 兼容、删除级联容器。
class ContainerMetaTest {

    @TempDir
    lateinit var dir: File

    private val metaFile get() = File(dir, ContainerMetaIo.META_FILE_NAME)

    @Test
    fun `原子写后读回全字段一致`() {
        val meta = ContainerMeta(id = "env-1", name = "测试区", createdAt = 111L, updatedAt = 222L)
        ContainerMetaIo.writeAtomic(metaFile, meta)
        assertEquals(meta, ContainerMetaIo.read(metaFile))
        assertEquals(1, ContainerMetaIo.read(metaFile)!!.formatVersion)
        // 覆盖写不留临时残渣
        ContainerMetaIo.writeAtomic(metaFile, meta.copy(name = "改名"))
        assertEquals("改名", ContainerMetaIo.read(metaFile)!!.name)
        assertEquals(1, dir.listFiles()!!.size)
    }

    @Test
    fun `损坏文件读为 null 不抛`() {
        metaFile.writeText("{ 这不是 JSON")
        assertNull(ContainerMetaIo.read(metaFile))
        metaFile.writeText("")
        assertNull(ContainerMetaIo.read(metaFile))
    }

    @Test
    fun `文件缺失或位置是目录读为 null`() {
        assertNull(ContainerMetaIo.read(metaFile))
        metaFile.mkdirs()
        assertNull(ContainerMetaIo.read(metaFile))
    }

    @Test
    fun `未知字段容忍（新版写的 meta 旧版可读）且 toDomain 映射齐全`() {
        metaFile.writeText(
            """{"formatVersion":2,"id":"env-9","name":"未来区","createdAt":1,"updatedAt":2,"futureField":"x"}"""
        )
        val meta = ContainerMetaIo.read(metaFile)
        assertTrue(meta != null)
        val domain = ContainerMetaIo.toDomain(meta!!)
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
        val meta = ContainerMetaIo.read(metaFile)
        assertTrue(meta != null, "未知字段不得导致 meta 损坏")
        assertEquals("env-1", meta!!.id)
        // 旧 meta 重写（如改名）：版本仍 v1
        ContainerMetaIo.writeAtomic(metaFile, meta.copy(name = "新名"))
        val rewritten = ContainerMetaIo.read(metaFile)!!
        assertEquals(1, rewritten.formatVersion)
        assertEquals("新名", rewritten.name)
    }

    @Test
    fun `shared storage follows system grant directly while workspace files view stays clean`() = runBlocking {
        var granted = false
        val shared = File(dir, "shared").apply { mkdir() }
        val project = File(shared, "project").apply { mkdir() }
        File(project, "ext.txt").writeText("shared")
        val engine = ContainerEngine(
            File(dir, "mio"), dir, { "test" },
            allFilesGranted = { granted }, sharedRoot = { shared },
            platformProfile = com.mine.mio.core.container.env.PlatformContainerProfile.android("test"),
        )
        val repo = ContainerRepositoryImpl(engine)
        val id = repo.create("Project").id
        val privateDir = requireNotNull(engine.rootFor(id)).canonicalFile
        val privateDisplay = com.mine.mio.core.container.env.HostDirectoryPathPolicy.normalizeDisplay(privateDir)
        val projectDisplay = com.mine.mio.core.container.env.HostDirectoryPathPolicy.normalizeDisplay(project.canonicalFile)
        File(privateDir, "local.txt").writeText("private")
        assertEquals(privateDisplay, repo.resolveContainerDirectory(id, ""))
        assertEquals(privateDisplay, repo.resolveContainerDirectory(id, "/workspace"))
        assertNull(repo.resolveContainerDirectory(id, "/ext/project"))
        assertNull(repo.resolveContainerDirectory(id, project.absolutePath))

        granted = true
        val roots = requireNotNull(engine.roots(id))
        assertEquals(shared, roots.external)
        assertEquals(projectDisplay, repo.resolveContainerDirectory(id, "/ext//project/"))
        assertEquals(projectDisplay, repo.resolveContainerDirectory(id, project.absolutePath))
        val relative = roots.paths.resolve(projectDisplay, "ext.txt")
        assertEquals(File(project, "ext.txt").canonicalFile, roots.paths.target(relative))
        assertEquals(
            File(privateDir, "local.txt").canonicalFile,
            roots.paths.target(roots.paths.resolve(projectDisplay, "/workspace/local.txt")),
        )

        granted = false
        assertNull(repo.resolveContainerDirectory(id, "/ext/project"))
        assertNull(repo.resolveContainerDirectory(id, project.absolutePath))
        assertEquals(privateDisplay, repo.resolveContainerDirectory(id, "/workspace"))
    }

    @Test
    fun `工作区删除级联删本区容器`() {
        val store = ContainerStore(dir)
        val env = store.create("测试区")
        val envDir = store.envDirFor(env.id)!!
        assertEquals(File(dir, env.id), envDir, "容器目录必须拍平为 <containersDir>/<id>（零 envs/ 嵌套）")
        assertTrue(File(dir, "${env.id}/${ContainerMetaIo.META_FILE_NAME}").isFile)
        assertFalse(File(dir, "envs").exists(), "禁止创建旧 envs/ 嵌套目录")
        // 造一个假 rootfs
        val rootfs = com.mine.mio.core.container.runtime.RootfsDoctor.envRootfsDir(envDir)
        java.io.File(rootfs, "root/bin").mkdirs()
        java.io.File(rootfs, "root/bin/sh").writeText("#!/bin/sh\n")
        assertTrue(rootfs.isDirectory)

        store.delete(env.id)
        assertFalse(envDir.exists(), "删工作区必须连容器一起删（M4 同生共死）")
        assertNull(store.getById(env.id))
    }

    @Test
    fun `WorkspaceStore 与 privateDefaultDir 落盘于独立 workspacesDir 不污染 containers 目录`() {
        val containersDir = File(dir, "containers")
        val workspacesDir = File(dir, "workspaces")
        val runtimeDir = File(dir, "container-runtime")
        val engine = ContainerEngine(
            baseDir = containersDir,
            nativeLibraryDir = File(dir, "libs"),
            workspacesDir = workspacesDir,
            runtimeDir = runtimeDir,
        )
        val list = engine.workspaceStore.listAll()
        assertEquals(1, list.size)
        assertTrue(File(workspacesDir, "workspaces.json").isFile, "workspaces.json 必须直接落在 workspacesDir 下")
        assertEquals(File(workspacesDir, "default").canonicalFile, engine.privateDefaultDir.canonicalFile)
        assertFalse(File(containersDir, "workspaces").exists(), "严禁在 containers/ 内写入 workspaces/")
        assertFalse(File(containersDir, "default").exists(), "严禁在 containers/ 内写入 default/")
        assertFalse(File(containersDir, "envs").exists(), "严禁在 containers/ 内写入 envs/")
    }
}
