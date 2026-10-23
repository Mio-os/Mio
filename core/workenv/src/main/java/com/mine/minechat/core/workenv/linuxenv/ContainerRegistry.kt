package com.mine.minechat.core.workenv.linuxenv

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** 容器登记条目（`workenv/containers.json` 一行，M3-D5）。 */
@Serializable
data class ContainerEntry(
    /** 兼作 `rootfs/<imageId>/` 目录名——自定义条目 = `custom-<millis>`，对齐内置 = 官方 imageId。 */
    val id: String,
    val displayName: String,
    val url: String,
    /** 下载前 sha256 期望：空 = 未校验容器（M3-D1，装后 UI 标红知情项）。 */
    val sha256: String = "",
    /** 与内置官方条目对齐（不可删登记，只可卸载，M3-D8）。 */
    val builtin: Boolean = false,
    val createdAt: Long = 0L,
)

/**
 * 容器登记表（M3-D3/D4/D5）：`workenv/containers.json` = 唯一列表真相（用户添加的全部条目，
 * 含对齐内置者）；内置默认配置本身 = [RootfsRegistry] 代码常量**合成，不落盘**。
 * 体例照 [com.mine.minechat.core.workenv.store.WorkEnvMetaIo]：未知字段容忍 / 损坏 = 空表 / 临时文件原子写 /
 * **写前建目录**（首次添加时 `workenv/` 可能尚不存在）。
 *
 * 默认绑定解析（M3-D4）：[resolve] 空串 = 默认配置第一个 = 内置 Alpine 合成条目；
 * 官方 imageId 即便未登记也可解析（合成），装没装由 Doctor 说了算。
 */
