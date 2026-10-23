package com.mine.minechat.core.workenv.linuxenv

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/**
 * [ContainerRegistry] 10 例（M3-D3/D4/D5/D8）：
 * 往返 / 损坏空表 / URL 对齐内置 / 对齐重复添加 / 非法链接 / 查重与 displayName 推导 /
 * resolve 三态（''=默认 / 官方 id 合成兜底 / 悬空）/ remove 拒内置条目 /
 * **全新安装首次添加不崩（写前建目录）** / **list 只读不建目录**。
 */
class ContainerRegistryTest {

    @TempDir
    lateinit var dir: File

    private val registry get() = ContainerRegistry(dir) { "arm64-v8a" }

    private val officialUrl = RootfsRegistry.specs.first().urls.first()

    @Test
    fun `添加自定义_登记往返保真`() {
        val (entry, error) = registry.add("https://example.com/my-rootfs.tar.gz", "  ab12  ")
        assertNull(error)
        assertTrue(entry!!.id.startsWith("custom-"), "自定义 id 形态: ${entry.id}")
        assertEquals("my-rootfs", entry.displayName)
        assertEquals("ab12", entry.sha256) // trim 归一
        assertEquals(listOf(entry), registry.list())
    }

    @Test
    fun `损坏表读空不抛`() {
        File(dir, ContainerRegistry.FILE_NAME).writeText("{ 不是 JSON")
        assertTrue(registry.list().isEmpty())
        // 空表后 add 照常工作
        val (entry, error) = registry.add("https://example.com/a.tgz", "")
        assertNull(error)
        assertEquals(1, registry.list().size)
        assertEquals("a", entry!!.displayName)
    }

    @Test
    fun `URL 对齐官方链接_条目对齐内置 id 且 sha256 取官方常量`() {
        val (entry, error) = registry.add(officialUrl, "用户乱填的哈希")
        assertNull(error)
        val spec = RootfsRegistry.specs.first()
        assertEquals(spec.imageId, entry!!.id)
        assertTrue(entry.builtin)
        assertEquals(spec.sha256, entry.sha256) // 用户输入被忽略，取官方常量走硬验
        assertEquals(spec.imageId, registry.defaultImageId())
    }

    @Test
    fun `对齐条目重复添加_可读错误`() {
        registry.add(officialUrl, "")
        val (entry, error) = registry.add(officialUrl, "")
        assertNull(entry)
        assertEquals("该容器已在列表中", error)
    }

    @Test
    fun `非法链接_可读错误且不落表`() {
        val (entry, error) = registry.add("ftp://bad.example/x.tar.gz", "")
        assertNull(entry)
        assertTrue(error!!.contains("http"))
        assertTrue(registry.list().isEmpty())
    }

    @Test
    fun `同链接查重_displayName 推导含查询串剥离`() {
        registry.add("https://example.com/x.tar.gz?from=web", "")
        val (entry, error) = registry.add("https://example.com/x.tar.gz?from=web", "")
        assertNull(entry)
        assertEquals("该链接已添加过", error)
        assertEquals("x", registry.list().single().displayName)
    }

    @Test
    fun `resolve 三态_空串默认_官方 id 合成兜底_悬空 null`() {
        // '' = 默认合成（无需登记在场）
        val def = registry.resolve("")
        assertNotNull(def)
        assertEquals(RootfsRegistry.specFor("arm64-v8a")!!.imageId, def!!.id)
        assertTrue(def.builtin)
        // 官方 imageId 即便未登记也可解析（合成兜底，装没装归 Doctor）
        assertEquals(def.id, registry.resolve(def.id)!!.id)
        // 悬空
        assertNull(registry.resolve("custom-404"))
        assertNull(registry.resolve("ghost-id"))
        // 自定义条目 resolve 后 spec 形态正确
        val (entry, _) = registry.add("https://example.com/deb-mini.tgz", "ff")
        val spec = registry.specById(entry!!.id)!!
        assertEquals(entry.id, spec.imageId)
        assertEquals(listOf(entry.url), spec.urls)
        assertEquals("ff", spec.sha256)
        assertEquals("aarch64", spec.abi) // arm64-v8a → aarch64（RootfsRegistry.linuxAbi）
        assertEquals(0L, spec.sizeBytes) // 未知总量 = 不定量进度
        // 默认（''）解析出的 spec = 官方常量本尊（displayName/sha256/多源 failover 全同）
        assertEquals(RootfsRegistry.specs.first(), registry.specById(""))
    }

    @Test
    fun `remove 对齐条目与自定义同权可删`() {
        // 对齐内置条目（builtin=true）可删：默认绑定（''）由官方常量合成，不受登记增删影响
        val (builtin, _) = registry.add(officialUrl, "")
        assertNull(registry.remove(builtin!!.id))
        assertTrue(registry.list().isEmpty())
        // 默认解析不受影响（常量合成）
        assertEquals(RootfsRegistry.specs.first().imageId, registry.resolve("")!!.id)

        val (custom, _) = registry.add("https://example.com/x.tar.gz", "")
        assertNull(registry.remove(custom!!.id))
        assertTrue(registry.list().none { it.id == custom.id })
        assertEquals("容器不存在或已删除", registry.remove(custom.id))
    }

    @Test
    fun `全新安装_基目录不存在时首次添加不崩且落表`() {
        // 全新安装：filesDir/workenv 尚不存在（未建工作区 / 未探针 / 未跑 shell）
        val fresh = File(dir, "workenv")
        assertTrue(!fresh.exists())
        val reg = ContainerRegistry(fresh) { "arm64-v8a" }
        val (entry, error) = reg.add(officialUrl, "") // 用户没填哈希：builtin 分支，sha 取官方常量
        assertNull(error, "写前必建目录：$error")
        assertNotNull(entry)
        assertEquals(listOf(entry), reg.list())
        assertTrue(File(fresh, ContainerRegistry.FILE_NAME).isFile, "登记表应落在新建的 baseDir 下")
        assertNull(reg.remove(entry!!.id)) // 删除同样走 writeAll，同一条兜底路径
        assertTrue(reg.list().isEmpty())
    }

    @Test
    fun `list 只读_不建目录`() {
        val fresh = File(dir, "untouched")
        ContainerRegistry(fresh) { "arm64-v8a" }.list()
        assertTrue(!fresh.exists(), "列表页打开不得落盘（建目录只发生在 writeAll）")
    }
}