class ContainerRegistry(
    private val baseDir: File,
    private val abiProvider: () -> String,
) {

    private val file = File(baseDir, FILE_NAME)

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
    }

    private val _changes = MutableStateFlow(0)

    /** 登记增删信号（add/remove 后 bump；containers 流 combine 消费）。 */
    val changes: StateFlow<Int> = _changes

    /** 登记表现取读（损坏 = 空表）。 */
    fun list(): List<ContainerEntry> = try {
        if (!file.isFile) emptyList() else json.decodeFromString<List<ContainerEntry>>(file.readText(Charsets.UTF_8))
    } catch (e: Exception) {
        emptyList()
    }

    /** 内置默认容器 id（本机 ABI 不适配 = null）。 */
    fun defaultImageId(): String? = defaultSpec()?.imageId

    /** 内置默认容器的官方主源链接（添加弹窗占位符/空输回退；未适配 = ""，M3-D3）。 */
    fun defaultUrl(): String = defaultEntry()?.url ?: ""

    /** 解析登记条目：空串 = 默认合成；表内条目；官方 imageId 合成兜底；其余 = null（悬空绑定）。 */
    fun resolve(imageId: String): ContainerEntry? {
        val id = imageId.trim()
        if (id.isEmpty()) return defaultEntry()
        list().find { it.id == id }?.let { return it }
        return defaultSpec()?.takeIf { it.imageId == id }?.let { it.toEntry() }
    }

    /** 登记条目（或默认合成）→ 安装链 spec。 */
    fun specFor(entry: ContainerEntry): RootfsImageSpec {
        if (entry.builtin) {
            return RootfsRegistry.specs.first { it.imageId == entry.id }
        }
        return RootfsImageSpec(
            imageId = entry.id,
            displayName = entry.displayName,
            version = VERSION_CUSTOM,
            abi = RootfsRegistry.linuxAbi(abiProvider()),
            urls = listOf(entry.url),
            sha256 = entry.sha256,
            sizeBytes = 0L, // 未知总量 ⇒ 下载进度走不定量（Downloading(percent<0)）
        )
    }

    /** imageId → spec（'' = 默认；悬空 = null）。 */
    fun specById(imageId: String): RootfsImageSpec? = resolve(imageId)?.let(::specFor)

    /** 全部已知容器 id（登记表 + 默认合成；安装器 refreshAll 消费）。 */
    fun knownIds(): List<String> = (list().map { it.id } + listOfNotNull(defaultImageId())).distinct()

    /**
     * 添加登记（M3-D3/D4）：URL 与内置官方任一链接逐字相同 ⇒ 对齐条目（官方 sha256 预填、忽略用户输入）；
     * 其余 = 自定义（id = `custom-<millis>`，displayName 从 URL 尾段推导）。
     * @return (条目, null) 成功 / (null, 可读错误) 失败（链接非法 / 查重）。
     */
    @Synchronized
    fun add(url: String, sha256: String): Pair<ContainerEntry?, String?> {
        val trimmedUrl = url.trim()
        if (!trimmedUrl.startsWith("http://") && !trimmedUrl.startsWith("https://")) {
            return null to "链接需以 http:// 或 https:// 开头"
        }
        val builtinSpec = RootfsRegistry.specs.firstOrNull { it.urls.contains(trimmedUrl) }
        if (builtinSpec != null) {
            if (list().any { it.id == builtinSpec.imageId }) {
                return null to "该容器已在列表中"
            }
            val entry = builtinSpec.toEntry()
            writeAll(list() + entry)?.let { return null to it }
            return entry to null
        }
        if (list().any { it.url == trimmedUrl }) {
            return null to "该链接已添加过"
        }
        val entry = ContainerEntry(
            id = "custom-${System.currentTimeMillis()}",
            displayName = deriveDisplayName(trimmedUrl),
            url = trimmedUrl,
            sha256 = sha256.trim(),
            builtin = false,
            createdAt = System.currentTimeMillis(),
        )
        writeAll(list() + entry)?.let { return null to it }
        return entry to null
    }

    /** 删除登记（对齐条目与自定义条目同权可删——默认绑定（''）由官方常量合成，不受登记增删影响）。
     * null = 成功，非 null = 可读错误。 */
    @Synchronized
    fun remove(imageId: String): String? {
        if (list().none { it.id == imageId }) return "容器不存在或已删除"
        return writeAll(list().filterNot { it.id == imageId })
    }

    // ---- 内部 ----

    private fun defaultSpec(): RootfsImageSpec? = RootfsRegistry.specFor(abiProvider())

    private fun defaultEntry(): ContainerEntry? = defaultSpec()?.let { it.toEntry() }

    private fun RootfsImageSpec.toEntry() = ContainerEntry(
        id = imageId,
        displayName = displayName,
        url = urls.first(),
        sha256 = sha256,
        builtin = true,
    )

    /** URL 尾段去 tar.gz/tgz 后缀；空/无尾段 = 「自定义容器」。 */
    private fun deriveDisplayName(url: String): String {
        val name = url.substringAfterLast('/').substringBefore('?')
            .removeSuffix(".tar.gz").removeSuffix(".tgz").trim()
        return name.ifEmpty { "自定义容器" }
    }

    /**
     * 登记表落盘（临时文件 + 原子 move）。**写前必建 [baseDir]**：全新安装时 `filesDir/workenv/`
     * 尚不存在（工作区 / 探针 / tmp 都还是零副作用），而 `FileOutputStream` 不替父目录建目录
     * ⇒ 首次添加容器必 ENOENT 崩进程（2026-10-23 真机回归）。[list] 保持**只读不建**（列表页打开不落盘）。
     * @return null = 落盘成功；非 null = 可读错误（绝不抛，模块铁律 §5）。
     */
    @Synchronized
    private fun writeAll(entries: List<ContainerEntry>): String? {
        if (!baseDir.isDirectory && !baseDir.mkdirs() && !baseDir.isDirectory) {
            return "保存容器列表失败：工作环境目录不可写（${baseDir.path}）"
        }
        val temp = File(baseDir, "${FILE_NAME}.tmp-${System.nanoTime()}")
        try {
            temp.writeText(json.encodeToString(entries), Charsets.UTF_8)
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (e: Exception) {
            temp.delete()
            return "保存容器列表失败：${e.message ?: e.javaClass.simpleName}"
        }
        _changes.value++
        return null
    }

    companion object {
        const val FILE_NAME = "containers.json"
        private const val VERSION_CUSTOM = "自定义"
    }
}
